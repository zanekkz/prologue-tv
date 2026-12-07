# PROLOGUE

A cinematic experience for Android TV.

PROLOGUE is a free, open-source video client built for the television remote. Browse and search sources you configure, resume playback, and adjust audio and subtitles without leaving the player.

- Remote-first navigation, title details, and continue watching.
- Media3 playback with audio and subtitle track controls.
- Import Type 1 JSON sources and compatible Type 3 Java Spider configurations.
- Check for updates from About PROLOGUE in official builds.

![About PROLOGUE on Android TV](docs/screenshots/about-android-tv.png)

*About PROLOGUE, captured on an Android TV emulator using a local test build.*

## Download and install

[GitHub Releases](https://github.com/zanekkz/prologue-tv/releases) is the official download channel. [Gitee Releases](https://gitee.com/zanekkz/prologue-tv/releases) is the mainland China mirror.

1. Choose `arm64-v8a` for 64-bit Android or `armeabi-v7a` for 32-bit Android. Choose for the installed Android system, even when the TV's processor supports both.
2. Verify the APK against `SHA256SUMS.txt` on the release page.
3. Open the APK on the TV and grant the file-opening app permission to install it if Android prompts you. Updates require a compatible signing certificate.

## Build from source

Use JDK 17, Android SDK Platform 34, and Android SDK Build-Tools 30.0.3. Point `ANDROID_HOME` to your SDK, or copy `local.properties.example` to `local.properties` and set `sdk.dir`.

```sh
./gradlew :app:assembleDebug
```

Both APKs are written to `app/build/outputs/apk/debug/`. A first build needs access to the Gradle distribution and the dependency repositories configured in the project. For release signing, update manifests, and source archives, see [Releasing PROLOGUE](docs/releasing.md).

## Sources and services

Playback uses compatible sources you configure. The application includes links to open-film samples. Third-party source configurations and Java plugins have their own terms. Import only sources you are authorized to use and Java plugins you trust.

TMDB is optional for metadata and artwork. You can enter your own credential in the app on your device. Public builds ship without a TMDB credential. This product uses the TMDB API but is not endorsed or certified by TMDB.

## License

PROLOGUE is distributed under the [GNU Affero General Public License, version 3](LICENSE). See [NOTICE](NOTICE.md) and [third-party software and assets](docs/third-party.md) for attribution and license details.
