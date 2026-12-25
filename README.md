<div align="center">

# 🎵 Unified Music

**Гибридный Android-плеер, объединяющий Яндекс Музыку, YouTube Music и Spotify с единым движком потоков и офлайн-режимом.**

**A hybrid Android music player uniting Yandex Music, YouTube Music, and Spotify with a unified streaming engine and offline mode.**

![Kotlin](https://shields.io)
![Jetpack Compose](https://shields.io)
![Media3](https://shields.io)
![GitHub Actions](https://shields.io)

[⬇️ Скачать последний APK / Download Latest APK](https://github.com)

[🇷🇺 Русский](#-русский) • [🇬🇧 English](#-english)

</div>

---

## 🇷🇺 Русский

### ✨ Возможности
* **Три каталога в одном приложении:**
  * **Яндекс Музыка:** вход по коду устройства (Device Flow) или токену, бесконечная **«Моя волна»**, чарты, «Мне нравится», личные плейлисты и поиск.
  * **YouTube Music:** поиск треков и раздел новинок без входа, а также встроенный вход в Google для личных лайков.
  * **Spotify:** авторизация через **OAuth 2.0 PKCE**, поиск и «Любимые треки».
* **Каскадный резолвер потоков (`YouTubeStreamResolver`):**
  1. **NewPipeExtractor** — прямое извлечение аудиопотоков (`opus` / `aac`).
  2. **Piped API** — резервный каскад серверов с поддержкой прокси.
  3. **Invidious API** — автоматический фолбэк с понижением приоритета медленных узлов и облачным списком серверов из GitHub Gist.
* **Умный плеер (`Media3 ExoPlayer`):**
  * Фоновый сервис `PlaybackService` с управлением из шторки и поддержкой Bluetooth.
  * Потоковый кэш (`SimpleCache` на 400 МБ) и фоновая предзагрузка (**pre-fetch**) следующего трека.
  * Динамический градиент фона плеера под цвет обложки.
* **Офлайн-режим (`TrackDownloader`):**
  * Скачивание треков в `Music/UnifiedMusic` в одно нажатие, автовоспроизведение с диска без интернета и вкладка **«Скачанное»**.
  * Тексты песен через **LrcLib** с локальным кэшем, системный эквалайзер и таймер сна.

### 🚀 Установка и сборка
1. **Готовый APK:** перейдите по [ссылке на последнюю успешную сборку](https://github.com), откройте верхний запуск и скачайте артефакт `app-debug`.
2. **Сборка из исходников:**
   ```bash
   git clone https://github.com
   cd Build-Unified-Music-
   ./gradlew assembleDebug
   ```

---

## 🇬🇧 English

### ✨ Features
* **Three Music Services in One App:**
  * **Yandex Music:** Device Flow / token login, infinite **My Wave** stream, charts, Liked Tracks, personal playlists, and search.
  * **YouTube Music:** Song search and Explore feed without login, plus built-in Google WebView login for liked tracks.
  * **Spotify:** **OAuth 2.0 PKCE** authentication, catalog search, and Saved Tracks.
* **Cascading Stream Resolver (`YouTubeStreamResolver`):**
  1. **NewPipeExtractor** — direct audio stream extraction (`opus` / `aac`).
  2. **Piped API** — multi-instance fallback with proxy support.
  3. **Invidious API** — automatic fallback with slow-node demotion and cloud instance config synced via GitHub Gist.
* **Smart Player (`Media3 ExoPlayer`):**
  * Background `PlaybackService` with media controls and Bluetooth support.
  * 400 MB streaming cache (`SimpleCache`) and background **pre-fetching** of the next track.
  * Dynamic album-art background gradient.
* **Offline Mode (`TrackDownloader`):**
  * One-tap downloads to `Music/UnifiedMusic`, automatic local playback when offline, and a dedicated **Downloaded** tab.
  * **LrcLib** lyrics with offline cache, system Equalizer, and Sleep Timer.

### 🚀 Download & Build
1. **Pre-built APK:** Open the [latest successful workflow run](https://github.com) and download the `app-debug` artifact.
2. **Build from source:**
   ```bash
   git clone https://github.com
   cd Build-Unified-Music-
   ./gradlew assembleDebug
   ```
