# Локализация Zenkai (20 встроенных языков)

Все переводы хранятся в репозитории вместе с исходным кодом и вшиваются непосредственно в APK. Zenkai **не загружает языковые пакеты из интернета**.

## Поддерживаемые языки

| Код (BCP-47) | Каталог ресурсов | Язык | Направление |
| --- | --- | --- | --- |
| `en` | `values/strings.xml` | English (базовый и фоллбэк) | LTR |
| `zh-CN` | `values-zh-rCN/strings.xml` | 简体中文 | LTR |
| `hi` | `values-hi/strings.xml` | हिन्दी | LTR |
| `es` | `values-es/strings.xml` | Español | LTR |
| `ar` | `values-ar/strings.xml` | العربية | **RTL** |
| `fr` | `values-fr/strings.xml` | Français | LTR |
| `bn` | `values-bn/strings.xml` | বাংলা | LTR |
| `pt-BR` | `values-pt-rBR/strings.xml` | Português (Brasil) | LTR |
| `id` | `values-in/strings.xml` | Bahasa Indonesia | LTR |
| `ur` | `values-ur/strings.xml` | اردو | **RTL** |
| `ru` | `values-ru/strings.xml` | Русский | LTR |
| `de` | `values-de/strings.xml` | Deutsch | LTR |
| `ja` | `values-ja/strings.xml` | 日本語 | LTR |
| `pa-IN` | `values-pa-rIN/strings.xml` | ਪੰਜਾਬੀ | LTR |
| `mr` | `values-mr/strings.xml` | मराठी | LTR |
| `it` | `values-it/strings.xml` | Italiano | LTR |
| `tr` | `values-tr/strings.xml` | Türkçe | LTR |
| `ko` | `values-ko/strings.xml` | 한국어 | LTR |
| `vi` | `values-vi/strings.xml` | Tiếng Việt | LTR |
| `th` | `values-th/strings.xml` | ไทย | LTR |

> Для индонезийского языка используется каталог `values-in` (квалификатор `"in"` в `localeFilters`), чтобы обеспечить совместимость на Android 8–17.

## Как работает выбор языка

1. При первом запуске [`LocaleHelper`](../app/src/main/java/com/zenkai/recorder/core/LocaleHelper.kt) использует системный язык Android, если он входит в список 20 поддерживаемых (иначе — английский `en`).
2. Пользователь может выбрать любой язык вручную в «Настройки → Внешний вид → Язык» (работает на Android 8–17). Выбор сохраняется локально в `SharedPreferences`, применяется в `attachBaseContext` (`App`, `MainActivity`, `CaptureService`, `BubbleService`) и синхронизируется с `LocaleManager` на Android 13+.
3. Для арабского (`ar`) и урду (`ur`) автоматически применяется RTL-компоновка (`android:supportsRtl="true"`).

## Правила добавления и проверки переводов

1. Новые строки всегда сначала добавляются в базовый файл `app/src/main/res/values/strings.xml`.
2. Экранируйте одиночные апострофы как `\'` и сохраняйте порядок и типы спецификаторов формата (`%s`, `%d`, `%1$s`).
3. Перед отправкой PR запустите автоматическую проверку:
   ```bash
   python3 scripts/verify_repo.py
   ./gradlew testDebugUnitTest lintDebug
   ```
   Скрипт `scripts/verify_repo.py` проверяет валидность XML, совпадение всех ключей и `<plurals>`, спецификаторы формата, неэкранированные апострофы и соответствие `localeFilters` в `app/build.gradle.kts`.
