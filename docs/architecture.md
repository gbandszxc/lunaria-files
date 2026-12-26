# Lunaria Files 架构与实现

本文档面向希望理解项目实现或参与开发的读者。如果你想快速运行项目，请先看根目录的 [README](../README.md)。

## 目录

- [架构总览](#架构总览)
- [统一持久化](#统一持久化)
- [Android 插件协议 V1](#android-插件协议-v1)
- [统一文件源抽象](#统一文件源抽象)
- [SMB 实现](#smb-实现)
- [缩略图与缓存](#缩略图与缓存)
- [媒体预览](#媒体预览)
- [UI 与导航](#ui-与导航)
- [开发与构建](#开发与构建)
- [已实现功能](#已实现功能)
- [路线图](#路线图)

## 架构总览

Lunaria Files 使用 Jetpack Compose 构建界面，按职责拆分为主进程各页面与独立 `:browser` 浏览进程。文件浏览和媒体预览状态由 `MainViewModel` 集中管理，浏览器核心舞台运行于 `:browser`（`BrowserActivity`），并通过 `LocalHtmlProxyServer`、显式 Intent 与 `BrowserDownloadService` / `WebVideoPlayerActivity` / `WebReaderActivity` 安全衔接主进程能力：

```text
Application (LunariaApplication：:browser 独立 WebView 数据目录后缀 "browser")
├── 主进程
│   ├── MainActivity -> MainViewModel (LocalFileSource / SmbFileSource / Thumbnails / Room)
│   ├── FileOpenHistoryActivity -> FileOpenHistoryRepository
│   ├── ConnectionManagementActivity -> SmbConnectionRepository (Keystore AES-GCM)
│   ├── SettingsActivity -> Display / Playback / Text / Image / Shortcut / Plugin / Cache Repositories
│   ├── WebVideoPlayerActivity -> Media3 ExoPlayer 原生硬解接管网页视频流
│   ├── WebReaderActivity -> ReaderController + TextPreview 双页小说模式净化阅读
│   └── BrowserDownloadService -> LocalFileSource / SmbFileSource 下载与广播同步
└── :browser 独立渲染进程
    └── BrowserActivity -> BrowserTabManager / OpticalCursorController / AdBlockEngine / LanCompanionServer / WebVideoSniffer / WebReadabilityExtractor
```

- **data 层**：文件源抽象、数据模型、本地/SMB 访问实现。
- **domain 层**：文件类型识别、缩略图生成、自定义 Coil Fetcher、格式化工具。
- **ui 层**：Compose 屏幕与组件、主题。
- **viewmodel 层**：UI 状态、导航、资源生命周期管理。

## 统一持久化

所有可恢复的业务状态都由 `data/persistence` 中的 Room 数据库 `lunaria_files.db` 管理。该目录是应用唯一的持久化入口：DAO 只供 Repository 使用，UI 和 ViewModel 只能依赖 Repository。

| 表 | 用途 |
| --- | --- |
| `smb_connections` | SMB 连接配置 |
| `app_preferences` | 应用偏好（字体缩放、播放快退快进步长、视频解码优先级、记忆播放位置开关、截图字幕、格式与保存位置、`text_reading_*` 前缀全局文本阅读设置、`image_preload_count` 图片预加载张数、`shortcut:` 前缀自定义快捷键等） |
| `browser_locations` | 每个本机 / SMB 来源的最近目录与访问时间 |
| `browser_focus_anchors` | 每级目录最后进入的子目录，用于恢复 D-pad 焦点 |
| `image_reading_options` | 以来源与父目录为主键，保存图片单双页、阅读方向、首图独立选项和手动配对起始文件路径 |
| `file_open_history` | 最近打开的 200 个不同文件，包含来源、路径、类别、时间与缩略图缓存所需的文件大小和修改时间 |
| `video_playback_positions` | 本机和 SMB 视频的上次播放位置和可选总时长，以来源与路径标识，读取时核对文件大小和修改时间 |
| `audio_playlists` / `audio_playlist_tracks` | 默认收藏夹与自建歌单，按来源和路径去重，删除歌单级联删除成员 |
| `audio_history` | 最近播放的 1000 首曲目及标签，可按文件名、歌名、歌手和专辑离线检索 |
| `audio_queue` / `audio_resume` | 单一来源的有序播放队列与当前曲目快照，包含播放进度、模式及文件版本 |
| `document_reading` | 单文件阅读位置、手动展示模式、编码与代码语言。以来源和路径为主键，按大小与修改时间校验版本 |
| `recycled_files` | 本机回收站的文件标识、原路径、目录标记和删除时间 |
| `plugins` / `plugin_options` | 插件安装、启停与独立的键值设置。版本 4 → 5 自动建表，首次打开时内置动画弹幕与内置网页浏览器（`builtin.browser`）均默认停用。移除会在同一事务中级联清除设置，重新添加从默认值开始。 |
| `danmaku_github_sessions` | 动画弹幕使用的 GitHub 数字用户 ID、登录名、首次签发的到期时间和经 Android Keystore 加密的 Lunaria 会话令牌。移除插件会级联清除会话。 |
| `web_bookmarks` / `web_history` / `web_site_preferences` | 网页浏览器的书签（URL 主键与排序字段）、最多保留 500 条的网络浏览历史（记录访问时间与累计次数，自动剔除空白主页与 `127.0.0.1`/`localhost` 本地 HTML 代理地址），以及按域名（`host`）保存的独立导航模式、UA、页面缩放与广告拦截覆写设置。 |


- 版本 2 自动迁移至版本 3，新增打开历史表。进入图片、音频、视频预览或成功读取文本时记录一次，预览内切换文件同样记录。设置可清空全部历史，不影响文件或独立保存的续播位置。
- 版本 3 自动迁移至版本 4，新增回收站表。`RecycleBinRepository` 使用 Room 保存回收站开关和保留天数。文件在共享存储内移动到该应用专用的隐藏目录，元数据先入库，随后提交移动，读取时移除缺少文件的记录。还原和永久删除都在成功处理文件后移除记录。Android `JobScheduler` 周期检查过期项，打开回收站和修改天数时也检查。关闭开关后停止接收新文件，原有项目按原保留期到期。
- 版本 6 升级至版本 7 时，Room 移除旧弹弹play 账号表 `danmaku_sessions`，并为 GitHub 设备授权创建独立会话表。`GitHubSessionRepository` 使用专用 Keystore 密钥保护会话，以 GitHub 数字 ID 作为认证附加数据。客户端以服务端为准判断到期。主动退出或收到弹幕接口明确返回的 HTTP 401 时，只清除发起请求的那条会话。网关异常和暂时无法访问 Keystore 时保留本地凭据。
- 版本 7 自动迁移至版本 8，新增视频播放位置表。播放时每 5 秒保存进度，退出、切换视频或进入后台时保存最后位置。播放结束或选择「从头播放」时清除旧位置。
- 版本 8 自动迁移至版本 9，历史表增加可空的文件大小和修改时间，播放位置表增加可空的总时长。迁移按来源和路径合并重复记录，保留最新一条。后续重开时在同一事务内替换原记录并淘汰超过 200 条的最旧项。历史与续播按来源、路径和文件版本关联，旧记录缺少元数据时允许展示上次播放时间，真正打开时仍校验文件版本。关闭记忆播放位置后隐藏续播信息。
- 版本 9 自动迁移至版本 10。迁移时从旧打开记录导入音频文件名和时间，不构造播放位置。音频歌单、历史、队列和续播由 `AudioLibraryRepository` 管理。仅在队列换代时批量替换成员，平时只更新快照。清空打开历史会同时清除音频历史，并保留续播和收藏。后续标签更新不会恢复已清空的记录。
- 首次进入目录使用单页、左起、首图独立。`ImageReadingRepository` 串行处理同一会话里的快速切换与重新打开。删除 SMB 连接的事务同步删除该来源的目录偏好，延迟保存任务在写入前重新校验来源。
- 版本 10 自动迁移至版本 11。通过 `DocumentReadingEntity`、`DocumentReadingDao` 与 `ReadingRepository` 按文件保存小说的单双页与纸色，旧记录默认为双页、豆绿。旧版打开文件便写入整套排版值，迁移只更新完全匹配旧默认的记录，保留自定义排版、编码、展示方式与阅读位置。
- 版本 11 自动迁移至版本 12（`MoveReadingPreferencesToGlobal`），将小说字号/间距/宽度/纸色/双页、代码自动换行和纯文本行号从单文件表 `document_reading` 迁出，`document_reading` 仅保留单文件阅读位置与手动模式/编码/语言。全局文本显示设置改由 `TextSettingsRepository` 复用 `AppPreferenceEntity` 和 `AppPreferenceDao` 按前缀 `text_reading_novel_`、`text_reading_code_`、`text_reading_plain_` 保存（小说默认 `20sp`，代码与纯文本默认独立可调 `17sp`），支持单模式或全部事务重置，并通过 `ReaderController` 在「设置 → 文本设置」与阅读页右上角各模式设置弹窗间实时同步。
- 版本 12 自动迁移至版本 13，新增 `web_bookmarks`、`web_history` 与 `web_site_preferences` 三张浏览器持久化表，并在 `AppDatabaseProvider` 启用 `enableMultiInstanceInvalidation()` 以支持主进程与 `:browser` 进程间的 Room 响应式失效同步；`WebBrowserRepository` 同时管理 `builtin.browser` 的显式入口开关（`show_top_bar_entry`、`show_launcher_icon`）、默认交互/UA/缩放/搜索引擎/广告拦截/视频嗅探偏好与 `download_directory`（本机或已保存 SMB 目录）。删除 SMB 连接的同一数据库事务同步检查并清理 `builtin.browser` 指向该连接的 `download_directory`；`:browser` 进程严格禁止访问 `SmbConnectionRepository` 与 Android Keystore，仅主进程可读取 SMB 凭据。
- 由 `ReadingRepository` 保存文本块或电子书资源标识及块内字符位置，换字号和切模式后重新排版。文件版本改变时从头读取并恢复自动识别。文本块标识还包含恢复该块所需的字节范围、行号与词法状态，重新打开长篇先读取命中块。目录索引与页面内容可随时重建，不写入业务表。
- 删除 SMB 连接时，连接、最近目录、焦点锚点、打开历史、视频播放位置、音频歌单中的关联曲目、音频历史和队列快照、图片目录偏好、文档阅读记录、指向该连接的截图保存位置及网页浏览器下载目录在同一 SQLite 事务中删除或清理。写回文档进度会在同一事务内核对来源，避免已退出的阅读任务恢复已删除连接的状态。
- 首次切换到 SQLite 不迁移旧 DataStore；旧文件保留但不再读取，新数据库使用默认设置和空连接列表。
- 视频解码模式由 `PlaybackSettingsRepository` 读写。缺失或未知值与 `smart` 默认采用智能硬解+，已有 `hardware` 和 `software` 偏好保持不变。启动快照与设置共用解析逻辑，复用 `AppPreferenceEntity` 与 `AppPreferenceDao`，无需迁移。
- 记忆播放位置开关同样由 `PlaybackSettingsRepository` 管理，默认开启。关闭期间从头播放并停止保存进度，重新开启可继续使用关闭之前的记忆位置。
- 音频偏好由 `AudioPreferencesRepository` 复用 `AppPreferenceEntity` 与 `AppPreferenceDao` 保存。面板与全屏歌词各自的字号、行距和播放常亮开关在同一事务写入。睡眠定时单独保存到点动作和上次自定义时长，选择预设时长保留上次自定义值。只保存偏好，不通过这些键恢复未完成的倒计时。
- 视频连播方式由 `PlaybackSettingsRepository` 写入全局偏好 `playback_video_play_mode`，复用 `AppPreferenceEntity` 和 `AppPreferenceDao`，无需迁移。`AppPreferencesSnapshotRepository` 持续向 `MainViewModel` 提供当前模式，缺失或未知值按「不连播」处理。视频结束时先按记忆开关清理进度，列表连播按选集顺序打开下一项，末项停止，单视频循环用当前播放器从头重播。音频模式独立。
- 截图设置复用 `AppPreferenceEntity` 和 `PlaybackSettingsRepository`，默认合成可见外挂字幕，以质量 90 输出 JPG 到下载目录下的 Lunaria Files，也可选择无损 PNG。自选目录按来源标识与相对路径保存，复用 SMB 连接凭据。是否合成可见弹幕由 `PluginRepository` 管理，默认关闭。
- 自定义快捷键由 `ShortcutSettingsRepository` 管理，直接复用 `AppPreferenceEntity` / `AppPreferenceDao`（`shortcut:<storageId>` 键名，十进制 `KeyEvent.KEYCODE_*` 或 `"none"` 表示未绑定，缺省即采用默认按键），无需升级 Room 数据库版本。按键写入、清零、同作用域冲突互换/覆盖与前缀批量重置均在 `database.withTransaction` 内原子提交；`AppPreferencesSnapshotRepository` 在启动快照 `StartupPreferencesSnapshot` 中聚合快捷键映射，并经由 `LocalAppShortcuts` 注入浏览与媒体预览页面即时生效。
- 图片浏览预加载配置由 `ImageSettingsRepository` 管理，直接复用 `AppPreferenceEntity` / `AppPreferenceDao`（`image_preload_count` 键名，范围 `0..20`，默认 `6`，`0` 表示关闭），无需升级 Room 数据库版本。设置变更同步汇聚到 `AppPreferencesSnapshotRepository` 的 `StartupPreferencesSnapshot`，并经由 `MainViewModel` 实时透传给 `ImageViewer`。
- 后续新增持久化需求必须先在此目录扩展 Entity、DAO、Repository、测试和本节文档；不得新增 DataStore、SharedPreferences、临时配置文件或绕过 Repository 的直接 SQLite 调用。
- `smb_connections.password` 保存版本化的 AES-256-GCM 密文信封；密钥由 Android Keystore 按设备生成，随机 IV 与认证标签随密文存储，连接 ID 作为 AAD。
- `smb_connections.share` 允许为空字符串，表示连接未绑定共享目录：浏览来源根目录时改为枚举服务器暴露的磁盘共享，目标共享由路径首段推导，无需额外持久化状态。
- `SmbConnectionRepository` 在保存与读取边界于 `Dispatchers.IO` 完成加解密（默认连接密钥实例延迟单例复用），`SmbConnectionInfo` 和上层调用方式保持不变。密文格式无效、被篡改或无法认证时直接失败，不回退为明文。
- `AppPreferencesSnapshotRepository` 通过 `AppPreferenceDao.observeAll()` 在单次 SQLite 查询中汇聚冷启动字体缩放与播放配置，`MainViewModel` 和 `FileManagement` 将定时清理调度、导航状态读写及本地路径规范化移出主线程同步阻塞路径。
- 数据库版本 1 升级至版本 2 时，在同一迁移事务中加密旧密码；随后执行一次安全删除、WAL checkpoint 和 `VACUUM`，清理数据库文件中的旧值残留。
- 数据库域从 Android 云备份和设备间迁移中排除，避免设备绑定密钥缺失时恢复出无法解密的连接数据。
- 更换应用 ID 后，旧应用与 Lunaria Files 各用独立的 Android 应用沙箱和 Keystore 命名空间。旧数据继续属于旧应用，新应用以空库启动。

## Android 插件协议 V1

第三方扩展作为独立 APK 安装，以导出的 Activity 接入 Android 插件协议 V1。宿主按 Android `ComponentName` 登记插件，用显式 Intent 启动，并按需通过 `PluginFileProvider` 临时授权当前文件。清单声明、各入口的参数和完整示例见[插件开发指南](plugin-development.md)。

### 内置动画弹幕

内置插件通过 HTTPS 向独立弹幕服务请求匹配、剧集搜索和弹幕下载。`app/build.gradle.kts` 将公开服务地址 `https://dandan.gbandszxc.cn/api/lunaria/danmaku` 写入 `BuildConfig.DANMAKU_API_BASE_URL`。服务端源码位于 `web/`，通过环境变量读取项目凭据并签名访问弹弹play。[弹弹play 官方接口定义](https://api.dandanplay.net/swagger/index.html)

用户在设置或播放器中发起 GitHub 设备授权。弹幕服务申请设备码时省略 `scope`，使用 GitHub 默认的公开信息只读范围。电视显示跳转二维码、官方网址和短码。用户在手机或电脑上确认后，后台用 GitHub 访问令牌调用 `GET /user`，从响应中取数字 ID 用于限流、登录名用于显示，再向电视签发有效期 90 天的 Lunaria 会话。GitHub 访问令牌仅在本次身份核验中使用。 [GitHub 设备授权协议](https://docs.github.com/zh/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow) · [OAuth 权限范围](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/scopes-for-oauth-apps)

联网匹配、搜索和下载需要 GitHub 会话。请求中仍有效的会话剩余有效期不超过 89 天时，服务端将其续期至请求后 90 天，兼容数据库中尚未过期的旧会话。打开视频只检查插件状态，缓存命中和本地导入可离线使用。同一 GitHub 数字用户 ID 的各台设备共享额度，默认每分钟 10 次、每 24 小时 100 次。服务达到限额时返回 HTTP 429 和 `Retry-After`。

用户发起匹配后才从当前文件源流式计算前 16 MiB 的 MD5，精确结果直接加载，模糊结果显示番名和集名供选择。在线搜索、候选和弹幕缓存 6 小时，导入副本缓存 7 天。数据在解析成功后写入 `cacheDir/danmaku`，总容量上限 64 MiB。播放页在后台过滤与排轨，Canvas 复用画笔并只绘制当前可见文字。定位、暂停与倍速跟随 Media3 / libmpv 的播放时钟。[弹弹play 的 mpv 插件实现](https://github.com/Kosette/danmaku)

下载中途退出应用留下的临时文件，会在下次写入弹幕缓存时回收。手动清理会立即移除缓存。正在下载的剧集仍可完成本次播放，结果不会重新写回已清空的缓存。

内置预设采用云视听小电视 1.9.0 设置页的本地回退值，不透明度 100%、显示区域 25%、字号倍率 1、速度基准 7。官方 TV 端支持远程覆盖这些值。本应用在 1080p 将普通文字映射到约 44 px，按画面高度缩放，默认 7 秒横跨一屏。[哔哩哔哩官方 TV 客户端](https://app.bilibili.com/)

### 内置网页浏览器（:browser）

内置网页浏览器插件（`builtin.browser`）默认停用；启用后默认收纳于主页「扩展」应用坞（`HomeExtensionDockDialog`）并在打开 `.html / .htm / .xhtml` 文件时按需触发，顶栏「浏览器」独立图标与 TV 桌面 `.LunariaBrowserLauncher` `<activity-alias>` 仍保持默认关闭。用户可在插件设置或「扩展应用」浮层右侧直接切换「固定顶栏 / 已固定」（双向写入 Room `plugin_options.show_top_bar_entry` 实时同步）；当唯一已启用的主页扩展为固定态浏览器且无外部主页插件时，顶栏自动去重隐藏 `[扩展]` 按钮。

- **多进程沙盒与硬件渲染**：`LunariaApplication` 为 `:browser` 进程调用 `WebView.setDataDirectorySuffix("browser")` 隔离 Chromium 存储目录与崩溃面；主进程严禁初始化 WebView。`BrowserTabManager` 根据设备 `memoryClass` 维持 1~2 个活跃 WebView（沿用窗口默认硬件加速 `RenderNode` 合成 `LAYER_TYPE_NONE` 并按前后台同步 `setRendererPriorityPolicy`）的 LRU 池；点击 `target="_blank"` 链接时直接复用 `WebViewTransport` 绑定的单实例晋升为正式标签页，切换未首绘标签时保留旧页面或主页作为 Paint-Holding 过渡垫层直至 `onPageCommitVisible` 才切出，同时以 `PixelCopy` 异步抓取缩略图并将高频进度流与根视图组合隔离。
- **本地/NAS HTML 代理沙盒**：主进程按需启动 `LocalHtmlProxyServer`（绑定 `127.0.0.1` 随机端口与 128-bit 会话令牌，严格校验规范路径防止目录穿越），将单页 HTML 及其同目录/子目录下的相对 CSS、JS、图片与媒体资源以只读 HTTP 回环流暴露给 `:browser` 进程，避免暴露 `SmbFileSource` 与 Keystore 凭据；流打开与完整读取在同一活跃 `Dispatchers.IO` 协程内完成，先预读首块再写 `200` 响应头并按需附带精确 `Content-Length`（`SmbInputStream` 仅在协程被取消时中断）。
- **浏览器身份对齐与防误判净化**：`BrowserUserAgentPolicy` 动态解析设备真实 Chromium 内核版本（并遵循 Chromium UA Reduction 规范），为桌面、移动与大屏电视三种模式生成不含 `; wv`、`Version/4.0` 与 `"Android WebView"` 的标准 Chrome `User-Agent`，同步通过 `WebSettingsCompat.setUserAgentMetadata` 对齐 `Sec-CH-UA*` 与 `navigator.userAgentData` 平台/架构/品牌信号；同时通过 `setRequestedWithHeaderOriginAllowList(emptySet())` 与 `WEBVIEW_MEDIA_INTEGRITY_API_ENABLED_WITHOUT_APP_IDENTITY` 抑制 `X-Requested-With` 及 Media Integrity 宿主包名泄漏，开启 `BACK_FORWARD_CACHE` 与节流/失活 `CookieManager.flush()` 保障验证令牌跨页留存；页面注入脚本不挂载 `window.__lunaria*` 全局属性，广告过滤显式豁免 Cloudflare/reCAPTCHA/hCaptcha/极验等验证宿主，下载服务与遥控点击时序分别补全标准请求头及自然触控按压窗口。
- **WebView 内核诊断与升级**：`WebViewManager` 检查当前系统 WebView 实现包名、Chromium 主版本、设备 ABI、签名 SHA-256 摘要与 `AndroidX WebKit` 特性支持；支持从本机、SMB 共享或手机扫码上传 `.apk / .apks / .apkm / .xapk` 校验 ABI 与签名后调用 `PackageInstaller` 安装或跳转系统切换页，支持跨进程清理缓存与站点数据（保留书签/历史/站点偏好）。
- **大屏交互、拦截与扫码协作**：`OpticalCursorController` + `BrowserKeyRouter` 实现零重组 60fps 光学磁吸光标（三段式平滑变速、嵌套小目标探针、`Back` + 方向键 / `Shift` / `L1`、`R1` 瞬间减速微调及单键红外遥控器长按 `Back` 锁定精细模式）、焦点跳跃与滚屏阅读三态；`AdBlockEngine` 基于 DNS 标签后缀查表静默丢弃常见广告请求并守卫非用户手势弹窗及 `intent://` 等外部协议。`LanCompanionServer` 以纯 JVM `ServerSocket` 提供零外网 HTTP + RFC 6455 WebSocket 协作服务与单文件移动端页（支持推送网址、直输文本、60fps 无线触控板、遥控按键与上传安装包）。
- **跨进程原生能力接管**：`WebVideoSniffer` 与 DOM 探针捕获 HLS/DASH/MP4 视频流后交由主进程 `WebVideoPlayerActivity`（Media3 硬件解码）接管；`WebReadabilityExtractor` 使用 `jsoup` 提取正文并写入 `cacheDir/web-reader` 临时纯文本移交主进程 `WebReaderActivity`（复用双页小说排版与字体设置且不污染历史记录）；下载请求经 `BrowserDownloadConfirmDialog` 后交由主进程 `BrowserDownloadService` 写入本机或 SMB 目录，并在 `MainActivity` 一键定位或安装。

内置视频插件在 `PluginDescriptor.openVideo` 注册工厂。播放器为每个已启用插件和当前文件创建一个 `VideoPluginSession`，从会话取得工具栏按钮、播放叠层和操作弹窗。切换文件或停用插件时释放对应会话。内置插件也可以通过 `settingsContent` 提供设置项，共用插件 Repository 持久化。

## 统一文件源抽象

所有文件操作都通过 `FileSource` 接口统一：

```kotlin
interface FileSource {
    val key: String
    val kind: SourceKind
    val title: String

    suspend fun list(path: String): List<FileItem>
    suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray
    suspend fun openStream(path: String): InputStream
    fun openRandomAccess(path: String, sizeHint: Long? = null): RandomAccessReader
    suspend fun warmUp(path: String = "")
    suspend fun copyTo(path: String, target: File)
}
```

实现：

- `LocalFileSource`：以 Android 主要共享存储为逻辑根目录，使用相对路径和 canonical 边界校验，目录枚举在 API 26+ 使用单次 `BasicFileAttributes` 读取并缓存排序键，随机访问使用持久 `FileChannel` 定位读取（支持范围读取与流式复制）。
- `SmbFileSource`：基于 [SMBJ](https://github.com/hierynomus/smbj)，支持连接复用、持久句柄、重试与流水线读取。

`WritableFileSource` 为本机与 SMB 提供新建目录、排他写入、移动和删除。跨来源粘贴先将内容流式写入目标目录的临时位置，再提交目标。剪切在目标提交后删除原件，同一来源同一卷优先直接移动。命名冲突时自动追加序号。剪切板由 ViewModel 管理浏览会话，成功粘贴的条目即时移除，失败项可以重试。ZIP 压缩经 Java ZIP 流写入，解压用 [Zip4j](https://github.com/srikanth-lingala/zip4j) 和 [7-Zip-JBinding-4Android](https://github.com/omicronapps/7-Zip-JBinding-4Android/tree/Release-16.02-2.03) 读取 ZIP、RAR 和 7z。解压先校验归档路径并在缓存完成解码，再写入当前目录。密码只用于本次解压。

文件模型 `FileItem` 统一了本地与 SMB 的元数据（名称、大小、修改时间、类型），并通过 `cacheKey()` 为缓存提供稳定键值。

当前识别的扩展名：

- 图片：`ImageFormat` 统一 JPEG（含 JFIF）、PNG、APNG、WebP、GIF、BMP、SVG、HEIC / HEIF、AVIF、JPEG XL、TIFF、ICO 的扩展名、文件头识别与 MIME 映射
- 文本包括 TXT、LOG、Markdown、CSV、LRC、SRT、ASS、SSA、VTT、常见源代码与配置文件。电子书包括 EPUB、FB2、HTML / XHTML、MOBI、AZW 和 AZW3。TS 在打开时用 4 KiB 样本区分传输流与 TypeScript，SVG 默认按图片处理。
- 音频：MP3 / FLAC / WAV / M4A / AAC / OGG
- 视频：MP4 / MKV / WebM / AVI / MOV / M4V / TS / RMVB

## SMB 实现

播放时，Media3 视频、libmpv 代理文件描述符、外挂音轨、内封字幕提取和后台音乐共用 `SmbPlaybackRecovery` 的恢复逻辑。文件源快速重试仍失败时，在加载线程从原偏移重读，保留播放缓冲、解码器和暂停意图。每个受阻读取从首次请求起计时，按 1、2、4、8 秒退避，之后每 8 秒重试，180 秒后不再发起下一次尝试。已发出的 SMB 请求仍由其自身超时控制。Wi-Fi 或以太网可用事件可以提前唤醒等待，无需公网验证。切换播放任务或释放播放器会唤醒等待并注销回调。最终读取失败时禁止 Media3 再开一轮重试，代理读取错误主动通知 libmpv 播放器，避免误判为播放结束。目录、缩略图与文件操作不使用播放恢复窗口。

### 连接复用与生命周期

`SmbFileSource` 内部维护一个 `ReusableResource<SmbResources>` 池，每个 SMB 连接持有 client、connection、session：

- **连接复用**：同一个文件源的目录、范围读取、持久随机访问与图片原图流复用 SMB 会话与连接池；切图关闭当前文件句柄并取消其预读，其他读取继续使用已有会话；浏览缩略图与侧车字幕发现使用独立的缩略图会话。
- **传输与加密**：`SmbSocketFactory` 配置 5 秒连接超时、`TCP_NODELAY`、`SO_KEEPALIVE` 与 1 MiB 接收 / 256 KiB 发送缓冲区；`HybridSecurityProvider` 优先走 Android JCE/BoringSSL 硬件加速并回退缓存的 Bouncy Castle 算法实例。
- **树连接复用**：目录操作按来源路径推导目标共享，并在 `SmbResources` 内缓存已打开的 `DiskShare`；发现失效时自愈重连。
- **共享枚举**：连接未绑定共享目录时，来源根目录复用连接池中的 SMB 会话在 IPC$ 上通过 MS-SRVS（smbj-rpc `NetShareEnum`）枚举磁盘共享，并即时关闭 `IPC$` 管道句柄；非磁盘类型不展示。
- **自动重试**：沿异常链识别传输异常、请求超时、会话及句柄失效，淘汰失败的连接代际并快速重试一次。顺序流按块从消费偏移续读，随机读失败后取消未消费的预读，已缓存的块可离线读取。播放重开句柄时核对已知大小与修改时间，防止串接不同版本。取消、中断、权限、认证和路径错误直接返回，写入、移动和删除不自动重放。SMB 连接超时 5 秒、请求超时 8 秒、套接字读取超时 60 秒。

### 读取优化

- **范围读取与持久句柄**：`SmbRandomAccessReader` 在预览、抽帧和探测时复用已打开的 SMB 句柄。已知文件大小时，按实际剩余长度分配缓冲并限制随机读、流水线预读和图片流的末次请求，避免触发文件尾外的读取。当预读块大于服务端协商 `maxReadSize` 时在预读发起阶段即并发切片；`readRange` 按协商的 `maxReadSize` 分块读取并支持协程取消。
- **流水线与分块预读**：`BufferedRandomAccessReader` 为流式播放提供 `512 KiB × 16` 块（`8 MiB`）LRU 缓存、最多 `6` 块自适应慢启动异步预读（冷启动与跳转 0 投机预读，顺序消费后逐级爬坡至满窗口，同时固定缓存文件头/尾索引块防止被淘汰），并在 seek 时取消过期预读；为元数据/封面探测提供 `64 KiB × 12` 块与 `1` 块预读；顺序流在文件大于等于 `256 KiB` 时并发发起最多 `6` 个 `512 KiB` SMBJ 预读请求并处理服务端短读缺口。

### 身份验证

SMB 连接信息由 `SmbConnectionRepository` 保存到统一 Room 数据库。密码仅以 Android Keystore 保护的密文落库；建立 SMB 会话时，Repository 返回的模型在应用进程内持有临时明文，并由 `AuthenticationContext` 转换为字符数组完成认证。日志、错误消息和性能事件均不得包含密码。

## 缩略图与缓存

缩略图缓存统一放在 `context.cacheDir` 下：

| 目录 | 用途 |
|------|------|
| `image-thumbs/` | 图片缩略图（`.thumb` 按内容识别为 JPEG 或透明 PNG，降采样目标边长 640px） |
| `covers/` | 音频封面（同目录封面或内嵌封面） |
| `video-frames/` | 视频关键帧缩略图 |

### 缩略图生成策略

1. **快速信号量与本地直通**：视图切换后优先批量查找已有磁盘缓存填充 UI；图片与音频缩略图使用 6 并发信号量，视频关键帧使用独立 2 并发信号量，避免视频抽帧阻塞图库加载。`LocalFileSource` 直接调用本地文件路径解码及抽帧，不经过 SMB 缓冲适配层。
2. **EXIF 缩略图优先与单句柄续读**：在单个 `RandomAccessReader` 上先读 64 KiB 文件头，仅当头部元数据未读完时扩大到 256 KiB；命中可直接复用或需降采样的内置缩略图按需校验并缓存，回退完整解码时通过 `SequenceInputStream` 复用已读字节避免重连读文件头。
3. **音频封面与确认无封面负缓存**：按 ID3v2（`APIC`/`PIC`）、FLAC `PICTURE`、MP4/M4A `ilst/covr`、Ogg Vorbis/Opus `METADATA_BLOCK_PICTURE` 解析结果区分 `Found` / `Absent` / `Failed` / `Unsupported`，仅在结构未覆盖时回退系统提取器，对已确认无封面的容器建立负缓存并跳过重复探测；同目录共享封面直接指向 `covers/dir-<hash>.jpg` 并记忆目录文件列表减少重复列目录请求。
4. **视频抽帧与并发控制**：视频在 API 27+ 优先通过 `getScaledFrameAtTime`（先首微秒/关键帧策略再回退 `0L`）直接按目标边长解码，借助 `BufferedRandomAccessReader.forMetadata` 缓存索引读取并及时释放 Bitmap；同一缓存目录由 `CacheRepository.currentGeneration()` 同步感知手动清理失效，并按文件 key 加 `Mutex` 锁去重。

### 图片加载

普通单页保持浏览顺序。漫画模式在名称排序下用 `ComicNameOrder` 按数字段自然排序，保留升降序，时间和大小排序保持不变。`ImageSpreads` 只确认用户实际看到的组合。首次从中间进入按最近的配对分界推算单双页，最多探测指定页和相邻两页。横图、方图、未知尺寸、独立封面和手动起始页切断前一组。已确认组合在本次会话内复用，预热结果不移动当前页。切换阅读方向只改变屏幕位置、手势和默认翻页键。`ImageSpreads` 同时提供纯同步无 IO 的 `peekIfReady` 与不锁定已确认集合的 `predictForward` / `predictBackward`，使已预热的组合在切页首帧直接按双页布局渲染而不触发单双页跳变。

`ImageHeaders` 以文件版本键共享最多 512 项方向校正后的尺寸，使用 64 KiB 前缀，必要时扩到 256 KiB。`ImageStage` 按可见区域共同分配采样像素预算，低内存电视串行处理原图。首次打开和普通翻页直接请求原图。SMB 翻页间隔不足 180 ms 时先检查会话缓存，已命中页直接渲染，未命中页先显示已有缩略图，连续 65 ms 没有后续翻页再取原图。配对尺寸探测超过 180 ms 时先展示选中的单页。胶卷、文件信息、插件、打开历史及回到目录的焦点都以实际选中的单张图片为准，同屏伙伴独立解码且不写历史，相邻组优先预热缩略图与尺寸并在当前页加载完成后进入原图预加载。

自定义 Coil3 Fetcher `FileSourceImageFetcher` 直接通过 `FileSource.openStream()` 为图片提供 `ImageSource`；Coil 磁盘缓存已禁用，SMB 原图不会写入 App cache。全屏查看器的原图请求继续禁用 Coil 全局内存缓存与硬件位图，改由 `ImagePreloader` / `ImagePreloadCache` 在图片浏览会话内独立缓存当前页及前后相邻原图（默认 6 张，可在「设置 → 图片设置」调整 `0–20`），按翻页方向（主方向约 2/3、反方向约 1/3，边界余量自动溢出）与双页组合优先级交错解码。前台未命中时立即抢占取消无关后台任务，翻到进行中的后台任务时直接复用其请求不重复解码，切页保留仍在新窗口内的缓存和进行中任务。缓存非可见部分受设备内存自适应字节上限控制并响应 `ComponentCallbacks2.onTrimMemory` / `onLowMemory` 与 `OutOfMemoryError` 自动清理降级；非共享动图在离屏时从缓存移除，离开图片浏览界面立即关闭会话并清空全部预加载缓存与任务。

普通图片直接读流，缩略图沿用内嵌 EXIF 优先策略并校正旋转与镜像。GIF 与 Android 9 起的动态 WebP 交给 Coil 动图扩展。APNG 和旧版动态 WebP 由 APNG4Android 处理。先从文件头读取动画画布尺寸，按堆上限估计帧缓冲预算。画布超过预算（最高 800 万像素）或文件超出动画输入上限（最高 16 MiB）时，直接从流中采样静帧。静态 SVG 先限制文档结构，禁止脚本、外链和 DTD，再由 Coil SVG 渲染。

`ExtendedImageDecoder` 在应用堆上限不超过 192 MiB 的设备只允许一个容器解码请求，其余最多两个。需要完整输入的格式限制为堆上限的五分之一，另设 SVG 4 MiB、APNG / 旧版动态 WebP / ICO 16 MiB、其他容器 64 MiB 上限。

`PhotoDecoder` 负责 HEIC、AVIF、JPEG XL、TIFF 的原图和缩略图。HEIF 容器先查 `ftyp` 主品牌与兼容品牌，再用 ImageKodec 识别显示方向、位深和透明通道。双页配对使用方向校正后的宽高。800 万像素以上及无法预估尺寸的照片串行解码，取消请求后丢弃尚未交给界面的位图。

- Android 9 及以上的普通小图、高位深和带 ICC 配置的照片优先尝试系统 `ImageDecoder`。含镜像变换、8 位透明图片和需要缩小的普通大图优先使用应用内解码器。系统返回的尺寸与容器裁剪、方向校正后的显示区域不一致时，停止系统解码，避免用补边尺寸覆盖双页配对缓存。解码失败时再试另一条路径。
- AVIF 使用 AOMedia 的 libavif，大图按可用核心数分配至多四个线程。根据裁剪后的尺寸预采样，补齐旋转和镜像。有余量时以 Lanczos3 处理非整数倍率的最后一次缩小，透明图按预乘像素覆盖面积缩小。临时位图不超过 16 MiB，超出时直接按显示尺寸解码。
- HEIC 在四个 ABI 均可用 libheif 和 libde265 解码。独立网格按块读取，普通手机网格最多同时处理三块。常见全范围 8 位 YCbCr 4:2:0 单帧照片按行转色，其他位深、矩阵或透明图交给 libheif 转换。HEIC 与 JPEG XL 共用按像素覆盖面积缩小的行缓冲，对半透明像素先做预乘。
- JPEG XL 由 libjxl 解码首帧。多线程回调可能乱序交付片段，每行收齐后写入目标位图并释放累加缓冲。原生解码器检查源图尺寸，当前软件路径最高 6400 万像素，另受堆预算约束。libjxl 按同时存活的分配量限额，无损流额外考虑预留的 32 位颜色与透明通道。预留地址空间与实际驻留内存分开统计。
- HEIC / AVIF 解码失败后，在像素预算内尝试 ImageKodec 的 Kotlin 实现，TIFF 首图也使用此实现。解码串行，按目标大小缩放、校正方向、转换为 sRGB，并在分块解码时检查取消。ICO 从大到小尝试内嵌 PNG 及未压缩 DIB。

## 媒体预览

| 类型 | 实现方式 |
|------|----------|
| 图片 | Coil3 加载 `ImageModel`，加载期间显示当前照片的共享缩略图。最终失败时提供遥控器可操作的重试按钮 |
| 视频 | Media3 ExoPlayer 与 libmpv 共用沉浸控制层，支持智能硬解+、内嵌与外挂音轨及字幕、ASS/SSA 特效、倍速、seek 与六种画面模式。缩略图由 `MediaMetadataRetriever` 通过 `FileSourceMediaDataSource` 范围读取取帧 |
| 音频 | `MusicPlaybackService` 管理单一 Media3 会话。支持后台播放、全屏封面与歌词、收藏歌单、音频历史、四种播放模式、续播与睡眠定时 |
| 文本 | `ReaderController` 管理预览会话，`ReaderDocument` 统一按块、章节和插图读取，Compose 复用测量结果逐页绘制 |

### 文档阅读

- `TextDocument` 在 `RandomAccessReader` 上按 64 KiB 分段，短读时继续补足。按 BOM、UTF-16 字节分布、严格 UTF-8 和 GB18030 判断编码，允许预览并手动覆盖。解码器把未完成的字符和跨块 CRLF 留给下一次读取。首屏就绪后才在后台生成卷章与稀疏行索引，最多保留最近三个解码块，离开预览即取消。自动小说模式要求编号递进与有效正文间隔，索引过程保留用户当前展示方式。
- `ReaderPagination` 把正文切成有界测量片段，保留源行号、跨片段词法状态和原始字符位置。`ReaderMeasurer` 按实际行高、段距与章首分页，最多缓存三个测量片段。小说在非章末的分片边界均衡末段行数。`ReaderPageCanvas` 复用同一份测量结果绘制，缩进和标题样式不改原文偏移。超长代码行保留原文和行号，仅降级高亮。
- `TextPreview` 三种模式共用全屏正文与覆盖式工具栏。`ReaderPager` 仅在小说横屏可用宽度足够时组合相邻两页，以左页的资源和字符偏移记录进度。跨章时通过 `ReaderController.peek` 在现有会话的互斥锁下预读一节，右页展示不移动阅读位置。上翻依次寻找前两页的实际起点，排版改变时按原文位置重排。章节与分片一起切换，工具栏焦点独立于文档位置。
- 小说目录索引完成后，`NovelPageIndex` 在后台沿正文阅读顺序逐节分页，使用独立的 `ReaderMeasurer` 和与正文相同的页界规则。每次读取一节后即释放文件锁，扫描不改变预读、目录或阅读位置。会话内只记录各分片的起始页码和总页数，底栏按最后可见页计算百分比。纸张尺寸、字号、行段距等变化会取消旧任务并重新计算。
- `BookArchive` 根据 ZIP 尾记录定位中央目录，EPUB 读取 OPF、spine 和 EPUB 3 导航或 EPUB 2 NCX，缺目录按阅读顺序生成。封面请求可跳过章节和目录，插图按页读取。ZIP 路径、数量、解压大小和 CRC 均需验证，目录最多 30,000 项、8 MiB，单章 4 MiB、图片 12 MiB。固定版式、加密正文以及 ZIP64 给出明确提示。
- `MarkupDocument` 用 jsoup 在内存解析 FB2 和 HTML / XHTML。解析器忽略脚本和外部资源，拒绝自定义实体。`PalmBook` 读取无加密 Palm 记录并处理未压缩和 PalmDOC 正文，KF8 通过 FDST、SKEL 与 FRAG 重组 XHTML。FB2 上限为 12 MiB，HTML 和解压后 Kindle 正文各为 6 MiB。jsoup 的 MIT 许可证随包保留在 `META-INF/jsoup/LICENSE`。
- 电子书的纯文本模式读取已提取正文，代码模式展示当前资源的标记源码。浏览页调用 `PreviewMetadataRepository` 获取书名、作者和章节数，`ThumbnailRepository` 将书籍封面与历史页共享。常规文本不会触发封面探测。

### 视频读取与播放

`SharedMediaReader` 为 Media3、跨解码器回退、Matroska 字幕提取器与 libmpv 代理文件描述符统一复用单个持久 `RandomAccessReader` 和 `BufferedRandomAccessReader.forStreaming`（支持后台异步关闭，空闲 3 秒后延迟关闭），`FileSourceDataSource` 将 ExoPlayer 探测与跳转请求映射到该流式预读窗口，SMB 播放与进度跳转不完整缓存媒体文件；本机视频及外挂音轨直通 Media3 `FileDataSource`，`LocalRandomAccessReader` 热路径无锁读取。Media3 播放器按设备 `memoryClass` 自适应调整缓冲上限（本机 24–32 MiB 5s/15s/100ms/250ms；SMB 32–64 MiB 15s/30s/250ms/500ms），启用 15 秒回退缓存、动态调度、仅解码标记与 0.5 秒向前关键帧容差；同源切换复用 `ExoPlayer` 与 `PlayerView` 实例，并通过事件驱动状态、绘制期 lambda 进度条与合并防抖/Scrubbing Mode 消除常规播放期间的 Compose 周期性重组。`MainActivity` 在冷启动后台预热常用音视频编解码器信息，进入视频时取消后台缩略图与元数据竞争并复用内存位置缓存实现零阻塞切入；后台异步发现并加载外挂字幕与音轨。`AssSubtitles` 懒初始化原生 `libass`，仅在 MKV/WebM 或 ASS/SSA 字幕场景预热内嵌 MiSans 字体；`createVideoSubtitleReader` 限定 4 MiB 轻量缓冲并共享 `SharedMediaReader`。字幕选择器沿用当前 `FileSource` 浏览目录，手动与自动加载共用 1 MiB 的外挂字幕限制，优先读取 UTF-8 和带 BOM 的 UTF-16，并在声明 Big5/GB 编码时支持对应旧编码。自动匹配复用同目录列表与多段后缀优先级规则，仅读取首条可用候选字幕；Android 11 及以上可从字幕选择器打开本机共享存储授权设置。

- 默认「智能硬解+」在一次 Media3 准备中按设备能力选轨，优先硬件，初始化失败时继续尝试可用解码器。超出系统能力的片源交给 libmpv；硬解运行出错先尝试系统软解，已经使用系统软解时直接转 libmpv。手动「优先硬解」「优先软解」保留原有视频顺序。`.rmvb` / `.rm` 仍优先 libmpv。文件与 SMB 读取错误不触发 Media3 解码轮换。
- Media3 播放到片尾后，重播、循环或连播下一集时复用播放器并重新准备解码器，避免部分设备在已结束的解码器上跳回开头时停在最后一帧。播放途中的跳转和断线续读保留现有缓冲。
- 按故障原因选择下一条路径。容器无法识别时跳过同引擎重试。平台音频渲染失败且 FFmpeg 支持该格式时可优先用 FFmpeg 重试一次。所有内嵌音轨均不支持，或 FFmpeg 已收到足量数据却持续没有输出时尝试 libmpv。无音轨视频正常播放。切换沿用进度、播放状态、倍速，显式选择的内嵌音轨跨引擎时按源音轨序号匹配。
- libmpv 的 Android ImageReader 在首帧取图报错或 3 秒内重复报错时切回软件解码，避免已解码却没有画面。仅在当前播放实例内生效。
- 同进程暂存最多 32 个已验证能显示首帧的封装或视频能力回退结果，按来源、文件路径、大小和修改时间等匹配。仅随回退结果保留片源 MIME、尺寸和色彩信息，直接重播时无需为显示规格额外读取 SMB 文件头。外部音轨与网络波动不参与，回退失败时清除。运行时信息来自 Media3 解码器初始化、AudioTrack 输出配置与 mpv 的 `hwdec-current`。Debug 的 `VideoPlayback` 日志记录各次准备到首帧耗时、解码器、回退原因和 Media3 丢帧事件，不记录媒体路径或凭据。
- libmpv 通过 `SurfaceView` + `vo=gpu`（OpenGL ES，`hdr-compute-peak=no`、`tone-mapping=bt.2390`）输出。智能模式因封装或音频换引擎时，先绑定有效 Surface 再启用 `hwdec=mediacodec`，允许 mpv 自动软解回退。已知 HDR、10 位及以上、杜比视界和视频解码失败走软件路径；位深未知时仅允许 H.264、MPEG-2、MPEG-4、VP8 尝试硬解，确认 8 位时还可尝试 HEVC、VP9、AV1。不启用帧回拷。输入使用本机只读文件描述符或复用 `SharedMediaReader` 的 SMB 代理文件描述符；高频时间属性直接无消息更新，首次字体解压与原生销毁在后台线程池执行，拖拽快进使用关键帧快速定位。
- libmpv 1.1.0（`dev.jdtech.mpv:libmpv:1.1.0`，`minSdk = 26`）随 APK 打包，因内含 GPL-3.0 FFmpeg 原生组件，成品 APK 适用 GPL-3.0-or-later，授权文本位于 `assets/licenses/libmpv-gpl-3.0.txt`；7-Zip 适用的 LGPL 2.1 原文位于 `assets/licenses/lgpl-2.1.txt`。源码与构建来源参见 [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android/tree/v1.1.0)。
- Matroska 解复用保留 ASS/SSA 轨的样式和时间戳，并交给 libass 生成独立字幕层。通过 Media3 的轨道选择接口切换内封字幕，菜单与同名外挂共用。视频回退到 libmpv 时，独立读取器提供 Matroska 字幕轨并跟随视频时钟。外挂 ASS/SSA 直接交给同一渲染层。样式字体与行内 `\fn` 统一为 APK 内嵌 MiSans，保留各样式的 `Fontsize`、行内 `\fs`、缩放和动画，渲染分辨率上限为 1080p。读取器没有可用轨道时回退到 libmpv 原生字幕轨，MiSans 就绪后禁用附件字体，只覆盖 ASS 样式的 `FontName`。渲染器来源为 [libass-android 0.5.1](https://github.com/peerless2012/libass-android/tree/v0.5.1)，原生依赖及授权见 `assets/licenses/ass-third-party.txt`。
- 音轨复用字幕选择器和同名匹配规则。内嵌音轨直接通过当前引擎切换。选择外挂音轨时，Media3 合并独立音频源并选择其中的音轨，libmpv 通过 `audio-add` 挂载流式文件描述符音频并在引擎内同步。切换外挂音轨时沿用播放位置、播放状态和字幕选择。挂载失败时回退到可用音轨。
- 视频播放的 Media3 音频渲染器优先使用平台支持的输出（包括直通），其次使用 [Jellyfin 打包的 FFmpeg 音频扩展](https://github.com/jellyfin/jellyfin-androidx-media/tree/v1.9.0%2B1)（`org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1`，GPL 3.0）。只注册 `FfmpegAudioRenderer`，共用同一个 AudioSink 和播放时钟，不注册实验性视频渲染器。扩展的 `libffmpegJNI.so` 与 libmpv 自带的 FFmpeg 分开，升级时核对 Media3 版本和四种 ABI。
- 编码支持弹窗查询与 Media3 播放器相同的系统解码器列表，分别回显硬解、软解的设备报告。
- 本机和 SMB 共用 Media3 的 SurfaceView 输出。保留系统支持的 4K、HDR 与杜比视界路径，兼容层选择交给 Media3。每个播放器独立记录创建成功的 MediaCodec，依据解码器 MIME 区分杜比视界与兼容层。片源规格取自视频轨，单视频轨在引擎回退时保留容器信息。解码信号来自 Media3 帧回调中的输出格式或 libmpv 的视频属性，位深本身不能证明 HDR，解码信号也不能证明电视最终点亮 HDR。
- Media3 原生音频输出提供器继续负责格式协商、直通和设备变化。播放器以弱引用关联 AudioTrack 和对应配置，按实际路由、编码及卸载标志展示音频输出。libmpv 只显示已报告的音频格式。仅在信息面板打开时每秒从播放视图所在 Display 和 AudioManager 读取显示模式与 HDMI 设备能力。Android 14 起使用当前模式的 HDR 类型，旧系统读取显示器整体能力。接收端公布的编码独立展示，不用于推断实际路由或强制开启直通。
- 视频截图复制视频渲染表面并异步合成选中外挂字幕与插件图层，并行生成小窗预览与文件编码落盘（同源 SMB 目录直接复用活跃连接）。Android 10 及以上的默认位置通过 MediaStore 发布对应 MIME 类型，自选本机或 SMB 目录复用文件来源的临时文件与重命名写入。

### 音频播放

- **播放器归属**　`MusicPlaybackService` 在首次选曲时创建 `AudioPlaybackController` 及 Media3 会话。单个 ExoPlayer 负责音频焦点、耳机拔出暂停、网络唤醒和原有缓冲与定码率跳转。服务独立持有文件源，切换浏览目录不影响播放。连接被删除或修改时关闭对应播放器和 SMB 读取器。
- **队列与模式**　同一队列只包含一个文件源，按目录、歌单或历史的顺序构造。UI 通过私有绑定 `MusicConnection` 控制，系统通知和媒体键通过 `QueuePlayer` 转发到同一套前后曲操作。`AudioQueueOrder` 区分自然结束和手动切歌。单曲循环可手动跳出，列表循环可双向绕回，列表非循环播到末尾停止。随机播放由队列 ID 派生固定的排列，在同一队列内可回退，恢复有效快照时沿用相同顺序，选曲列表仍显示原始顺序。
- **歌词**　`AudioLyricsRepository` 先按文件大小读取同目录同名 `.lrc`（最多 1 MiB），没有时间戳时以可滚动的行展示。外部歌词不可用或只有元数据时，在单次 `RandomAccessReader` 上先读 16 KiB 文件头判断容器并按标签声明长度定向补读解析内嵌歌词（ID3v2.3/2.4 `USLT`、FLAC Vorbis `LYRICS` / `UNSYNCEDLYRICS`），解析顺序为 UTF-8 BOM、UTF-16 BOM、严格 UTF-8、GB18030，含时间标签的文本支持 `[offset:±毫秒]`。
- **封面**：`ThumbnailRepository` 优先共享浏览阶段已落盘的音频/同目录共享封面缓存，未命中时再在缩略图会话并行拉取同目录封面（按目录共享 `covers/dir-<hash>.jpg`）或按 ID3v2 / FLAC / MP4 / Ogg 容器精准提取内嵌封面并降采样至最长边 1280px；切曲先通过 `peekCachedFile` 即时显示已有缓存并取消过期请求。
- **会话状态**　每次切歌、暂停、跳转、标签或模式变化时更新 Room 快照，播放中每五秒保存进度。`MusicConnection` 在每次绑定时观察是否正在预览视频。进入视频会暂停音乐、取消音乐定时并释放音乐媒体会话，防止系统播放键或切歌键在视频期间唤醒音乐。退出视频重新接入同一播放器和队列，用户主动续播。冷启动恢复时重新校验来源、路径和版本。
- **定时**　暂停期间继续按系统单调时钟倒计时，到期停止并释放会话。倒计时不会跨进程恢复。只有用户主动选择退出并息屏时才申请系统设备管理员的锁屏权限。未授权或设备不支持时仍可停止并退出。

## UI 与导航

- **导航模型**：`Screen` 密封类表示 Network / Browser / ImageViewer / TextPreview / AudioPreview / VideoPreview。
- **返回处理**：`BackHandler` 统一拦截返回键，根据当前屏幕执行返回上级目录或退出预览。
- **焦点系统**：列表/网格项使用 `focusable()` + `onFocusChanged` + 自定义 `FocusSurface`，适配电视 D-pad；聚焦时高亮边框与背景变色。
- **浏览模式与元信息探测**：列表与网格可切换；仅列表模式右侧预览面板及文件详情弹窗主动探测元信息，`MainViewModel` 维护 256 条 LRU 元信息缓存并对 SMB 缓存未命中施加 120ms 防抖。`PreviewMetadataRepository` 对非 MP4/M4V/MOV 视频跳过网络读取，MP4 若头部 `moov` 已含时长则跳过文件尾探测，图片先探测 64 KiB 文件头按需扩至 256 KiB；列表项预先缓存背景渐变、格式图标集、文件大小单位与 `ThreadLocal<DateFormat>` 降低滚动分配开销。
- **搜索与排序**：使用 `Semaphore(6)` 并发遍历子目录树搜索文件名；按名称、大小或修改时间升序 / 降序排列，目录始终优先。
- **路径跳转**：工具栏可直接编辑当前路径并跳转，路径仍经过文件源边界校验。
- **显示设置**：支持全局字体缩放，通过 `CompositionLocalProvider(LocalDensity)` 注入。
- **浏览恢复**：最近目录与目录焦点锚点持久化到 SQLite；切换来源或重启后可恢复上次目录和默认焦点。
- **图片胶卷懒加载**：LazyRow 从网格和列表共用的缓存加载可见项。切图时保留仍可见项的请求，仅在选中的照片移出可视范围时滚动胶卷；切图期间预热前后相邻图片缩略图并在大图加载期间独立保留当前照片的缩略图请求。

## 开发与构建

### 环境要求

- Windows PowerShell
- JDK 17
- Android SDK API 37
- Android NDK 28.2.13676358 和 CMake 3.22.1
- Android Studio，或项目内置的 Gradle Wrapper

在项目根目录创建已被 Git 忽略的 `local.properties`：

```properties
sdk.dir=C\:\\path\\to\\Android\\Sdk
java.home=C\:\\path\\to\\jdk-17
```

发布构建还需在 `key.properties` 中提供签名配置。不得提交本机路径、密码或签名文件。

### 构建与验证

构建会从[小米官方下载](https://hyperos.mi.com/font/download)获取 MiSans，并校验 4.009 版 Regular、Semibold 和 Bold 的 SHA-256。可用 `-PmiSansDirectory=C:/path/to/MiSans` 指向已解压且含 `otf/` 的同版字体目录。字体随 APK 内嵌，构建生成的字体资源位于 `app/build/`。

首次配置原生图片解码器时，CMake 从 GitHub 下载固定版本的源码。版本、提交号和 SHA-256 在 [ImageSources.cmake](../app/src/main/cpp/ImageSources.cmake) 中。所有 ABI 共用 `app/.cxx/images-*` 下已校验的源码。重新配置同一版本可直接使用缓存。libavif 的 Android 库由 Gradle 从 Maven Central 获取。

[CMakeLists.txt](../app/src/main/cpp/CMakeLists.txt) 将 libjxl、libheif、libde265 和 JNI 接口链接为 `liblunaria_image.so`。重建或替换这些库时，可将其中的源码目录改为相应本地源码目录，再运行 `.\dev.ps1 build debug`。原生依赖版本、源码链接和许可文本见[图片组件致谢](../app/src/main/assets/licenses/image-decoders.txt)和 [GPL 3.0 全文](../app/src/main/assets/licenses/libmpv-gpl-3.0.txt)。

```powershell
# Debug APK
.\dev.ps1 build debug

# JVM 单元测试
.\dev.ps1 test

# 已连接设备上的 instrumentation 测试（覆盖安装并保留应用数据）
.\dev.ps1 test-inst -Serial emulator-5554

# 仅运行指定测试类或方法
.\dev.ps1 test-inst -Serial emulator-5554 -Class "com.github.gbandszxc.lunariafiles.SettingsActivityTest"

# Android Lint
.\gradlew.bat :app:lintDebug

# 在已连接的模拟器或设备上覆盖安装并启动 Debug 版本
.\dev.ps1 devices
.\dev.ps1 start -Serial emulator-5554
```

设备命令需要将 Android SDK 的 `platform-tools` 加入 `PATH`。仅连接一台设备时，`start` 和 `test-inst` 可省略 `-Serial`。运行 `.\dev.ps1 -h` 查看日志等命令及选项。

Release 使用 `com.github.gbandszxc.lunariafiles` application ID，Debug 使用 `com.github.gbandszxc.lunariafiles.debug`，可与 Release 同时安装。Debug APK 位于 `app/build/outputs/apk/debug/`。
`test-inst` 使用 `adb install -r` 覆盖安装 Debug 应用和测试 APK，执行 `am instrument -w` 并检查测试结果，结束后重新启动应用。全程保留 Room 数据与 Keystore 密钥。

Release 默认启用 R8 代码压缩、混淆和资源压缩，生成 `arm64-v8a` APK 和通用 APK。通用 APK 包含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`，Debug 为这四种 ABI 分别生成 APK，同时生成通用包。

```powershell
.\dev.ps1 build release
.\gradlew.bat :app:bundleRelease
```

运行 `.\dev.ps1 build -h` 查看打包子命令及选项。本地构建默认使用 `gradle.properties` 中的 `appVersionName` 和 `appVersionCode`，也可以通过脚本选项临时覆盖。

```powershell
.\dev.ps1 build release -VersionName 0.1.2 -VersionCode 1002
```

发布后应保存 `app/build/outputs/mapping/release/mapping.txt`，用于还原线上崩溃堆栈。

### GitHub Actions 发布

在 `main` 分支上通过 Actions → Release → Run workflow 手动触发 `.github/workflows/release.yml`。

- `version` 和 `release_body` 均可留空。省略 `version` 时，如果项目版本高于最新 `x.y.z` 标签，就发布该项目版本。否则将最新标签的补丁号加一。
- CI 在打包前将版本名和 versionCode 写入 `gradle.properties`。确认两个 APK 产物齐全后，CI 原子推送版本提交和指向该提交的新 tag，再上传 Release 附件。`main` 在构建期间有新提交时，推送会失败，可基于最新的 `main` 重试。
- 以解析出的版本号作为 APK 版本名、Git tag 与 Release 标题。Release 上传 `lunaria-files-release-<版本号>-arm64-v8a.apk` 和 `lunaria-files-release-<版本号>-universal.apk` 两个签名附件。
- versionCode 按 `（主 × 1000000 + 次 × 1000 + 修订）× 1000 + 构建号` 计算，构建号取 `run_number` 低三位。
- 用已存在的 tag 显式重跑时，CI 从该 tag 构建并覆盖两个同名附件。新流程创建的 tag 会保留初次发布的 versionCode。若首次上传失败，可显式指定这个版本重试。填写 `release_body` 会更新发版说明，留空则沿用已有说明。
- 签名信息通过仓库 secrets 注入（`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`），不得提交密钥文件与口令。

正式版在主页启动时读取 GitHub Releases 网页，设置中的「检查更新」可手动触发同一流程。检查按数字比较版本，优先选择当前 ABI 对应的附件，通用 APK 作为兼容包。经用户确认后才下载到应用私有缓存。响应提供文件大小时按已接收字节数显示百分比。下载完成后校验包名和版本，再通过 FileProvider 将 APK 交给 Android 安装器进行签名验证与覆盖安装。

### 项目结构

```text
app/src/main/java/com/github/gbandszxc/lunariafiles/
├── data/            文件源、SMB 实现与数据模型
│   └── persistence/ Room 实体、DAO、迁移与 Repository
├── domain/          缩略图、缓存、元数据、歌词解析与媒体适配
├── ui/              Compose 屏幕、组件与主题
├── viewmodel/       浏览、导航和预览状态
├── MainActivity.kt
├── FileOpenHistoryActivity.kt
├── ConnectionManagementActivity.kt
└── SettingsActivity.kt
```

## 已实现功能

- 顶部悬浮导航岛与目录工具栏职责分层：第一行仅保留来源分段胶囊与连接、音乐、历史、浏览器、扩展应用坞、设置等全局入口；第二行路径栏右侧集成搜索、排序、视图切换、刷新与按需显现的剪切板胶囊，并经 `TopBarLayoutBudget` 动态预算防止极端缩放变形。网络页展示已保存的 SMB 连接。
- 本地文件：从 Android 主要共享存储根目录开始浏览，不能导航到该目录之外。
- SMB：新增、编辑和删除连接，使用加密密码访问共享目录。
- 统一文件源接口：`FileSource`、`LocalFileSource`、`SmbFileSource`、`FileItem`、`FileHandle`。
- D-pad 交互：列表项和按钮可聚焦，焦点呈现冰白光学视觉反馈，OK 打开，Back 返回；长列表提供悬浮玻璃「回到顶部」按钮、根目录 Back 优先回顶、操作菜单回顶以及翻页/Home 快捷键。
- 浏览模式：列表 / 网格切换，右侧快速预览当前焦点文件。
- 文件查找：递归搜索当前目录树，支持按名称、大小或修改时间排序及直接输入路径。
- 状态反馈：加载中、空目录、错误提示、刷新。
- 图片支持本机与 SMB 的单页和双页阅读，按目录保存方向、封面与配对起点。胶卷按需取缩略图，原图按屏幕像素预算采样。
- 视频：本地/SMB 流式播放、自动匹配同名字幕、手动选择 ASS/SSA/SRT、内封 ASS/SSA 特效、倍速、进度控制与六种画面模式；缩略图通过范围读取取帧。
- 文本按范围读取并自动选择纯文本、小说或代码，可手动切换、调整排版并恢复阅读进度。
- 音频可在浏览、看图和阅读时继续播放，支持系统控制、队列恢复、歌单、独立历史、全屏封面、全屏歌词与睡眠定时。
- 内置网页浏览器（`:browser` 独立进程）：支持本地/SMB HTML 真实渲染、WebView 内核诊断与升级、光学磁吸光标与三态遥控导航、广告与恶意弹窗拦截、书签/历史/分站点设置、纯局域网扫码协作与传包、视频流原生硬解接管、网页正文双栏净化阅读以及本机/NAS 下载定位闭环。

## 路线图

按优先级大致排序：

1. **缓存治理**：增加缓存大小上限与 LRU 清理策略。
2. **权限演进**：本地文件改为 SAF / MediaStore 优先，减少对传统外部存储权限的依赖。
3. **文件操作**：复制、移动、删除文件。
4. **连接增强**：增加服务器收藏与最近连接入口。
5. **媒体增强**：支持更多歌词 / 字幕格式。
6. **测试**：扩充连接管理、设置、数据库迁移和 D-pad 导航的设备端回归覆盖。

也欢迎通过 Issue 或 PR 提出新的方向。
