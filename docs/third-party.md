# Third-party software and assets

## Software in the Android build

| Component | License and origin |
| --- | --- |
| CatVod `Spider.java` | AGPL-3.0. Derived from the pinned Box source. See [NOTICE](../NOTICE.md) for upstream history and modifications. |
| AndroidX, including Compose for TV and Media3 | Apache-2.0. [AndroidX](https://github.com/androidx/androidx) and [Media3](https://github.com/androidx/media). |
| Gson and Guava | Apache-2.0. [Gson](https://github.com/google/gson) and [Guava](https://github.com/google/guava). |
| OkHttp and Okio | Apache-2.0. [OkHttp](https://github.com/square/okhttp) and [Okio](https://github.com/square/okio). |
| Kotlin runtime, coroutines and annotations | Apache-2.0. [Kotlin](https://github.com/JetBrains/kotlin), [coroutines](https://github.com/Kotlin/kotlinx.coroutines), [annotations](https://github.com/JetBrains/java-annotations). |
| NanoHTTPD 2.3.1 | BSD-3-Clause. [Versioned upstream license](https://github.com/NanoHttpd/nanohttpd/blob/nanohttpd-project-2.3.1/LICENSE.md). |

See the [resolved runtime coordinates](../LICENSES/release-runtime-dependencies.txt), [embedded dependency notices](../LICENSES/dependency-notices.txt), [Apache-2.0 text](../LICENSES/Apache-2.0.txt), and [NanoHTTPD copyright and license](../LICENSES/NanoHTTPD-BSD-3-Clause.txt). The Gradle wrapper is a build tool and is not packaged in the APK. Its distribution is pinned with a checksum.

## Images, fonts and services

- The app bundles links to open films rather than video files. The titles, creators and source licenses are listed in [NOTICE](../NOTICE.md). A legacy test fixture links to samples hosted by test-videos.co.uk. Linking does not confer permission to rehost them.
- The Android build contains a Roboto Medium numeric font from `androidx.media3:media3-ui:1.3.1`. Google released that generation of Roboto under [Apache-2.0](https://android.googlesource.com/platform/external/roboto-fonts/+/6c03b9c0ea21b7eacca2a5fb8ab2cc34f96bcedd/).
- The About screen includes TMDB attribution. Optional artwork routes may use the existing PROLOGUE image proxy. TMDB branding and artwork remain subject to the [TMDB attribution and API terms](https://developer.themoviedb.org/docs/faq).
- The README image is an existing emulator capture of the About screen. It contains application branding and TMDB attribution, with no film stills or posters. The brand artwork and icon are part of the app resources. Third-party marks retain their respective rights.

Java Spider JARs are loaded from configured sources at runtime. This distribution does not bundle those JARs or a catalog of third-party playback services. Review rights and terms independently before distributing a source list, plugin or media file.

## Third-party account login

QR codes and authorization pages for third-party cloud accounts are provided by the configured third-party source or account service, not by PROLOGUE. PROLOGUE cannot guarantee their safety or availability. Check the provider's official login page and authorization scope before scanning or granting access. The app displays this notice in its scan-to-login dialog.
