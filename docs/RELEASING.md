# Процесс выпуска версий (Releasing)

Выпуск стабильных и предварительных сборок **Zenkai** строго контролируется через [`release.yml`](../.github/workflows/release.yml) и [`verify_apk.sh`](../scripts/verify_apk.sh). Случайная публикация непроверенной сборки исключена: workflow всегда создаёт **черновик (Draft Release)**, который публикуется вручную после финальной проверки.

## Версионирование и теги

- **Формат версии:** SemVer `MAJOR.MINOR.PATCH` (например, `1.4.0`).
- **Стабильные теги:** `vMAJOR.MINOR.PATCH` (например, `v1.5.0`) → создаёт черновик стабильного релиза.
- **Предварительные теги:** `vMAJOR.MINOR.PATCH-beta.N` / `vMAJOR.MINOR.PATCH-rc.N` (например, `v1.5.0-rc.1`) → автоматически помечается флагом `--prerelease` и создаётся как черновик предварительного релиза.
- **`versionCode`:** строго монотонно возрастает на каждом релизе (`release.yml` блокирует сборку, если новый `versionCode` не больше предыдущего тега).
- **Совпадение тега и `versionName`:** тег `v<X>` обязан точно совпадать с `versionName = "<X>"` в [`app/build.gradle.kts`](../app/build.gradle.kts).

## Порядок выпуска новой версии

1. В PR в ветку `main`:
   - обновите `versionCode` и `versionName` в `app/build.gradle.kts`;
   - добавьте раздел новой версии в [`CHANGELOG.md`](../CHANGELOG.md);
   - синхронизируйте документацию (`README.md`, `docs/`) при изменении функций, разрешений или совместимости.
2. Дождитесь прохождения всех обязательных проверок CI (`Build, test, verify`, `Repo, l10n & manifest checks`, `Dependency review`, `CodeQL`) и слейте PR в `main`.
3. Создайте аннотированный Git-тег на коммите `main` и отправьте его:
   ```bash
   git checkout main && git pull origin main
   git tag -a v1.5.0 -m "Zenkai 1.5.0"
   git push origin v1.5.0
   ```
4. Workflow `.github/workflows/release.yml` автоматически:
   - проверит наличие секретов подписи и отсутствие утечек (`check_secrets.sh`, `verify_repo.py`);
   - проверит совпадение тега, `versionName` и рост `versionCode`;
   - соберёт подписанный APK (V2 + V3), выполнит `testDebugUnitTest` и `lintRelease`;
   - удалит временный keystore с раннера (`if: always()`);
   - проверит подпись, совпадение SHA-256 сертификата (`09516d4e1c6202cad61c0cece479a6694017b68e142246b103556185b2631f40`), разрешения, ABI и R8 mapping через `scripts/verify_apk.sh`;
   - сгенерирует `Zenkai-<version>.apk.sha256`, загрузит артефакты (хранение 90 дней) и создаст **Draft GitHub Release**.
5. Проверьте черновик релиза на GitHub и нажмите **Publish release**.

## Ручная проверка сборки без публикации

Запустите workflow **Release** через `Actions → Release → Run workflow` (`workflow_dispatch`): будет собран и проверен подписанный APK как CI-артефакт **без создания GitHub Release**.
