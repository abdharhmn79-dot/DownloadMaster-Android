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
| `:feature:browser` | WebView browser that sends files to the queue |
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
Phase 3 (video grabber). Not supported:
- DRM and encrypted streams, including HLS AES-128. They are detected and refused.
- Live streams, multi-period MPDs and subtitle tracks.
- MPEG-TS is saved as `.ts`; it is not converted to MP4.

Also: without an ETag or Last-Modified, resume compares samples of the saved bytes;
Android 15+ limits background data-sync services to 6 hours a day.
