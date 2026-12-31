# Source attribution

Spider.java is extracted from takagen99/Box via the adjacent PROLOGUE Box working tree (baseline 258a5fef61578869ae905ca230bdde9e99fc19a8), under AGPL-3.0; see LICENSE. safeDns uses Dns.SYSTEM instead of the old application's DNS singleton. Method signatures are retained for plugin binary compatibility.

SourceAdapter adapts the config sites/spider, csp_ class naming, optional Init.init(Context), home/category/detail/player protocol from ApiConfig/JarLoader/SourceViewModel. No TVBox UI, application singleton, database, TMDB, account or private configuration is included.

Public external configuration: https://raw.githubusercontent.com/FongMi/CatVodSpider/main/json/config.json . It is fetched on demand; third party plugins are not redistributed in this tree.

Public playback fixture uses Big Buck Bunny and Jellyfish samples from https://test-videos.co.uk/ . The fixture is explicitly not an existing Spider compatibility result.

The minimal Net host implementation follows the public binary field/method contracts in FongMi/TV catvod Spider and JarLoader, independently implemented with OkHttp. It does not embed FongMi Runtime or application/UI code. Spider.client and SpiderDebug.log bridge the older Qist plugin ABI. Public selected sources are derived from https://github.com/qist/tvbox/blob/master/0827.json ; plugin JARs remain on-demand external downloads with MD5 verification.

### Blender 开放电影

- Big Buck Bunny © Blender Foundation，CC BY 3.0。[媒体与署名](https://commons.wikimedia.org/wiki/File:Big_Buck_Bunny_alt.webm)
- Elephants Dream © Blender Foundation / Netherlands Media Art Institute，CC BY 2.5。[媒体与署名](https://commons.wikimedia.org/wiki/File:Elephants_Dream_(2006)_1080p24.webm)

- Spring © Blender Foundation、Coffee Run © Blender Foundation、WING IT! © Blender Studio。三部作品均采用 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。[Spring](https://commons.wikimedia.org/wiki/File:Spring_-_Blender_Open_Movie.webm) · [Coffee Run](https://commons.wikimedia.org/wiki/File:Coffee_Run_-_Blender_Open_Movie-full_movie.webm) · [WING IT!](https://commons.wikimedia.org/wiki/File:WING_IT!_-_Blender_Open_Movie-full_movie.webm)

### Spider source and local modifications

The Box source at the pinned baseline above is available at
https://github.com/takagen99/Box/blob/258a5fef61578869ae905ca230bdde9e99fc19a8/app/src/main/java/com/github/catvod/crawler/Spider.java .
Box is a fork of CatVodTVOfficial/TVBoxOSC. The earliest file addition found in
its available history is commit c17f657b58e06f46c0ec60e0fded7e5628946059
(2022-06-23, authored by SDL). The baseline repository includes AGPL-3.0.
A file-level grant from an earlier source has not been independently verified.

PROLOGUE also removed the old host imports and added the `siteKey`, `net`
and `client()` compatibility surfaces. The changes are present in the PROLOGUE
baseline of November 2026. The original method bodies remain covered by the
upstream license. The third-party dependency and asset inventory is in
[docs/third-party.md](docs/third-party.md).

序幕使用 FFmpeg 8.1.4 音频解码库，版权归 FFmpeg 开发者所有，按 GNU LGPL 2.1 或后续版本授权。完整许可见 ffmpeg-lgpl-2.1.txt。对应源码、构建及替换说明随安装包一同提供。
FFmpeg 8.1.4 (https://ffmpeg.org/), copyright the FFmpeg developers.
Unmodified shared libraries under LGPL v2.1 or later. See ffmpeg-license.md.
The terms for this app permit modification for personal use and reverse
engineering for debugging such modifications as required by LGPL 2.1 §6.
AndroidX Media3 decoder_ffmpeg 1.3.1, Copyright The Android Open Source
Project, Apache License 2.0 (see media3-apache-2.0.txt).
https://github.com/androidx/media/tree/1.3.1/libraries/decoder_ffmpeg
