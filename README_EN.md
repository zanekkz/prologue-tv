<p align="center"><img src="docs/images/prologue-readme-banner.png" alt="PROLOGUE · 序幕" width="100%"></p>

<p align="center"><strong>Made for the big screen. All eyes on the film.</strong></p>

<p align="center">PROLOGUE is a free, open-source media client for Android TV, designed for cinematic visuals, intuitive remote controls and simple playback.</p>

<p align="center">
  <a href="https://prologue-tv-download.pages.dev/"><strong>Official download &amp; installation guide</strong></a>
  &nbsp; · &nbsp; <a href="README.md">简体中文</a>
  &nbsp; · &nbsp; <a href="LICENSE"><img alt="AGPL-3.0" src="https://img.shields.io/badge/AGPL--3.0-333942?style=flat-square" align="middle"></a>
</p>

<img src="docs/screenshots/1.0.91/home-wide.jpg" alt="PROLOGUE home screen" width="100%">
<p align="center"><sub>Android TV emulator · v1.0.91 · Open movies from Blender Studio, with sample viewing history.</sub></p>


## The viewing experience

### Discover films and series

Explore films and series through high-resolution posters, backdrops, title artwork and metadata from TMDB.

<img src="docs/screenshots/1.0.91/library.jpg" alt="Media library" width="100%">

### Designed for the remote

A search layout tailored to the big screen, clear focus indicators and smooth transitions make browsing and searching easy.

<p align="center">
  <img src="docs/screenshots/1.0.91/keyboard.jpg" alt="Search keyboard" width="49%">
  <img src="docs/screenshots/1.0.91/search.jpg" alt="Search results" width="49%">
</p>

### From discovery to playback

Read the synopsis and explore details, watch automatic previews, switch streams and choose episodes.

<img src="docs/screenshots/1.0.91/archive.jpg" alt="Synopsis" width="100%">

### Focus on the picture

A clean player lets you seek, fast-forward, rewind, switch audio tracks and adjust subtitles.

<img src="docs/screenshots/1.0.91/player.jpg" alt="Full-screen playback controls with a silent demo made from a Big Buck Bunny still" width="100%">

### Pick up where you left off

Viewing history stays on your device, grouped by title. Each episode has its own saved position.

<img src="docs/screenshots/1.0.91/synopsis.jpg" alt="Resume playback from the film detail screen" width="100%">

### Make it yours

Customize the home screen, media sources and playback preferences, and update PROLOGUE in the app.

<img src="docs/screenshots/1.0.91/settings.jpg" alt="Playback and subtitle settings" width="100%">


## Download and install

**[Open the official download page](https://prologue-tv-download.pages.dev/)** to download the latest stable APK directly.

1. Choose the 32-bit (`armeabi-v7a`) or 64-bit (`arm64-v8a`) package that matches your TV. If you are unsure, try 32-bit first, then 64-bit if it is incompatible.
2. Copy the APK to a USB drive, plug it into your TV, and open the file using its file manager. You can also transfer it from an Android phone or download it using the TV browser, if supported.
3. The download page includes detailed installation instructions, including guidance for using an AI assistant (currently in Chinese).

Starting with 1.0.8, TMDB metadata is available through the built-in service without configuring a personal API key. You can still use your own key under **Settings → Home & TMDB**. Manage media sources under **Settings → Media sources** and use only content you are authorized to access.

PROLOGUE is designed for Android TVs and TV boxes that support APK installation.

Alternative downloads: [Gitee releases](https://gitee.com/zanekkz/prologue-tv/releases) · [GitHub Releases](https://github.com/zanekkz/prologue-tv/releases/latest)


## Privacy

Viewing history is stored locally. Basic usage and performance analytics are enabled by default to help assess device compatibility, feature usage and app stability.

Analytics excludes search terms, what you watch, viewing history, media source URLs, stream URLs and credentials. Under **Settings → About PROLOGUE → Privacy**, you can turn off analytics or delete analytics data for this installation.


## Build from source

Use JDK 17 and Android SDK 34. Set the SDK path following `local.properties.example`, then run

```sh
bash ./gradlew :app:assembleDebug
```

See the [build and release guide](docs/releasing.md).


## About the project

PROLOGUE is a personal open-source project exploring visual design and the viewing experience on large screens. Share your experience, report issues or suggest improvements on [GitHub Issues](https://github.com/zanekkz/prologue-tv/issues).


## Credits and license

Some metadata and images are provided by [TMDB](https://www.themoviedb.org/).

This product uses the TMDB API but is not endorsed or certified by TMDB.

Open movies and artwork · [Blender Studio](https://studio.blender.org/films/)

- Big Buck Bunny, Sintel, Tears of Steel © Blender Foundation · [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)
- Elephants Dream © Blender Foundation / Netherlands Media Art Institute · [CC BY 2.5](https://creativecommons.org/licenses/by/2.5/)
- Spring, Coffee Run, WING IT!, Sprite Fright © Blender Foundation / Blender Studio · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)

PROLOGUE does not host or distribute video content. Use only authorized sources and content. Third-party materials belong to their respective rights holders.

[AGPL-3.0](LICENSE) · [NOTICE](NOTICE.md) · [Third-party notices](docs/third-party.md)
