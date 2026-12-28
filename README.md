# IwaiMusic

A lightweight Android music-client UI prototype built with Kotlin and Jetpack Compose.

## Current UI
- Material 3-inspired expressive layout with restrained blur and ambient color bloom.
- Animated screen transitions and smoothly animated accent-color changes.
- 12 accent palettes.
- AMOLED black mode.
- User-selected wallpaper through Android's document picker.
- Focused sections: Home, Search, Library, Player, Settings.
- No concerts, books, podcasts, video, ticketing, or unrelated features.

## Current limitations
This is a UI prototype. Playback controls are visual only; there is no audio stream or Yandex Music catalogue integration yet. Yandex ID OAuth and music access must be implemented only through documented and approved interfaces. OAuth login does not itself grant access to private catalogue or streaming endpoints.

Wallpaper selection uses Android's Storage Access Framework and retains a persistable URI grant when the provider supports it. App preferences are not yet persisted across process restarts.

## Build
Open in Android Studio with JDK 17, sync Gradle, then run the app. GitHub Actions workflow builds a debug APK on push.
