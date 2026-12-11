# Galaxy Progressive Podcast — Android-приложение

Обёртка (WebView), открывающая https://glxyprog.ru/

## Как получить APK

### Вариант 1: Android Studio
1. Установите Android Studio, выберите File → Open и откройте эту папку.
2. Дождитесь синхронизации Gradle.
3. Build → Build APK(s). Файл: app/build/outputs/apk/debug/app-debug.apk

### Вариант 2: без установки чего-либо (GitHub Actions)
1. Создайте репозиторий на GitHub и загрузите туда содержимое этой папки (включая .github).
2. Откройте вкладку Actions → Build APK → дождитесь окончания (~3 мин).
3. Скачайте APK из раздела Artifacts.

Адрес сайта меняется в MainActivity.kt (siteUrl / siteHost).
