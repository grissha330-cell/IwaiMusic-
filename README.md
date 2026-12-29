# IwaiMusic 0.6.0

A Kotlin + Jetpack Compose Android music player with Media3 playback, local library management, and optional Yandex ID sign-in.

## Implemented

- Material 3 Compose interface, animated navigation, 16 accent palettes, AMOLED mode, glass mode, and selectable wallpaper.
- Local multi-file audio import through Android's Storage Access Framework; persisted URI permissions and a durable searchable library of imported tracks.
- Media3 ExoPlayer + MediaSessionService, system media controls, playback notification, seek, previous/next, shuffle, and repeat-one/repeat-all/off.
- Persistent play queue, queue reorder/removal, favorites, listening history, searchable imported library, and user-created local playlists.
- Local audio metadata extraction (title, artist, album) and embedded cover-art display when available.
- Sleep timer with 15/30/45/60/90 minute presets; timer deadline survives app restarts within the same device boot.
- Local synchronized lyrics import from LRC files, saved per audio track and synchronized to playback position.
- Device audio-effect equalizer integration when the Android device exposes a compatible Equalizer effect.
- Playback error display and retry action.
- Yandex ID Authorization Code + PKCE, state validation, and AES-GCM token storage using Android Keystore.
- Yandex ID profile sync through the documented `login.yandex.ru/info` endpoint: account ID, login, and optional display name/avatar when the OAuth app has the corresponding permissions. The profile is fetched on app open after sign-in and can be refreshed manually.

## Yandex Music catalogue limitation

Yandex ID profile sync is account identity data only; it is not a Yandex Music profile integration. It does not expose Music Plus subscription status, liked tracks, listening history, personal playlists, or recommendations. Yandex ID authentication does not grant access to the Yandex Music catalogue or streaming. This project does not scrape private endpoints or claim catalogue playback is implemented. In-app Yandex catalogue search, albums, playlists, and streaming require a documented, authorized interface and the required permissions. Until then, the player plays local files selected by the user.

## Configure Yandex OAuth

1. Register an OAuth application in Yandex ID as an app for user login.
2. Enable the Yandex ID permissions `login:info` and `login:avatar` for the app; the app requests only these profile fields.
3. Register the exact redirect URI `iwai://oauth/callback`.
4. Add `YANDEX_CLIENT_ID=...` to local Gradle properties.
5. Build with `gradle assembleDebug`.

Never commit an OAuth client secret, access token, or refresh token. The app does not collect Yandex passwords.

## Privacy

The Yandex access token is encrypted using AES-GCM with a non-exportable Android Keystore key. Tokens are not sent to a project server or written to logs. Wallpaper choice, local playlists, history, favorites, queue, and imported local lyrics are stored on-device.
