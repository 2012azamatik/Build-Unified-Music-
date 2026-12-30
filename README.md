<div align="center">

# 🎵 Muzon

**Гибридный Android-плеер, объединяющий Яндекс Музыку, YouTube Music и Spotify с единым движком потоков и офлайн-режимом.**

**A hybrid Android music player uniting Yandex Music, YouTube Music, and Spotify with a unified streaming engine and offline mode.**

[⬇️ Скачать последний APK / Download Latest APK](https://github.com/2012azamatik/Build-Unified-Music-/releases/latest)

[🇷🇺 Русский](#-русский) • [🇬🇧 English](#-english)

</div>

---

## 🇷🇺 Русский

### ✨ Возможности
* **Три каталога в одном приложении:** Яндекс Музыка (вход по коду устройства, WebView OAuth или токен, «Моя волна», чарты, лайки, плейлисты и поиск), YouTube Music и Spotify.
* **Нормальное воспроизведение списков:** запуск трека из плейлиста, чарта, поиска или микса сразу строит очередь из всего списка. Потоки подбираются фоново по мере воспроизведения, без долгого ожидания перед стартом.
* **Умная очередь:** полноценное окно очереди с поиском, перемещением треков вверх/вниз, удалением, перемешиванием порядка, удалением дублей и сохранением текущей очереди в «Мои миксы».
* **Постоянное «Избранное»:** сердечко в плеере, мини-плеере и списках сохраняет сам трек с метаданными, а не только позицию в очереди. Избранное не пропадает после очистки очереди; временные ссылки перепроверяются автоматически. Прежнее «Любимое» переносится автоматически.
* **Полноценный экран «Сейчас играет»:** загрузка обложек по URL, повтор трека/очереди, перемешивание, скорость воспроизведения, громкость приложения, шаринг и системный эквалайзер.
* **Полноценный экран текста песни:** крупная кнопка «Текст песни» на всю ширину внизу плеера открывает отдельный тёмный экран. Для синхронных текстов LrcLib работают подсветка текущей строки, автопрокрутка (с переключателем «Авто/Вручную»), перемотка по нажатию на строку и кнопки управления воспроизведением; без таймкодов доступен обычный текст с ручной прокруткой.
* **Фоновый таймер сна:** работает в `PlaybackService`, поэтому можно закрыть экран плеера или заблокировать телефон. Есть режим «До конца текущего трека».
* **Устойчивость к сбоям потоков:** автопропуск нерабочих потоков с защитой от бесконечного цикла.
* **Восстановление сессии:** сохраняются очередь, позиция, режим повтора и перемешивания, но после перезапуска приложение не начинает играть само без вашей команды.
* **Мини-плеер и офлайн:** мини-плеер с избранным, паузой и переключением, 400 МБ потоковый кэш (`SimpleCache`), скачивание треков, экспорт/импорт миксов в JSON.

### 🚀 Установка и сборка
1. **Готовый APK:** файл `UnifiedMusic-latest.apk` в [последнем релизе](https://github.com/2012azamatik/Build-Unified-Music-/releases/latest). Также доступен артефакт `unified-music-apks` в [GitHub Actions](https://github.com/2012azamatik/Build-Unified-Music-/actions/workflows/build.yml).
2. **Сборка из исходников** (JDK 17, Android SDK 34/36 и Gradle 8.4+):
   ```bash
   git clone https://github.com/2012azamatik/Build-Unified-Music-.git
   cd Build-Unified-Music-
   gradle assembleDebug
   ```
   Результат: `app/build/outputs/apk/debug/app-debug.apk`.

### 🛟 Резервная копия и откат
Перед глобальным обновлением созданы:
* ветка `backup/main-2026-12-30` — неизменное состояние `main` (коммит `4fe6587`);
* ветка `backup/apk-snapshot-2026-12-30` — запуск CI с готовым резервным APK в артефактах `unified-music-apks`;
* SHA-256 прежнего опубликованного APK: `b1bcbe6d41bfa0b143403c36dd3c60344ac097d003716b3b5bfe8614b1f2d577`.

Чтобы вернуться к прежней версии, соберите ветку `backup/main-2026-12-30` или установите APK из её артефактов CI.

---

## 🇬🇧 English

### ✨ Features
* Three catalogs in one app: Yandex Music (device-code sign-in, WebView OAuth, or token), YouTube Music and Spotify.
* Full-list playback queues from playlists, charts, search, mixes and My Wave; background stream resolution without blocking the UI.
* Queue manager with search, move up/down, remove, shuffle order, deduplicate, and save queue as a mix.
* Persistent full-metadata favorites backed by non-expiring `unresolved://` tokens (legacy favorites migrated automatically).
* Redesigned Now Playing screen with remote cover loading, playback speed, repeat/shuffle, share, EQ, background sleep timer, and a dedicated full-width bottom Lyrics button opening a full-screen synced lyrics view (auto-scroll, tap-to-seek, and transport controls).
* Stream error auto-skip with loop protection, session queue/repeat/shuffle restoration without unwanted autoplay, 400 MB stream cache, offline downloads, and JSON mix import/export.

### 🚀 Download & Build
Download `UnifiedMusic-latest.apk` from the [latest release](https://github.com/2012azamatik/Build-Unified-Music-/releases/latest) or build locally with JDK 17, Android SDK, and Gradle 8.4+ using `gradle assembleDebug`.
