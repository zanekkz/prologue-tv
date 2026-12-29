<p align="center"><img src="docs/images/prologue-readme-banner.png" alt="PROLOGUE · 序幕" width="100%"></p>

<p align="center"><strong>为大屏而生，让观影回归电影本身</strong></p>

<p align="center">PROLOGUE 是一款专为 Android TV 设计的免费开源影视客户端，注重电影画面的呈现、自然的遥控器交互与简洁的播放体验。</p>

<p align="center">
  <a href="https://prologue-tv-download.pages.dev/"><strong>官方下载与安装教程</strong></a>
  &nbsp; · &nbsp; <a href="README_EN.md">English</a>
  &nbsp; · &nbsp; <a href="LICENSE"><img alt="AGPL-3.0" src="https://img.shields.io/badge/AGPL--3.0-333942?style=flat-square" align="middle"></a>
</p>

<img src="docs/screenshots/1.0.91/home-wide.jpg" alt="PROLOGUE 首页" width="100%">
<p align="center"><sub>Android TV · v1.0.91 模拟器截图，使用 Blender 开放电影与示例观看记录。</sub></p>


## 产品体验

### 沉浸式内容发现

以电影画面为中心，结合 TMDB 提供的影视资料、高清海报、背景剧照与影片标题 Logo，呈现丰富的影视内容。

<img src="docs/screenshots/1.0.91/library.jpg" alt="影视片库" width="100%">

### 专为遥控器设计

适合大屏的搜索布局、清晰的焦点反馈与自然的界面过渡，让影视浏览和搜索更加流畅。

<p align="center">
  <img src="docs/screenshots/1.0.91/keyboard.jpg" alt="搜索输入" width="49%">
  <img src="docs/screenshots/1.0.91/search.jpg" alt="搜索结果" width="49%">
</p>

### 从发现到观看

查看影片资料与剧情简介，支持自动预览、多线路播放及剧集选择。

<img src="docs/screenshots/1.0.91/archive.jpg" alt="影片简介" width="100%">

### 专注于画面

简洁的播放器界面，支持进度调整、快进与快退、音轨切换及字幕设置。

<img src="docs/screenshots/1.0.91/player.jpg" alt="全屏播放器与进度控制（使用《大雄兔》剧照制作的静音演示片）" width="100%">

### 继续未完的故事

本地保存观看记录，按作品聚合展示，每集独立记录播放进度。

<img src="docs/screenshots/1.0.91/synopsis.jpg" alt="影片详情页的继续播放入口" width="100%">

### 个性化设置

按个人偏好配置首页、影视源及播放体验，支持应用内更新。

<img src="docs/screenshots/1.0.91/settings.jpg" alt="播放与字幕设置" width="100%">


## 下载与安装

**[打开官方下载页](https://prologue-tv-download.pages.dev/)**，可直接下载最新正式版 APK，不需要在代码仓库里查找安装包。

1. 选择电视系统对应的 32 位（`armeabi-v7a`）或 64 位（`arm64-v8a`）安装包。不确定时，可先试 32 位，若提示不兼容再试 64 位。
2. 将 APK 复制到 U 盘并插入电视，在电视的文件管理器中打开安装。也可以使用安卓手机传文件，或通过电视浏览器下载（如设备支持）。
3. 下载页提供详细安装教程及 AI 助手辅助安装说明。

自 1.0.8 起，默认提供 TMDB 影视资料服务，无需自行申请 API Key；仍可在「设置 → 首页与 TMDB」中配置自己的 Key。在「设置 → 影视源」中可管理影视源，请仅使用具有合法授权的内容。

本应用适用于支持 APK 安装的安卓电视及电视盒子，并非手机或电脑客户端。

备用下载：[Gitee 发行版](https://gitee.com/zanekkz/prologue-tv/releases) · [GitHub Releases](https://github.com/zanekkz/prologue-tv/releases/latest)


## 隐私

观看记录保存在本地。应用默认开启基础使用情况与性能统计，用于了解设备兼容性、功能使用情况及应用稳定性。

统计不收集搜索关键词、实际观看内容、观看记录、影视源地址、播放地址或访问凭据。可在「设置 → 关于 PROLOGUE → 隐私」中关闭统计或删除本次安装的统计数据。


## 从源码构建

使用 JDK 17 和 Android SDK 34，参考 `local.properties.example` 配置 SDK 路径后执行：

```sh
bash ./gradlew :app:assembleDebug
```

详见[构建与发布说明](docs/releasing.md)。


## 关于项目

PROLOGUE 是一个关于大屏视觉设计与观影体验的个人开源项目。欢迎通过 [GitHub Issues](https://github.com/zanekkz/prologue-tv/issues) 分享体验、反馈问题或提出建议。


## 致谢与许可

部分影片资料与图片由 [TMDB](https://www.themoviedb.org/) 提供。

This product uses the TMDB API but is not endorsed or certified by TMDB.

开放电影及海报素材 · [Blender Studio](https://studio.blender.org/films/)

- Big Buck Bunny, Sintel, Tears of Steel © Blender Foundation · [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)
- Elephants Dream © Blender Foundation / Netherlands Media Art Institute · [CC BY 2.5](https://creativecommons.org/licenses/by/2.5/)
- Spring, Coffee Run, WING IT!, Sprite Fright © Blender Foundation / Blender Studio · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)

PROLOGUE 不托管或分发影视内容。请使用具有合法授权的影视源与内容。第三方素材版权归各自权利人所有。

[AGPL-3.0](LICENSE) · [NOTICE](NOTICE.md) · [第三方声明](docs/third-party.md)
