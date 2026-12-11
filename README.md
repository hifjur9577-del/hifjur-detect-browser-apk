# Hifjur Detect Browser — Android APK

Fiery-style detect browser for Hafiz: WebView browser (address bar,
back/forward/reload, login cookies persist) with a floating orange
download button. Media resources loaded in the WebView
(.mp3/.m4a/.wav/.ogg/.aac/.flac/.mp4/.webm/.mkv/.mov/.m3u8) are
detected via shouldInterceptRequest; tapping the orange button lists
them and downloads via DownloadManager (with cookies + UA).

- Package: `live.hifjur.detectbrowser`, version 1.0, minSdk 21.
- Build: GitHub Actions (Temurin JDK 17, SDK 34, Gradle 8.7),
  debug-signed with committed public debug keystore.
