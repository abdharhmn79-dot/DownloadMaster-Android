# DownloadMaster

Android download manager (`com.downloadmaster.app`). Torrent and magnet links are out of scope by design.

## Requirements
- JDK 17 or newer
- Android SDK 36
- Android 8.0 (API 26) or newer on the device

## Build
```
./gradlew :app:assembleDebug
```
The APK is written to `app/build/outputs/apk/debug/`.

## Modules
| Module | Contents |
|---|---|
| `:app` | Splash, home, bottom navigation |
| `:core:common` | Domain models, repository contracts, add-download use case |
| `:core:engine` | Download engine: parts, resume, retries, queue (plain Kotlin, tested) |
| `:core:background` | Foreground service, resume job, network monitor, folder publishing |
| `:core:database` | Room tables and repository implementations |
| `:core:network` | OkHttp + Retrofit file inspection |
| `:core:storage` | App download folder |
| `:core:security` | Link validation and file-name sanitizing |
| `:core:designsystem` | Theme and shared components |
| `:feature:downloads` | Queue screen |
| `:feature:browser` | Tabbed WebView browser, private tabs, history, bookmarks, ad blocking |
| `:feature:videograbber` | Page media detection and the grabber screen |
| `:core:files` | File operations, search, ZIP/RAR, split-package reading (plain Kotlin, tested) |
| `:feature:filemanager` | File manager, categories, archives, APK inspection and installation |
| `:core:cloud` | Google Drive and Dropbox API clients, Dropbox PKCE (plain Kotlin, tested) |
| `:feature:mediaplayer` | Media3 player, background playback, PiP, floating window |
| `:feature:scheduler` | Daily maintenance with WorkManager |
| `:feature:settings` | Theme, language, download preferences |
| `:feature:cloud` | Cloud sign-in and file browsing |

## Engine tests
```
./gradlew :core:engine:test
```
The tests run a real HTTP/HTTPS server on localhost, including a killed-process resume.
The media tests generate HLS and DASH streams with `ffmpeg` and decode the results;
they are skipped when `ffmpeg` and `ffprobe` are not installed.

## Signing
Google sign-in and in-place updates need the same signing key on every build.
```
keytool -genkeypair -keystore signing.jks -storetype PKCS12 -alias dm -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 signing.jks
```
Add repository secrets `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`,
`SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`. Never commit the keystore.

## Cloud accounts
- Google Drive: in Google Cloud Console enable the Drive API, set up the consent screen
  (add yourself as a test user) and create an Android OAuth client with the package name
  `com.downloadmaster.app` and the SHA-1 from `keytool -list -v -keystore signing.jks`.
  `drive.readonly` is a restricted scope: publishing to others requires Google's verification.
- Dropbox: create an app with scopes `files.metadata.read` and `files.content.read`, add the
  redirect URI `downloadmaster://oauth/dropbox`, and enter its app key in the Cloud screen.
- MEGA: not integrated.

## Status
Phase 6 (player and cloud). Cloud services have only been tested against a local fake server.
