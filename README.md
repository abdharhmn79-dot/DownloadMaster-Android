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
| `:feature:filemanager` | Files screen |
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
Phase 4 (browser).
- Private tabs need a WebView with multi-profile support; otherwise they are unavailable.
- Ad blocking works on domains. Cosmetic filters and path rules of Adblock lists are ignored.
- DRM and encrypted streams, live streams and multi-period MPDs are not downloaded.
- Android 15+ limits background data-sync services to 6 hours a day.
