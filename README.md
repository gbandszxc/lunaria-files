# Lunaria Files

<p align="center">
  <img src="docs/raw/banner/app_banner.png" width="760" alt="Lunaria Files 电视文件浏览器">
</p>

<p align="center">
  为 Android TV、电视盒子和投影设备设计的遥控器文件浏览器
</p>

Lunaria Files 让你在电视上用同一套操作浏览本机文件和 SMB / NAS 媒体库，无需鼠标，也无需在多个应用之间切换。

![Lunaria Files 文件浏览页](docs/pics/file-browser.png)

## 你可以用它做什么

- **文件浏览**：支持方向键移动焦点、OK 打开和 Back 返回，提供悬浮「回到顶部」入口与翻页快捷键，同时兼容触屏操作。支持列表与网格视图切换。
- **SMB 服务器**：支持访问 SMB 服务器上的内容，可在顶部左上角区域切换本机与网络。
- **常用媒体预览**：查看图片和文本，播放音频与视频。
- **获得更完整的播放体验**：音频支持滚动 / 全屏歌词、播放模式与定时退出。视频支持内封 ASS/SSA 特效与同名外挂字幕，也可通过播放页的「字幕」浏览本机或当前 SMB 来源并选择 ASS、SSA 或 SRT 文件。
- **回到上次浏览位置**：重新打开应用或切换来源后，可恢复最近目录和目录焦点。
- **打开历史**：主页「历史」提供最近 200 条文件打开记录，每页 20 条，可按图片、文本、音频和视频筛选。「设置 → 缓存设置」可手动清空历史。
- **应用更新**：正式版启动时检查一次，也可在「设置 → 关于」手动检查。发现兼容的新版本后，可在应用内下载并交由 Android 系统覆盖安装。

## 使用前准备

- Android TV、电视盒子或投影设备
- Android 6.0（API 23）及以上
- `arm64-v8a`、`armeabi-v7a`、`x86` 或 `x86_64` 设备
- 遥控器或 D-pad
- 如需访问 NAS：准备好 SMB 地址、共享名称和登录信息

## 安装与上手

从 [GitHub Releases](https://github.com/gbandszxc/lunaria-files/releases) 下载 APK。ARM 64 位设备可选 `arm64-v8a`，通用包 `universal` 覆盖所有支持的架构。开发调试可按[构建说明](docs/architecture.md#构建与验证)自行打包。

1. 首次启动时，根据系统提示授予媒体文件访问权限。
2. 使用浏览页顶栏的来源按钮在“本机”和“网络”之间切换。
3. 首次使用网络来源时，打开连接管理并填写 Host、Port、Share、用户名、密码与 Domain。
4. 聚焦文件后按 OK 打开；按 Back 返回上一级或退出预览。
5. 在本机 / 网络根级或文件内容区之外，连续按两次 Back 退出应用。

Android 14 及以上可能要求你选择允许访问的照片和视频范围。应用只能显示系统已授权的内容。

## 支持的预览

| 类型 | 可用功能 |
| --- | --- |
| 图片 | 全屏查看、同目录图片切换、缩略图胶卷、加载失败后重试 |
| 视频 | 本机 / SMB 流式播放，打开后自动播放，支持字幕、倍速、进度与画面模式，默认优先硬解并自动回退 |
| 音频 | 本机 / SMB 流式播放、同目录或内嵌封面、同名 LRC 或内嵌滚动歌词、播放模式、定时退出 |
| 文本 | UTF-8 文本、行号、自动换行和遥控器翻页 |

## 当前限制

- 当前以浏览和预览为主，暂不支持复制、移动或删除文件。
- 本地文件的可见范围受 Android 系统权限限制。
- 视频缩略图依赖设备的系统媒体解析能力，部分格式可能无法生成或加载较慢。
- 同目录的同名外挂字幕支持多段后缀，例如 `a.cht.ass`、`a.zh-Hant.forced.ass` 可匹配 `a.mkv`。播放页「字幕」统一列出可用的内嵌字幕轨和同名外挂候选，可按轨道标题、文件名与语言切换。ASS/SSA 保留脚本配色、定位和动画，字体使用内嵌 MiSans。外挂字幕最大 1 MiB，支持 UTF-8、带 BOM 的 UTF-16，并读取带编码后缀的 Big5 和 GB 系列字幕。Android 11 及以上读取本机共享存储的字幕时，可能需要在字幕选择器中授权访问本机文件。
- 可在「播放设置」切换解码优先级、检测常见编码的系统硬解和软解能力，在视频的「信息」查看实际解码方式。Android 8.0 及以上支持 SMB 视频的 LibVLC 软件回退。

## 参与开发

构建、测试、项目结构、数据流与实现约束统一记录在
[`docs/architecture.md`](docs/architecture.md)。

- [`DESIGN.md`](DESIGN.md)：电视端 UI、焦点与交互规范
- [`PRODUCT.md`](PRODUCT.md)：产品定位与设计原则

欢迎通过 [Issue](https://github.com/gbandszxc/lunaria-files/issues) 反馈问题或建议，也欢迎提交 Pull Request。

## License

MIT License © 2026 Lunaria Files Contributors

应用使用小米 MiSans 字体，适用 [MiSans 字体许可协议](https://hyperos.mi.com/font/download)。字体、图标及主要第三方组件的署名与许可可在「设置 → 第三方致谢」查看。
