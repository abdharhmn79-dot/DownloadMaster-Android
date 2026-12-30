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
| `:feature:mediaplayer` | Opens files in an installed app |
| `:feature:scheduler` | Daily maintenance with WorkManager |
| `:feature:settings` | Theme, language, download preferences |
| `:feature:cloud` | Provider contract only |

## Engine tests
```
./gradlew :core:engine:test
```
The tests run a real HTTP/HTTPS server on localhost, including a killed-process resume.
The media tests generate HLS and DASH streams with `ffmpeg` and decode the results;
they are skipped when `ffmpeg` and `ffprobe` are not installed.

## Status
Phase 5 (file manager and APK manager).
- RAR extraction covers RAR4; RAR5 and password-protected archives are not supported.
- junrar is under the UnRar licence: it may not be used to create RAR archives.
- XAPK game data (OBB) is not installed.
- Long copies are not run in a foreground service; keep the app open.
- `QUERY_ALL_PACKAGES` is used to compare signatures; Google Play restricts that permission.
