# Архитектура Zenkai Screen Recorder

Документ описывает фактическую архитектуру приложения **Zenkai** (`com.zenkai.recorder`).

## 1. Модульная структура

Исходный код приложения организован по слоям в `app/src/main/java/com/zenkai/recorder/`:

| Слой | Пакет | Ключевые классы | Ответственность |
| :--- | :--- | :--- | :--- |
| **Core & Localization** | `core/` | `Settings`, `LocaleHelper`, `Phone`, `Firmware`, `Crash` | DataStore-настройки, встроенная локализация (20 языков + RTL), детектор прошивок и реальных статусов фоновой работы (`PowerManager`, MIUI/HyperOS `AppOpsManager`) |
| **UI / App** | `ui/` | `MainActivity`, `VideosScreen`, `ShotsScreen`, `SettingsScreen`, `TrimScreen`, `SupportScreen`, `UpdateDialog`, `Viewer`, `Actions`, `AppIcon` | 4-вкладочная навигация (**Видео**, **Скриншоты**, **Настройки**, **Поддержка**) + вложенная **Обрезка/Склейка**, тёмная/светлая/AMOLED дизайн-система |
| **Recording Domain** | `rec/` | `CaptureService`, `Rec`, `ProjectionActivity`, `Journal`, `Reports`, `Ready` | Жизненный цикл записи (State Machine), обработка остановки `MediaProjection`, контроль места и нагрева, системные Live Updates |
| **Capture & Video Encoding** | `rec/engine/` | `CodecEngine`, `Compositor`, `Ladder`, `Quality`, `DeviceTest`, `Heat` | `VirtualDisplay`, выбор аппаратного энкодера через `VideoCapabilities`, адаптивная лестница при отказе |
| **Audio Capture & Diagnostics** | `rec/engine/` | `AudioCapture`, `AudioLine`, `Geometry.Mix`, `MicMeter` | Захват микрофона и `AudioPlaybackCapture`, мягкий лимитер микширования, раздельные дорожки, живой VU-метр |
| **Muxing & Finalization** | `rec/engine/`, `media/` | `Engine`, `SampleQueue`, `PtsTrack`, `TfdtStream`, `Remux`, `Mp4Duration` | Асинхронная запись в выделенном потоке `mux-writer`, ограниченные очереди (32 МиБ / 512 семплов), монотонные PTS |
| **Storage & Recovery** | `media/` | `Storage`, `RecoveryJournal`, `Thumbs`, `Shots` | 3 бэкенда (`MediaStore`, SAF `TREE`, `FILE` API 26–28), валидация дескриптора, карантин и восстановление после сбоя |
| **Post-Recording Tools** | `media/` | `Trimmer`, `Merger`, `AudioExtractor`, `FrameGrab`, `Gif`, `FrameStats` | Lossless Trim (сохраняет все аудиодорожки), Merge с проверкой совместимости, экспорт M4A, Frame Grab, GIF, перцентили `p50/p95/p99` |
| **Overlays & Tiles** | `overlay/`, `tile/` | `Bubble`, `Panel`, `WaveView`, `FaceCam`, `DrawLayer`, `Countdown`, `Tiles` | Zenkai Dynamic Island (Вариант C с лёгкой микро-волной и защитой от случайного стопа), камера, рисование, плитки в шторке (`QS_TILE_PREFERENCES`) |
| **Manual Updates** | `update/` | `UpdateManager`, `UpdateClient`, `UpdateSecurity`, `ApkVerifier`, `UpdateModels` | Ручная проверка стабильных GitHub Releases, скачивание с прогрессом и отменой, верификация SHA-256 и криптографической подписи APK |

## 2. Жизненный цикл записи (State Machine)

Состояния определены в `Rec.kt` (`Phase`):

```text
IDLE -> STARTING -> COUNTDOWN -> RECORDING <-> PAUSED -> STOPPING -> FINALIZING -> IDLE
                                                                   \-> RECOVERING -> IDLE
```

Инварианты:
- Невозможно запустить вторую запись поверх активной (`Rec.canStart`).
- Callback-поток `MediaCodec` никогда не выполняет блокирующий I/O на диск (`flush()` / `fd.sync()` вынесены в `mux-writer`).
- Непустые файлы никогда не удаляются молча при сбое (`abandonForRecovery()` + `RecoveryJournal`).
- Короткие сегменты при повороте экрана не отбрасываются автоматически.

## 3. Безопасная финализация MP4 и восстановление

1. Перед записью создаётся запись в `RecoveryJournal` (поддерживаются `STORE`, `TREE` SAF и `FILE` Android 8–9).
2. При штатной остановке: закрывается `mux-writer` → выполняется валидация контейнера (`Storage.validateFd`) → при необходимости `Remux.copy` в классический MP4 → коммит `IS_PENDING = 0` → только после подтверждения удаляются временные данные.
3. При аварийном завершении: при следующем запуске `Storage.recoverAll()` находит незавершённые записи, чинит длительность/remux, а нечитаемые непустые файлы переводит в `QUARANTINED`, не уничтожая исходник.
