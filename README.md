<img src="docs/images/prologue-readme-banner.png" alt="PROLOGUE · 序幕" width="760">

**A cinematic experience for Android TV.**

PROLOGUE 是一款专为 Android TV 设计的免费开源影视客户端。支持接入兼容的第三方影视源，集影视浏览、搜索、影片资料和播放功能于一体。

项目注重电视大屏上的视觉表现与操作体验。从首页的电影背景、影片详情的信息布局，到遥控器导航和播放器控制，都尽可能保持简洁、自然，让注意力回到影视内容本身。

[GitHub 下载](https://github.com/zanekkz/prologue-tv/releases) · [Gitee 下载](https://gitee.com/zanekkz/prologue-tv/releases) · [English](README_EN.md)

## 特色功能

### 沉浸式首页

PROLOGUE 采用以影视画面为中心的首页设计。大幅背景图、影片标题、简介与相关信息自然融入画面，减少不必要的界面元素。

首页支持影片轮播、内容推荐和继续观看。打开应用即可浏览感兴趣的作品，也能快速回到尚未看完的电影或剧集。

### TMDB 影视资料

通过 The Movie Database（TMDB）获取更丰富的影片资料与视觉素材，包括高清海报、背景剧照、透明标题 Logo、影片简介、评分及上映信息等。

除了浏览已配置影视源中的内容，也可以通过 TMDB 发现其他电影和电视剧，并使用「查找片源」功能，在现有影视源中搜索对应作品。

TMDB 仅提供影视资料和图片，实际播放内容由用户配置的影视源决定。

### 第三方影视源

支持导入兼容的 TVBox 格式影视源，包括 Type 1 JSON 接口和 Type 3 Java Spider 插件源。

添加影视源后，可以在应用内浏览分类、搜索影片、查看详情、切换播放线路和选择剧集，无需在不同应用之间反复切换。

PROLOGUE 不提供内置影视资源库，内容的可用性与播放效果取决于用户配置的影视源。

### 电视遥控器交互

PROLOGUE 的界面和交互围绕 Android TV 遥控器设计。

从首页浏览、搜索输入到影片选集与播放控制，均可通过方向键和确认键完成。清晰的焦点状态、合理的操作路径和适合电视观看距离的信息布局，让日常使用更加直接。

### 播放器

内置播放器采用简洁的控制界面，将播放进度、影片信息和常用操作集中在屏幕下方，尽量减少对画面的遮挡。

支持播放与暂停、进度调整、10 秒快进快退，以及可用音轨和字幕轨道的切换。

字幕可根据需要调整大小、位置和时间偏移。具体可用的音视频轨道与字幕功能取决于播放源和媒体文件。

### 继续观看

PROLOGUE 会在本地保存观看进度，方便下次从上次的位置继续播放。

电影与电视剧均支持进度记录。对于电视剧，不同剧集的观看进度独立保存，首页则按作品聚合展示，避免同一部剧的多集记录占据过多空间。

观看记录保留原始剧集名称，并支持手动移除。

### 应用内更新

PROLOGUE 支持在应用内检查和下载新版本。

启动应用时会在后台检查更新，有新版本时通过首页提示告知用户，不打断当前操作。也可以在「设置 → 关于 PROLOGUE」中手动检查更新。

更新下载支持进度显示、取消和重试，并对安装包进行完整性校验。GitHub 作为主要更新源，Gitee 作为备用源。

下载完成后，由 Android 系统安装器执行安装，更新过程需要用户确认。

## 项目截图

![PROLOGUE 首页，正在展示《蜘蛛侠：崭新之日》](docs/screenshots/home.jpg)

<details>
<summary>查看影片详情、搜索、播放器与设置</summary>

| 影片详情 | 搜索 |
| --- | --- |
| ![影片详情与预览](docs/screenshots/detail.jpg) | ![遥控器搜索键盘](docs/screenshots/search.jpg) |
| **播放器** | **设置与更新** |
| ![播放器与进度控制](docs/screenshots/player.jpg) | ![关于 PROLOGUE 与检查更新](docs/screenshots/about-android-tv.png) |

影片详情与播放器截图中的《钢铁之泪》来自 [Blender Foundation](https://mango.blender.org/about/)，采用 [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)。截图来自实际运行的 PROLOGUE。

</details>

## 下载与安装

PROLOGUE 提供适用于 Android TV 的 APK 安装包。

**下载地址**

[GitHub Releases](https://github.com/zanekkz/prologue-tv/releases)：官方版本发布页面。

[Gitee Releases](https://gitee.com/zanekkz/prologue-tv/releases)：国内备用下载地址。

根据电视实际运行的 Android 系统架构选择安装包：

| 系统架构      | APK 后缀          |
| ------------- | ----------------- |
| ARM64 / 64 位 | `arm64-v8a.apk`   |
| ARMv7 / 32 位 | `armeabi-v7a.apk` |

部分电视使用 64 位处理器，但运行的是 32 位 Android 系统，安装时应以系统架构为准。

下载 APK 后，可以通过文件管理器在电视上打开并安装。首次安装可能需要授予相应的应用安装权限。

发布页面提供 SHA-256 校验文件，可用于验证安装包完整性。

## 从源码构建

PROLOGUE 使用 Kotlin 和 Java 开发。

构建环境：

- JDK 17
- Android SDK Platform 34
- Android SDK Build-Tools 30.0.3

配置 Android SDK 路径后，执行：

```bash
./gradlew :app:assembleDebug
```

Debug APK 输出至 `app/build/outputs/apk/debug/`。

首次构建需要联网下载 Gradle 及相关依赖。

官方 APK 使用独立签名证书，签名私钥不包含在公开仓库中。

详细发布流程参阅 [`docs/releasing.md`](docs/releasing.md)。

### TMDB 配置

PROLOGUE 支持使用 TMDB API 获取影视资料和图片。

公开构建版本不预置 TMDB API 凭据，用户需要在应用中自行配置。TMDB 功能的可用性取决于网络环境和 API 服务状态。

## 开发与反馈

PROLOGUE 目前仍在持续开发中，部分设备、影视源或媒体格式可能存在兼容性问题。

如果遇到问题，可以通过 [GitHub Issues](https://github.com/zanekkz/prologue-tv/issues) 反馈。建议提供设备型号、Android 版本、PROLOGUE 版本以及问题复现步骤。

请勿公开包含私人影视源、访问凭据或其他敏感信息的配置。

## 第三方服务与声明

PROLOGUE 是影视客户端及媒体播放器，不托管或分发影视内容。用户应自行确认所使用影视源及内容的合法授权。

影视资料与图片由 The Movie Database（TMDB）提供。

This product uses the TMDB API but is not endorsed or certified by TMDB.

项目使用 AndroidX、Media3、OkHttp 等开源组件，并包含兼容 TVBox 生态的相关代码。

第三方组件的版权、许可证和修改声明详见 [`NOTICE.md`](NOTICE.md) 及 [`docs/third-party.md`](docs/third-party.md)。

## 开源许可

PROLOGUE 基于 GNU Affero General Public License v3.0（AGPL-3.0）开源。

使用、修改及再分发项目代码时，请遵守相应许可证条款。

完整许可内容参阅 [`LICENSE`](LICENSE)。
