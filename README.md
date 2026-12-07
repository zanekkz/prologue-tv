<p align="center">
  <img src="docs/prologue-banner.png" alt="PROLOGUE 序幕" width="720">
</p>

<h1 align="center">PROLOGUE</h1>
<p align="center">A cinematic experience for Android TV.</p>

<p align="center">
  <a href="https://github.com/zanekkz/prologue-tv/releases"><strong>Download for Android TV</strong></a>
  &nbsp;·&nbsp;
  <a href="https://gitee.com/zanekkz/prologue-tv/releases">Gitee mirror</a>
  &nbsp;·&nbsp;
  <a href="#build-from-source">Build from source</a>
</p>

PROLOGUE is a free, open-source video client built around the TV remote. Browse and search the sources you configure, pick up where you left off, and switch audio or subtitles from the player.

## Watching with PROLOGUE

- **Browse from the sofa.** Use the directional pad to move through catalogs, search results, and title details.
- **Pick up where you left off.** Return to in-progress titles from Continue Watching.
- **Adjust playback on the TV.** Switch available audio and subtitle tracks during playback. Subtitle settings include size, position, and delay.
- **Bring your own sources.** Import Type 1 JSON sources or compatible Type 3 Java Spider configurations. The app includes a small collection of open-film samples.

## Install on your TV

The first release is being prepared. APKs will appear on the release pages when it is published.

Download the APK from [GitHub Releases](https://github.com/zanekkz/prologue-tv/releases) or the [Gitee mirror](https://gitee.com/zanekkz/prologue-tv/releases).

| Android system | APK ending |
| --- | --- |
| 64-bit ARM | `arm64-v8a.apk` |
| 32-bit ARM | `armeabi-v7a.apk` |

Choose for the Android system installed on the TV. Some TVs with 64-bit processors run 32-bit Android. Verify the APK against `SHA256SUMS.txt`, then open it on the TV. If Android prompts you, allow the file-opening app to install it.

Official builds can check for updates under **Settings → About PROLOGUE**. The app checks GitHub first and uses Gitee as a fallback. An existing installation can update in place when its signing certificate matches the new APK.

![About PROLOGUE and the in-app update control on Android TV](docs/screenshots/about-android-tv.png)

*About PROLOGUE on an Android TV emulator, captured from a development build.*

## Build from source

The source tree will be available with the first release.

Install **JDK 17**, **Android SDK Platform 34**, and **Android SDK Build-Tools 30.0.3**. Set `ANDROID_HOME` to your SDK directory or set `sdk.dir` in `local.properties`.

```sh
./gradlew :app:assembleDebug
```

Both debug APKs are written to `app/build/outputs/apk/debug/`. The first build needs internet access for Gradle and dependencies. The release guide is included in the source tree.

## Sources and attribution

Playback comes from the sources you configure. Use sources you are authorized to access and Java plugins you trust. The built-in samples and third-party components are credited in the notices and third-party inventory included with the source.

TMDB provides optional artwork and metadata when you configure your own credential on the device. Public builds ship without a TMDB credential. This product uses the TMDB API but is not endorsed or certified by TMDB.

## License

PROLOGUE is released under the GNU Affero General Public License, version 3.
