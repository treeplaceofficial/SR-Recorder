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
| **Updates** | `update/` | `UpdateManager`, `UpdateClient`, `UpdateSecurity`, `ApkVerifier`, `UpdateModels` | Кэшируемая (12 ч, с сохранением между перезапусками) проверка стабильных GitHub Releases при открытии «Поддержки», ручная загрузка с прогрессом и отменой, верификация SHA-256 и подписи APK |

## 2. Жизненный цикл записи (14 шагов и State Machine)

Состояния определены в `Rec.kt` (`Phase`):

```text
IDLE -> STARTING -> COUNTDOWN -> RECORDING <-> PAUSED -> STOPPING -> FINALIZING -> IDLE
                                                                   \-> RECOVERING -> IDLE
```

Безопасный порядок шагов записи:
1. Создание сессии (`sessionId`, `CaptureService.start`).
2. Создание выходного файла (`Storage.newVideo`: `MediaStore`, SAF `TREE` или `FILE`).
3. **Немедленная регистрация** файла в `RecoveryJournal` (`trackOutput` до `prepare()`/`start()` кодеров).
4. Проверка разрешений, FGS-типов и ресурсов.
5. Запуск кодеров (`CodecEngine` / `RecorderEngine`) и `VirtualDisplay`.
6. Начало записи (первый ключевой кадр).
7. Неблокирующая обработка аудио/видео через `SampleQueue` (жёсткий потолок 32 МиБ / 512 семплов).
8. Остановка поступления новых данных (`VirtualDisplay`/`Compositor`, закрытие `SampleQueue`).
9. Дренаж очереди в потоке `mux-writer`.
10. Подтверждённое завершение `mux-writer` (`join` + проверка `isAlive`; при зависании финализация не гоняется с writer).
11. Финализация контейнера (`muxer.stop()`, патч длительности fMP4, однократный `releaseOnce()`).
12. Проверка целостности (`Storage.validateFd`: ненулевой размер, видеодорожка, читаемый семпл).
13. Подтверждение сохранения (`Out.commit()` проверяет `IS_PENDING = 0` с `rows > 0` или непустой `FILE`).
14. Удаление записи из `RecoveryJournal` и временных данных **только** после подтверждённого сохранения.

## 3. Гарантии сохранности по режимам (fMP4 vs классический MP4)

| Режим записи | Контейнер при записи | Защита при внезапном выключении / убийстве процесса |
| :--- | :--- | :--- |
| **Основной (`CodecEngine`, H.264 / H.265, `safeFile = true`)** | Фрагментированный MP4 (`FragmentedSink`, фрагменты ~2 с + `fd.sync()`) | Высокая: сохраняется всё, кроме последних ~2 секунд; при запуске `recoverAll()` чинит длительность и переупаковывает в обычный MP4 |
| **Основной (`CodecEngine`, AV1)** | Классический MP4 (`ClassicSink`) | Ограниченная: `Media3 FragmentedMp4Muxer` не используется для AV1; при внезапном обрыве до `stop()` файл переводится в `QUARANTINED`, но без `moov` может не воспроизводиться |
| **Основной (`CodecEngine`, `safeFile = false`)** | Классический MP4 (`ClassicSink`) | Ограниченная: финализация только при штатной остановке |
| **Простой (`RecorderEngine` / `MediaRecorder`)** | Классический MP4 (`MPEG_4`) | Ограниченная: управляется системным `MediaRecorder`, без fMP4 |

## 4. Инструменты, диагностика и тепловой контроль

- **`RecoveryJournal`:** запись через временный файл + `fd.sync()` + атомарное перемещение и резервная копия `.bak`, из которой восстанавливается журнал при повреждении основного файла.
- **`Trimmer`:** lossless-обрезка без перекодирования с сохранением всех аудиодорожек; начало выравнивается по ближайшему предыдущему ключевому кадру (`SEEK_TO_PREVIOUS_SYNC`, обычно шаг ~1 с), покадровая перекодировка не заявляется.
- **`Merger`:** lossless-склейка с проверкой совместимости кодека/размера/аудио и адаптивным расчётом шага кадра по фактическим дельтам PTS (`estimateFrameStepUs` для 30 / 60 / 120 FPS).
- **`PhoneTest` / `EncoderTest`:** синтетическая таблица возможностей аппаратных кодеров; не является гарантией стабильного FPS в тяжёлых играх (фактический FPS, пропуски и нагрев отображаются отдельно в диагностике сессии).
- **`Heat`:** адаптивное снижение битрейта (до 5 ступеней × 0.8 при `THERMAL_STATUS_SEVERE` и возврат после остывания) без скрытой смены разрешения/FPS; при `THERMAL_STATUS_CRITICAL` — безопасная остановка с сохранением записи.
- **Скриншоты:** `Storage.recoverAll()` при старте удаляет 0-байтовые `IS_PENDING=1` заглушки и публикует (`IS_PENDING=0`) валидные незавершённые изображения после проверки заголовка (`BitmapFactory.inJustDecodeBounds`).
