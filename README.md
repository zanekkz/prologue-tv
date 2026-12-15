<p align="center"><img src="docs/images/prologue-readme-banner.png" alt="PROLOGUE · 序幕" width="100%"></p>

<p align="center"><strong>为大屏而生，让观影回归电影本身</strong></p>

PROLOGUE 是一款专为 Android TV 打造的免费开源影视客户端，也是我对大屏视觉与遥控器交互的一次个人探索。

<p align="center"><img alt="Android TV" src="https://img.shields.io/badge/Android_TV-5.0%2B-29333d?style=flat-square"> <a href="LICENSE"><img alt="AGPL-3.0" src="https://img.shields.io/badge/license-AGPL--3.0-44474d?style=flat-square"></a></p>

<p align="center"><a href="https://github.com/zanekkz/prologue-tv/releases/latest"><strong>下载公开版</strong></a>　·　<a href="README_EN.md">English</a></p>

<img src="docs/screenshots/1.0.2/home.jpg" alt="首页 · 蜘蛛侠：崭新之日与本周热门" width="100%">

## 打开电视，即是序幕

从一张剧照开始，看看片名、评分和简介。向下按一下遥控器，接着浏览本周热门，或回到上次暂停的故事。

<img src="docs/screenshots/1.0.2/library.jpg" alt="影视 · Blender Studio 动画片库" width="100%">

### 用遥控器找片

输入片名时，键盘旁保留四列海报。将焦点移到结果区，键盘自动收起，六列海报铺满屏幕。

<img src="docs/screenshots/1.0.2/keyboard.jpg" alt="搜索键盘展开 · 四列结果" width="49%"> <img src="docs/screenshots/1.0.2/search.jpg" alt="键盘收起 · 六列结果" width="49%">

### 从简介到播放

想多了解一点，可以展开剧情简介。回到详情页，选择线路和剧集。有可用片源时，还能先看一段预览。

<img src="docs/screenshots/1.0.2/synopsis.jpg" alt="蜘蛛侠：崭新之日 · 剧情简介" width="100%">

### 让画面成为主角

进度、快退和快进集中在画面下方。需要切换音轨或调整字幕时，打开播放设置即可。

<img src="docs/screenshots/1.0.2/player.jpg" alt="Big Buck Bunny · 播放控制栏" width="100%">

### 从故事暂停的地方继续

首页用上次观看的画面和进度条标出播放位置。剧集按作品归在一起，每一集单独保存进度。

<img src="docs/screenshots/1.0.2/resume.jpg" alt="继续观看 · 三部影片的本地进度" width="100%">

## 功能一览

- 沉浸式首页、TMDB 影视资料、海报与影片标题 Logo
- 兼容部分 TVBox 格式影视源，支持搜索、多线路播放与选集
- 自动预览、本地观看记录、音轨与字幕设置、应用内更新

<img src="docs/screenshots/1.0.2/settings.jpg" alt="设置 · 播放与字幕" width="100%">

## 下载与安装

以上截图来自 1.0.2 测试版。1.0.2 尚未发布，以下链接为已公开的 1.0.0 重打包版。

> 最初安装 1.0.0（`dev.prologue.v2`）的用户需手动安装新版，无需先卸载。影视源、设置和观看记录不会自动迁移。重打包版（`dev.prologue`）可在 1.0.2 发布后直接覆盖升级。

| 电视的 Android 系统架构 | APK |
|---|---|
| ARM64 · 64-bit | [arm64-v8a](https://github.com/zanekkz/prologue-tv/releases/download/v1.0.0/prologue-1.0.0-arm64-v8a.apk) |
| ARMv7 · 32-bit | [armeabi-v7a](https://github.com/zanekkz/prologue-tv/releases/download/v1.0.0/prologue-1.0.0-armeabi-v7a.apk) |

按电视实际运行的 Android 系统位数选包。部分 64 位处理器运行的是 32 位系统。 [SHA-256](https://github.com/zanekkz/prologue-tv/releases/download/v1.0.0/SHA256SUMS.txt)

安装后，在「设置 → 影视源」中添加有权使用的兼容影视源。需要海报和影片资料时，在「首页与 TMDB」中配置自己的 API Key。

## 隐私

观看记录保存在本机。1.0.2 默认开启基础使用情况与性能统计，用于了解设备兼容性、功能使用和稳定性。统计不收集搜索关键词、实际观看内容、观看记录、影视源地址、播放地址或访问凭据。可在「设置 → 关于 PROLOGUE → 隐私」中关闭统计或删除本次安装的统计数据。

## 关于这个项目

我希望在沙发上用遥控器找片，也能像翻阅一本电影画册一样自在。欢迎在 [GitHub Issues](https://github.com/zanekkz/prologue-tv/issues) 分享使用体验、问题和建议。

## 从源码构建

使用 JDK 17 和 Android SDK 34，按 `local.properties.example` 配置 SDK 路径后运行

```sh
bash ./gradlew :app:assembleDebug
```

当前公开源码对应首发版，详见[构建与发布说明](docs/releasing.md)。

## 致谢与许可

部分影片资料与图片由 [TMDB](https://www.themoviedb.org/) 提供。 This product uses the TMDB API but is not endorsed or certified by TMDB.

截图中的开放电影与海报来自 [Blender Studio](https://studio.blender.org/films/). [Big Buck Bunny](https://peach.blender.org/about/) © 2008 Blender Foundation · [Sintel](https://durian.blender.org/) © 2010 Blender Foundation · [Tears of Steel](https://mango.blender.org/) © 2012 Blender Foundation · [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)

PROLOGUE 不托管或分发影视内容。请确认所用影视源及内容已获授权。第三方素材版权归各自权利人所有。

[AGPL-3.0](LICENSE) · [NOTICE](NOTICE.md) · [第三方声明](docs/third-party.md)
