<p align="center"><img src="docs/images/prologue-readme-banner.png" alt="PROLOGUE · 序幕" width="100%"></p>

<p align="center"><strong>Made for the big screen. All eyes on the film.</strong></p>

PROLOGUE is a free, open-source media client for Android TV. It’s my personal exploration of how browsing and watching films can feel on a TV with just a remote.

<p align="center"><img alt="Android TV" src="https://img.shields.io/badge/Android_TV-5.0%2B-29333d?style=flat-square"> <a href="LICENSE"><img alt="AGPL-3.0" src="https://img.shields.io/badge/license-AGPL--3.0-44474d?style=flat-square"></a></p>

<p align="center"><a href="https://github.com/zanekkz/prologue-tv/releases/latest"><strong>Download the latest release</strong></a>　·　<a href="README.md">简体中文</a></p>

<img src="docs/screenshots/1.0.2/home.jpg" alt="Home with Spider-Man: Brand New Day and weekly picks" width="100%">

## The opening scene

A still, a title and a short synopsis set the scene. Scroll down for this week’s picks or return to a film you started earlier.

<img src="docs/screenshots/1.0.2/library.jpg" alt="Browsing the Blender Studio collection" width="100%">

### Search from the sofa

Four columns of posters sit beside the keyboard. Move focus to the results and the keyboard slides away, making room for six columns.

<img src="docs/screenshots/1.0.2/keyboard.jpg" alt="Four columns beside the keyboard" width="49%"> <img src="docs/screenshots/1.0.2/search.jpg" alt="Six columns of search results" width="49%">

### From synopsis to screen

Open the synopsis for a closer look. Back on the details page, choose a stream or episode and preview it when available.

<img src="docs/screenshots/1.0.2/synopsis.jpg" alt="Spider-Man: Brand New Day synopsis" width="100%">

### Keep the picture in view

Playback controls stay near the bottom of the screen. Jump ten seconds in either direction, switch audio tracks or adjust subtitles.

<img src="docs/screenshots/1.0.2/player.jpg" alt="Big Buck Bunny with playback controls" width="100%">

### Pick up where you left off

A still and a progress bar mark your place on the home screen. Episodes are grouped by series, each with its own saved position.

<img src="docs/screenshots/1.0.2/resume.jpg" alt="Continue watching with three saved positions" width="100%">

## Features

- Home recommendations, TMDB metadata, posters and title artwork
- Support for compatible TVBox sources, search, multiple streams and episode selection
- Automatic previews, local playback history, audio and subtitle settings, and in-app updates

<img src="docs/screenshots/1.0.2/settings.jpg" alt="Playback and subtitle settings" width="100%">

## Download and install

Screenshots show a test build of 1.0.2. It is not yet released. The links below are for the public 1.0.0 repack.

> If you installed the original 1.0.0 (`dev.prologue.v2`), install the new app manually. You can keep the old app. Sources, settings and history won’t transfer automatically. The repack (`dev.prologue`) supports an in-place upgrade once 1.0.2 is released.

| Android system architecture | APK |
|---|---|
| ARM64 · 64-bit | [arm64-v8a](https://github.com/zanekkz/prologue-tv/releases/download/v1.0.0/prologue-1.0.0-arm64-v8a.apk) |
| ARMv7 · 32-bit | [armeabi-v7a](https://github.com/zanekkz/prologue-tv/releases/download/v1.0.0/prologue-1.0.0-armeabi-v7a.apk) |

Choose the APK for the Android system on your TV. Some TVs with a 64-bit processor run 32-bit Android. [SHA-256](https://github.com/zanekkz/prologue-tv/releases/download/v1.0.0/SHA256SUMS.txt)

After installation, add a compatible source you’re authorized to use under Settings → Media sources. For artwork and metadata, enter your own API key under Home & TMDB.

## Privacy

Viewing history stays on your device. In 1.0.2, basic usage and performance statistics are enabled by default to help assess compatibility, feature use and stability. Analytics excludes search terms, titles watched, viewing history, source and stream URLs, and credentials. Disable analytics or delete statistics for this installation under Settings → About PROLOGUE → Privacy.

## About the project

I started PROLOGUE to make browsing films with a remote feel as natural as leafing through a film catalogue. Share your experience on [GitHub Issues](https://github.com/zanekkz/prologue-tv/issues).

## Build from source

Use JDK 17 and Android SDK 34. Set the SDK path using `local.properties.example`, then run

```sh
bash ./gradlew :app:assembleDebug
```

The public source tree currently corresponds to the original release. See the [build and release guide](docs/releasing.md).

## Credits and license

Selected metadata and artwork are provided by [TMDB](https://www.themoviedb.org/). This product uses the TMDB API but is not endorsed or certified by TMDB.

Open movies and posters in the screenshots are from [Blender Studio](https://studio.blender.org/films/). [Big Buck Bunny](https://peach.blender.org/about/) © 2008 Blender Foundation · [Sintel](https://durian.blender.org/) © 2010 Blender Foundation · [Tears of Steel](https://mango.blender.org/) © 2012 Blender Foundation · [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)

PROLOGUE does not host or distribute films. Use only authorized sources and content. Third-party artwork belongs to its respective owners.

[AGPL-3.0](LICENSE) · [NOTICE](NOTICE.md) · [Third-party notices](docs/third-party.md)
