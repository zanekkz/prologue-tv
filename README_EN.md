<img src="docs/images/prologue-readme-banner.png" alt="PROLOGUE · 序幕" width="760">

**A cinematic experience for Android TV.**

PROLOGUE is a free, open-source video client designed for Android TV. Connect compatible third-party sources to browse, search, look up titles, and play videos in one app.

The interface is designed for the big screen. From the homepage backdrops and title details to remote navigation and playback controls, PROLOGUE keeps the experience simple so the content can take center stage.

[GitHub downloads](https://github.com/zanekkz/prologue-tv/releases) · [Gitee downloads](https://gitee.com/zanekkz/prologue-tv/releases) · [简体中文](README.md)

## Features

### Immersive home screen

The homepage is built around film and television imagery. Large backdrops frame the title, synopsis, and related details with minimal interface elements.

The home screen includes a featured carousel, recommendations, and Continue Watching. Browse for something to watch or return to an unfinished film or episode when you open the app.

### TMDB metadata

The Movie Database (TMDB) provides film and television details and artwork, including high-resolution posters, backdrops, transparent title logos, synopses, ratings, and release information.

You can browse your configured sources or use TMDB to discover other films and series. Use **Find Sources** to search your existing sources for a matching title.

TMDB provides information and images only. Playback content comes from the sources you configure.

### Third-party sources

Import compatible TVBox sources, including Type 1 JSON APIs and Type 3 Java Spider plugins.

Once a source is added, you can browse categories, search for titles, view details, switch streams, and select episodes from within the app.

PROLOGUE has no built-in streaming library. Availability and playback depend on the sources you configure.

### TV remote controls

The interface is designed around the Android TV remote.

Browse the home screen, enter a search, select an episode, and control playback with the directional pad and select button. Clear focus indicators, predictable navigation, and layouts designed for TV viewing distances make everyday controls easy to find.

### Player

The built-in player groups progress, title information, and common controls along the bottom of the screen to keep more of the picture visible.

Play or pause, seek, skip forward or back by 10 seconds, and switch between available audio and subtitle tracks.

You can adjust subtitle size, position, and timing. Available tracks and subtitle features depend on the source and media file.

### Continue Watching

PROLOGUE stores playback progress locally so you can pick up where you left off.

Progress is saved for both films and series. Episodes are tracked individually, while the home screen groups episodes under their series so one show does not crowd the list.

Watch history retains the original episode names and supports manual removal.

### In-app updates

PROLOGUE can check for and download new versions within the app.

The app checks in the background at startup and shows a notice on the home screen if an update is available, without interrupting what you are doing. You can also check manually under **Settings → About PROLOGUE**.

Update downloads display progress and can be canceled or retried. The app checks the APK's integrity. GitHub is the primary update source, with Gitee as a fallback.

Once the download is complete, Android's package installer handles installation and asks you to confirm.

## Screenshots

![The PROLOGUE home screen featuring Spider-Man: Brand New Day](docs/screenshots/home.jpg)

<details>
<summary>View title details, search, the player, and settings</summary>

| Title details | Search |
| --- | --- |
| ![Title details and video preview](docs/screenshots/detail.jpg) | ![TV remote search keyboard](docs/screenshots/search.jpg) |
| **Player** | **Settings and updates** |
| ![Video player and playback controls](docs/screenshots/player.jpg) | ![About PROLOGUE and Check for Updates](docs/screenshots/about-android-tv.png) |

The title and player screenshots show *Tears of Steel* by the [Blender Foundation](https://mango.blender.org/about/), licensed under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). All screenshots were captured from the running app.

</details>

## Download and install

PROLOGUE provides APKs for Android TV.

**Download links**

[GitHub Releases](https://github.com/zanekkz/prologue-tv/releases) is the official release page.

[Gitee Releases](https://gitee.com/zanekkz/prologue-tv/releases) is the alternative download source for mainland China.

Choose the APK that matches your TV's Android system architecture.

| System architecture | APK suffix |
| --- | --- |
| ARM64 / 64-bit | `arm64-v8a.apk` |
| ARMv7 / 32-bit | `armeabi-v7a.apk` |

Some TVs with 64-bit processors run 32-bit Android. Choose based on the installed Android system.

Open the downloaded APK with a file manager on the TV. On the first install, Android may ask you to allow that app to install packages.

The release page provides SHA-256 checksums for verifying the APK.

## Build from source

PROLOGUE is written in Kotlin and Java.

Build requirements

- JDK 17
- Android SDK Platform 34
- Android SDK Build-Tools 30.0.3

Configure the Android SDK path, then run the following command.

```bash
./gradlew :app:assembleDebug
```

Debug APKs are written to `app/build/outputs/apk/debug/`.

The first build needs an internet connection to download Gradle and its dependencies.

Official APKs use a dedicated signing certificate. The signing private key is kept outside the public repository.

See [`docs/releasing.md`](docs/releasing.md) for the release process.

### TMDB setup

PROLOGUE can retrieve metadata and artwork through the TMDB API.

Public builds do not include TMDB API credentials. Enter your own credential in the app. Availability depends on your network and the TMDB API service.

## Development and feedback

PROLOGUE is under active development. Some devices, sources, or media formats may have compatibility issues.

Report issues through [GitHub Issues](https://github.com/zanekkz/prologue-tv/issues). Include your device model, Android version, PROLOGUE version, and steps to reproduce the issue.

Keep configurations containing private sources, credentials, or other sensitive information out of public reports.

## Third-party services and notices

PROLOGUE is a video client and media player. It does not host or distribute films or series. Make sure you have permission to use the sources and content you access.

Metadata and images are provided by The Movie Database (TMDB).

This product uses the TMDB API but is not endorsed or certified by TMDB.

The project uses open-source components such as AndroidX, Media3, and OkHttp, and includes compatibility code for the TVBox ecosystem.

See [`NOTICE.md`](NOTICE.md) and [`docs/third-party.md`](docs/third-party.md) for third-party copyrights, licenses, and modification notices.

## License

PROLOGUE is open source under the GNU Affero General Public License v3.0 (AGPL-3.0).

Follow the applicable license terms when using, modifying, or redistributing the project code.

See [`LICENSE`](LICENSE) for the full text.
