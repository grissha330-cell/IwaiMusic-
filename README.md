# IwaiMusic

A lightweight Android music-client UI prototype built with Kotlin and Jetpack Compose.

## Current UI (0.3.0)
- Material 3-inspired expressive layout with restrained ambient blur.
- Spring-animated press feedback and smooth screen/accent transitions.
- 16 accent palettes.
- AMOLED black mode.
- Optional glass appearance.
- User-selected wallpaper through Android Storage Access Framework.
- Accent, AMOLED, glass mode, and wallpaper URI preferences persist with Preferences DataStore.
- Focused sections: Home, Search, Library, Player, Settings.
- No concerts, books, podcasts, video, ticketing, or unrelated features.

## Current limitations
This remains a UI prototype. Playback controls are visual only; there is no audio stream or Yandex Music catalogue integration yet. Yandex ID OAuth and music access must be implemented only through documented and approved interfaces. OAuth login does not itself grant access to private catalogue or streaming endpoints.

No account tokens are stored by this prototype. User-selected wallpaper remains local; the app stores only its persistable content URI in Preferences DataStore.

## Build
GitHub Actions builds a debug APK on pushes to `main`. Open in Android Studio with JDK 17 to build locally.
