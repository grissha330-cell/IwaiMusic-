# IwaiMusic 0.5.0

Android music-client foundation using Kotlin, Jetpack Compose, AndroidX Media3 and Yandex ID OAuth Authorization Code + PKCE.

## Implemented
- 16 accent palettes, AMOLED mode, glass mode, wallpaper URI persistence.
- Animated Compose UI.
- Yandex ID browser authorization flow using Authorization Code + PKCE.
- OAuth state validation and one-time code exchange.
- Access token encrypted at rest with an AES-GCM key held by Android Keystore.
- Media3 ExoPlayer + MediaSessionService with a real Compose MediaController connection.
- Local audio import from Android document picker, multi-file playback queue, play/pause, previous/next, seek bar, and live playback progress.
- MediaSession integration enables Android system media controls and playback notification while media is active.

## Configure Yandex OAuth
1. Create an OAuth application in Yandex ID.
2. Register the exact redirect URI: `iwai://oauth/callback`.
3. Add the public application ID to your local Gradle properties as `YANDEX_CLIENT_ID=...`.
4. Build with `gradle assembleDebug`.

Do not commit a client secret or access token. The app does not collect Yandex passwords.

## Important service limitation
Yandex ID OAuth authenticates the user; it does not automatically grant access to Yandex Music catalogue or streaming. There is no general public third-party Yandex Music streaming API documented for this client. The Media3 engine currently plays user-selected local audio files. A documented, authorized Yandex Music catalogue/stream interface is still required before in-app Yandex catalogue playback can be added; private endpoints are not scraped.

## Privacy
The OAuth access token is encrypted using AES-GCM with a non-exportable Android Keystore key. No token is sent to a project server or written to logs. Logging out removes the encrypted token and its Keystore key. Wallpaper URI is stored locally in Preferences DataStore.
