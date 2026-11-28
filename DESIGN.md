# TV 界面设计规范

## 1. 元数据

| 项 | 值 |
| --- | --- |
| 产品 | Good TVplorer |
| 类型 | product（Android TV 媒体文件浏览器） |
| 平台 | Android TV / 电视盒子 / 投影；`minSdk 23`，横屏 |
| UI 技术栈 | Kotlin + Jetpack Compose；Material 3 仅提供 `Text` / `Icon` 图元与配色容器；Media3 播放；Coil 图片 |
| 设计基线 | 1080p 横屏；显示缩放 `100%` 为应用标准尺寸，全部 `dp/sp` 均以本规范数值为基准 |
| 适用范围 | `MainActivity`、`SettingsActivity`、`ConnectionManagementActivity`，以及其内嵌浏览、预览、弹窗、菜单 |

本规范描述当前实现。新增页面、组件或交互必须先遵守本文件；实现与文档冲突时以代码为准，并同步修正本文档。

## 2. 设计意图与原则

Good TVplorer 是客厅电视上的媒体文件工具，采用**光学液态玻璃（Optical Liquid Glass）**视觉语言：**内容无框、浮层成镜、光随焦动**。交互以遥控器为主路径、触屏为兜底。

1. **遥控优先**：所有页面必须可用方向键完整遍历，跨区域跳转使用显式焦点目标，禁止依赖几何距离猜测跨区域落点。
2. **冰白光学焦点**：离散动作、列表行与菜单项聚焦后平滑过渡为冰白光学胶囊（`Focus` → `FocusBottom` 微渐变 + 深石墨反色内容 + 柔和外辉光）；视觉主体（网格海报卡、胶卷缩略图、音频封面）保持画面纯净，聚焦时仅弹簧放大并亮起冰白高光棱环与环境投影，绝不染色盖图。
3. **三层材质纪律**：L0 氛围画布（夜空石墨底 + 大半径冷灰氛围光）、L1 内容舞台（网格、列表、媒体内容静止态无外框、无顶部塑料反光带）、L2 悬浮玻璃（分段导航岛、设置侧板、快速预览、弹窗、菜单使用真光学玻璃：全高连续微弱体积光 + `0.75dp` 45° 菲涅尔棱线 + 外侧柔和投影；API 31+ 弹窗/菜单触发底层 `RenderEffect` 实时高斯模糊，老系统降级高不透明磨砂）。
4. **同心圆角定律**：严格遵守 `内圆角 = 外圆角 - 内边距`，消除内圈套外圈与底部杂线；分段胶囊外层 `TvPillShape`（50%）、内边距 `4dp`、内部滑块同为 `TvPillShape`。
5. **非线性物理动效**：焦点抬升、微压回弹、分段滑块、弹窗景深均采用 `TvMotion` 弹簧曲线；仍 100% 遵循 `LocalTvMotionEnabled` 无障碍降级，禁止弹跳/花哨交错入场。
6. **无原生样式窗体**：不得出现 Toast、Material 下拉菜单、Checkbox、OutlinedTextField、Material 按钮/卡片/进度指示器或系统默认弹窗外观；统一使用本文件定义的 TV 组件。
7. **状态不依赖单一颜色**：选中态使用滑动玻璃托盘/位置/图标语义，禁用态同时使用 `0.45` 透明度和“确认键无效”行为，加载态使用骨架或旋转弧线。
8. **触屏兜底**：每个可操作控件都必须可点击，TV 端核心动作控件基准高度为 `40dp`（紧凑动作 `32dp`）；触屏点击可聚焦文件行/卡时先移动焦点，再次点击才执行打开类动作。

## 3. 色彩

### 3.1 Token 表

所有业务 UI 颜色必须从 `ui/theme/TvTokens.kt` 的 `TvColors` 取用，禁止其他硬编码。例外仅限：媒体画面底色、视频字幕底、渐隐暗幕使用 `Color.Black`；结构透明使用 `Color.Transparent`。窗口级颜色（状态栏、导航栏、窗口背景）在 `res/values/colors.xml` 中与 `TvColors` 保持同值。

`TvTheme` 在所有页面根部提供 `LocalTvMotionEnabled`、`LocalTvModalBlurController` 与 TV 配色 `MaterialTheme`。

| Token | Hex | 用途 |
| --- | --- | --- |
| `Background` | `#080A0F` | 夜空石墨页面底与窗口底 |
| `Panel` | `#131720` | 实色面板基底 |
| `Surface` | `#1C212E` | 实色结构面、聚焦输入框底 |
| `SurfaceRaised` | `#283042` | 骨架微光高光位 |
| `SurfaceSunken` | `#0D1017` | 深槽结构底 |
| `GlassPill` | `#66171C28` | 顶栏分段胶囊与轻浮动作按钮底 |
| `GlassPanel` | `#8C141822` | 设置侧板、快速预览、阅读容器、连接行 |
| `GlassStrong` / `GlassFallbackOpaque` | `#CC131722` / `#EB121620` | API 31+ 真模糊弹窗底 / API 23~30 高不透明降级底 |
| `GlassOverlay` | `#C40E121B` | 媒体控制浮层、提示药丸 |
| `GlassItem` | `#291E2534` | 轻玻璃提示面 |
| `GlassSunken` | `#7A0B0E15` | 输入框沉入式低噪深槽 |
| `GlassSelected` / `GlassSelectedRim` | `#2EFFFFFF` / `#33FFFFFF` | 分段胶囊 / 设置菜单静止选中滑块与微棱 |
| `GlassRed` / `GlassRedRim` | `#2EE5484D` / `#4DFF7B80` | 危险动作玻璃与边缘 |
| `Focus` / `FocusBottom` | `#F4F7FC` / `#DCE6F5` | 冰白光学胶囊垂直柔渐变 |
| `FocusRing` / `FocusGlow` | `#FFFFFFFF` / `#38E6F0FF` | 冰白高光棱环与外侧柔和辉光 |
| `OnFocus` / `OnFocusMuted` | `#0B0E14` / `#3B4659` | 冰白焦点上的深石墨主字与次级字 |
| `TextPrimary` / `TextSecondary` / `TextMuted` | `#F2F5FA` / `#B4C0D2` / `#7A879C` | 主内容、次级元信息、弱提示与占位符 |
| `Accent` / `AccentSoft` | `#64B5FF` / `#2464B5FF` | 强调图标、主 CTA 底色、进度、光标、加载弧线 |
| `Error` / `OnError` / `DangerFocus` | `#FF8A8E` / `#FFFFFF` / `#DC3E42` | 错误语义、危险聚焦文字、珊瑚红危险焦点底 |
| `Outline` / `OutlineVariant` / `Divider` | `#3DFFFFFF` / `#1AFFFFFF` / `#14FFFFFF` | 棱线、静止微框与极淡分隔线 |
| `Scrim` / `ScrimFallback` | `#9904060A` / `#D905070B` | API 31+ 模糊暗幕 / API 23~30 深暗幕 |

光学绘制规则：
- `tvBackdrop` 在 `#080A0F` 底上绘制左上 `#1A4E6E9E`、右下 `#10334155` 两处大半径柔和氛围光。
- `tvLiquidGlass` 组合外侧柔和环境投影（`clipPath(Difference)` 只画在轮廓外）、半透明色面、全高连续体积渐变（`#0DFFFFFF → 透明 → #0A000000`，禁止任何高度硬切反光带）、以及 `0.75dp` 45° 菲涅尔内缩棱边（`#42FFFFFF → #0CFFFFFF → #1EFFFFFF`）。
- `tvLuminousFocus` 提供三种风格：`LuminousPill`（冰白渐变底 + 深石墨文字 + 柔和外辉光 + `1.025x` 抬升）、`OpticalFrame`（内容纯净不染底 + 弹簧放大 + `2dp` 冰白高光棱环 + 环境投影）、`DangerPill`（珊瑚红渐变 + 白字）。

### 3.2 焦点、选中与禁用

- **焦点**：按钮、列表行、设置项、菜单项、网络中心连接行使用 `LuminousPill`；危险动作持焦使用 `DangerPill`；网格缩略图、图片胶卷、音频封面使用 `OpticalFrame`；输入框与面包屑路径聚焦亮起冰白高光棱环；`TvSeekBar` 聚焦时轨道由 `4dp` 增粗至 `8dp` 并弹出 `16dp` 发光圆球。
- **选中 ≠ 焦点**：取消动作按钮底部 `2dp` 短横线；分段胶囊 `[本机 | 网络]` 由底层共享 `TvPillShape` 滑块在选中项间平滑滑行；设置侧栏与步长选项使用 `GlassSelected` 轻透托盘 + `Accent` 图标；图片胶卷当前项使用 `1.5dp Accent` 描边 + 右下角“当前”微胶囊。
- **禁用**：操作按钮保持可聚焦并完整显示焦点样式，内容 alpha `0.45`，确认键不触发；`TvTextField` / `TvToggle` 禁用时整体 alpha `0.45` 且不可编辑/切换。

## 4. 间距、圆角与尺寸

### 4.1 间距 token

| Token | 值 | 典型用途 |
| --- | --- | --- |
| `TvSpacing.xs` | `4dp` | 行内小间隔、Chip 纵向内边距、分段岛内边距 |
| `TvSpacing.sm` | `8dp` | 列表行内边距、路径条控件间距、菜单内边距 |
| `TvSpacing.md` | `12dp` | 顶栏控件间距、顶栏与路径栏间距、图文间距 |
| `TvSpacing.lg` | `16dp` | 网格列间距、快速预览内边距、内容与预览间距 |
| `TvSpacing.xl` | `20dp` | 主页面上下外边距、弹窗正文间距 |
| `TvSpacing.xxl` | `24dp` | 主页面左右外边距、设置页外边距、弹窗内边距、媒体控制层左右内边距 |
| `TvSpacing.xxxl` | `32dp` | 音频/网络中心空态内边距 |
| `TvSpacing.huge` | `40dp` | 视频错误面板横向内边距 |

### 4.2 圆角与共享形状

| Token | 值 | 用途 |
| --- | --- | --- |
| `TvRadius.xs` | `8dp` | 列表缩略图（`TvThumbShape`） |
| `TvRadius.sm` | `12dp` | 输入框、快速预览缩略图（`TvInputShape`） |
| `TvRadius.md` | `14dp` | 网格缩略图、列表行、菜单项、胶卷项（`TvControlShape`） |
| `TvRadius.lg` | `18dp` | 快速预览面板、设置侧板、设置分组、文本阅读区、音频封面（`TvPanelShape`） |
| `TvRadius.dialog` | `22dp` | 弹窗与悬浮菜单（`TvDialogShape`） |
| `TvRadius.pill` | `100dp` | 按钮、分段胶囊、Chip、开关轨道、路径胶囊（`TvPillShape` 50% 圆角） |

### 4.3 尺寸 token

| Token | 值 | 用途 |
| --- | --- | --- |
| `TvSizes.action` | `40dp` | 动作按钮高度、圆形按钮直径、进度条热区高度 |
| `TvSizes.actionCompact` | `32dp` | 紧凑动作（路径返回上级、文本翻页按钮） |
| `TvSizes.toolbar` | `40dp` | 顶层导航栏基准高度（外加 `3dp` 分段岛包边同步对齐 `40dp`） |
| `TvSizes.pathBar` | `32dp` | 面包屑路径条高度 |
| `TvSizes.rowMin` | `48dp` | 列表行最小高度（行内缩略图 `36dp`） |
| `TvSizes.previewPanel` | `268dp` | 快速预览固定宽度 |
| `TvSizes.icon` | `18dp` | 动作/行内图标 |
| `TvSizes.iconLarge` | `20dp` | 列表占位/弹窗标题/返回上级图标 |

### 4.4 页面级尺寸

| 项 | 值 |
| --- | --- |
| 主页面外边距 | 水平 `20dp`、垂直 `14dp`；区域垂直间距 `8dp` |
| 网格卡片最小宽度 | `144dp`；列数按可用宽度计算并限制 `4-7` 列（100% 缩放默认 `6` 列）；横向间距 `12dp`、纵向 `12dp` |
| 搜索框折叠/展开宽度 | `40dp` / `220dp` |
| 预览页外边距 | 音频水平 `24dp` 垂直 `16dp`；文本水平 `24dp` 垂直 `12dp`；图片/视频控制层水平 `20dp` 垂直 `12dp` |
| 图片胶卷高度 / 单项宽度 | `96dp` / `112dp` |
| 文本行号列宽 | `48dp` |
| 音频封面 / 歌词宽度比 | `38%` / `62%`，间距 `24dp` |
| 设置侧栏宽度 | `208dp`；设置页面外边距 `20dp`；右侧最大内容宽度 `720dp` |
| 设置菜单项 / 设置行最小高度 | `44dp` / `62dp` |
| 连接管理外边距 / 连接行最小高度 | `24dp` / `62dp` |
| 网络中心连接行高度 | `52dp` |
| 弹窗宽度 | 默认 `460dp`；SMB 表单 & 文件信息 `500dp`；操作弹窗 `300dp`；排序菜单 `268dp` |

所有尺寸随全局显示缩放一起变化，页面不得再乘以缩放倍率。

## 5. 字体

### 5.1 字体角色

使用 Compose 默认单一无衬线字体族；不使用渐变文字或独立字体缩放。

| 角色 | 字号 / 行高 | 字重 | 用途 |
| --- | --- | --- | --- |
| `TvType.pageTitle` | `24sp / 30sp` | Bold | 页面标题：设置、设置区块、连接管理 |
| `TvType.sectionTitle` | `18sp / 24sp` | SemiBold | 区块标题、预览页标题、弹窗标题 |
| `TvType.rowTitle` | `17sp / 22sp` | SemiBold | 列表文件名、设置行标题、连接名称 |
| `TvType.gridTitle` | `15sp / 20sp` | SemiBold | 网格卡片标题 |
| `TvType.body` | `16sp / 24sp` | Normal | 正文、文本预览、输入文字、文件信息键值 |
| `TvType.label` | `15sp / 20sp` | SemiBold | 动作标签、路径当前段、搜索、设置侧栏、菜单项 |
| `TvType.meta` | `14sp / 18sp` | Normal | 元信息、设置说明、媒体时间、项数统计 |
| `TvType.caption` | `13sp / 17sp` | Normal | 弱说明、表单说明、Chip、字段外部标签 |

### 5.2 字号校准与显示缩放

- 字体内置 `0.75` 校准系数，将 Android 原始字号校准至客厅观看距离标准大小。
- 根 `Density` 使用 `density = baseDensity.density * displayScale`、`fontScale = effectiveFontScale(displayScale) / displayScale`，其中 `effectiveFontScale = 0.75 * displayScale`。
- `displayScale` 限制在 `0.8f-1.2f`，九档、步长 `5%`，默认 `100%`。
- 页面在 Room 持久化比例到达后再组合：未就绪时仅渲染 `TvColors.Background` 空白底，由 `TvDisplayScale(fontScale: Float?)` 统一门控。

### 5.3 文本溢出与长文件名

- 列表文件名、网格标题：`maxLines = 1`；未聚焦 `TextOverflow.Ellipsis`，聚焦后 `basicMarquee` 横向滚动并 `TextOverflow.Clip`。
- 网格聚焦标题滚动与放大仅作用于视觉层，不改变测量占位高度。
- 快速预览文件名最多两行并省略；预览页标题单行省略。

## 6. 图标系统

- 统一 `24 × 24` viewport，Lucide 线性风格（播放/暂停/上一曲/下一曲为实心填充），全部图标来自 `ui/theme/TvIcons.kt`。
- 网格无缩略图卡片使用按 `FileKind` 区分的低饱和渐变底 + 类型专属色图标 + 右下角微缩格式角标（文件夹不显示角标）。
- 顶栏动作（切换视图、刷新、排序、搜索、连接管理、设置）与预览顶栏/控制条采用“图标优先”圆形玻璃键，聚焦时弹簧展开冰白药丸显示标签；来源分段胶囊、弹窗主次按钮及设置步长选项使用常显标签。

## 7. 动效

### 7.1 规格

| 场景 | 规格 |
| --- | --- |
| 焦点抬升 / 棱环 / 辉光 | `TvMotion.focusSpring`：`spring(dampingRatio = 0.82f, stiffness = 420f)` |
| 确认按下微压回弹 | `TvMotion.pressSpring`：`spring(dampingRatio = 0.72f, stiffness = 620f)`（`scale 0.97`） |
| 分段滑块 / 开关滑块 | `TvMotion.slideSpring`：`spring(dampingRatio = 0.86f, stiffness = 380f)` |
| 弹窗 / 菜单入场 & 底层模糊 | `TvMotion.panelSpring`：`spring(dampingRatio = 0.88f, stiffness = 340f)`（背景 `0 → 18dp` 模糊 + `1.0 → 0.985` 景深，面板 `0.94 → 1.0`） |
| 色彩过渡 | `TvMotion.colorSpec`：`140ms`，`CubicBezierEasing(0.2, 0, 0, 1)` |
| 动作标签/搜索展开 & 收起 | `220ms CubicBezierEasing(0.16, 1, 0.3, 1)` / `150ms CubicBezierEasing(0.4, 0, 1, 1)` |
| 网格海报聚焦 | `scale 1.0 → 1.06`，`TvMotion.focusSpring` |
| 骨架微光 / 加载弧线 | `1100ms` / `1000ms` 线性循环 |
| 提示药丸 | 弹簧上移入场，显示 `2.2s` 后退出 |

### 7.2 全局开关

- `LocalTvMotionEnabled` 实时监听 `Settings.Global.ANIMATOR_DURATION_SCALE`；关闭时所有动画立即归零为 `snap()` / `tween(0)`，加载动画静止。

## 8. 布局总览

所有 Activity 隐藏状态栏；浏览、设置、连接管理保留系统导航栏；图片与视频预览沉浸隐藏全部系统栏。窗口背景与系统栏均使用 `#080A0F`。

### 8.1 浏览主页（顶部悬浮液态玻璃岛）

```text
┌ 外边距 20dp × 14dp ──────────────────────────────────────────────────────────┐
│ [ 本机 | 网络 ]                     [视图] [刷新] [排序] [搜索] | [连接] [设置] │ 40dp
├──────────────────────────────────────────────────────────────────────────────┤
│ [← 上级]  📁 本机 › Movies › TestMedia                          12 项        │ 32dp
├──────────────────────────────────────────────────────────────────────────────┤
│ 网格模式（全宽 4~7 列去框海报流）     │ 列表模式（全宽去框列表 + 右侧 268dp 玻璃预览）│
│ [16:10 封面] [16:10] [16:10] ...     │  [36] 文件名 / 元信息    │ ┌─────────┐│
│  文件名       文件名   文件名         │  [36] 文件名 / 元信息    │ │ 16:10   ││
│  大小         大小     大小           │  (聚焦呈冰白光学胶囊)    │ │ 标题+元 ││
└──────────────────────────────────────┴──────────────────────────┴─┴─────────┴┘
```

- 取消左侧竖条 Dock，100% 释放横向内容宽度；彻底消除浮签遮字与内圈套外圈。
- 面包屑路径条静止态无外框，聚焦或编辑时浮现玻璃胶囊与高光棱环；列表或网格向下滚动浏览时，路径条右侧计数自动展示为 `当前序号 / 总数 项`。
- 网格模式不显示快速预览，整行宽度让给 `4-7` 列海报卡片（100% 缩放默认 `6` 列）。
- **长列表回到顶部胶囊**：处于顶部时完全隐藏；列表向下滚动 ≥ 4 项、网格向下滚动 ≥ 2 行时，在内容区域右下角（列表模式下位于列表内部，不遮挡快速预览）弹簧浮现一枚高对比悬浮玻璃按钮（`GlassOverlay` 底 + 外投影），聚焦时展开为冰白胶囊 **「回到顶部」**。

### 8.2 预览页与二级页骨架

- **音频预览**：无外框顶栏（悬浮圆形返回/信息 + 飘浮标题）+ 左 `38%` 悬浮大圆角封面 + 右 `62%` 无框上下羽化滚动歌词 + 底部无框 `TvSeekBar` 与居中悬浮胶囊控制组；全屏背景渲染模糊封面动态氛围光与垂直暗角。
- **图片 / 视频预览**：控制层展开时使用顶部与底部电影级渐隐暗幕替代长条带框大盒；图片底部直接悬浮 `96dp` 胶卷缩略图；视频底部为居中悬浮按钮组 + 通栏无框细进度轨（弹窗时自动抑制根部 `RenderEffect` 防 `SurfaceView` 闪烁）。
- **胶卷画面**：缩略图按原比例居中裁剪并铺满圆角卡片。相机内嵌缩略图中可识别的上下黑边先裁除，再计算填充。
- **图片加载状态**：原图就绪前显示当前照片可用的缩略图。胶卷在切图时保留当前视窗，仅当选中项移出可视范围时滚动。加载最终失败时在画面中央显示玻璃错误面板，初始焦点落在「重试」。
- **文本预览**：无外框顶栏 + 单层柔和玻璃阅读纸（聚焦微棱边）+ 右下角悬浮玻璃翻页胶囊 `[ ‹  1 / N  › ]`。
- **设置页**：左侧 `208dp` 悬浮大圆角玻璃侧板（距屏边 `20dp`，无菜单圆点）+ 右侧限宽 `720dp` 内容区；显示设置包含实时缩放样张预览卡。
- **连接管理**：顶栏无外框包裹，与返回按钮/标题保持 `24dp` 外边距与 `12dp` 间距；弹窗底部操作按钮常显文字标签。

## 9. 遥控器焦点导航

遥控器确认键为 `DirectionCenter` / `Enter` / `NumPadEnter`（`KeyUp` 触发），方向键默认在 `KeyDown` 移动焦点，跨区域全部采用显式 `focusProperties`。

### 9.1 主页顶栏、路径栏与内容区

- 顶栏水平链：`本机 ↔ 网络 ↔ [切换视图 ↔ 刷新 ↔ 排序 ↔ 搜索 ↔] 连接管理 ↔ 设置`（两端 `Cancel`；所有项 `up = Cancel`）。
- 顶栏 `down`：浏览模式下 `搜索` 直达内容区（无内容落到路径栏），其余顶栏项 `down` 到 `编辑路径`；网络中心模式下所有顶栏项 `down` 到连接列表或“去配置”。
- 路径栏：`返回上级`（可返回时）`↔ 编辑路径`；路径栏 `up` 回到顶栏上次聚焦项（默认当前来源），`down` 到内容区。
- 内容区：列表首项 / 网格首行 `↑` → `编辑路径`；最左列 / 列表 `←` → `Cancel`；末行 / 末项 `↓` → `Cancel`。
- 长列表回顶与翻页：
  - 当悬浮「回到顶部」胶囊可见时，列表任意行或网格最右列 / 末项按 `→` 可落焦该胶囊；胶囊上按 `←` 精准退回原内容焦点，按 `↑` 直达顶栏上次聚焦项，按 `OK` 平滑回顶并将焦点归位至首项。
  - 在根目录（`path` 为空）向下滚动浏览内容区时，按 `Back` 先回顶并将焦点归位至首项；回到顶部后再次按 `Back` 才触发两次返回退出确认（子目录仍保持 `Back` 返回上一级）。
  - 长按确认键 / `Menu` 键呼出操作菜单并支持打开 `FileInfoDialog`；目录已向下滚动时菜单内提供 **「回到顶部」** 项。
  - 浏览列表/网格同时支持 `PageUp / ChannelUp`、`PageDown / ChannelDown` 按可视页翻页与 `Home` 一键回顶。
- 确认 `切换视图` 或 `刷新` 后焦点保持在原按钮；排序菜单关闭后焦点回排序按钮。

### 9.2 网络中心、设置页、连接管理与预览页

- 网络中心、设置页、连接管理（协议弹窗与 SMB 表单 `0~7` 焦点链）、图片/文本/音频/视频预览的焦点流转、梯度快进快退与 `Back` 语义保持既定规范不变；全宽网格首行均为 `4-7` 列，首行全部显式 `up = navigation.path`。

## 10. 稳定 testTag 与可访问性

仪器测试依赖以下 `testTag`：`main-layout`、`source-bar`、`browser-toolbar`、`browser-content`、`browser-items`、`back-to-top`、`preview-panel`、`preview-content`、`connection-dialog`、`file-info-content`、`smb-anonymous-toggle`。

关键可访问性文案：本机、网络、排序、编辑路径、搜索当前目录、切换为网格视图、切换为列表视图、刷新、返回上级、回到顶部、连接管理、设置、去配置、缩小界面、放大界面、保存、取消、返回。

## 11. 持久化与缩放测试基准

- `DisplaySettingsRepository` / `PlaybackSettingsRepository` / `SmbConnectionRepository` 统一通过 Room 存储，严禁 UI 层直接读写偏好设置或绕过 `TvDisplayScale`。
- 连接管理外边距 `24dp`、返回与标题间距 `12dp`、端口字段 `112dp`、SMB 弹窗 `500dp`、预览面板 `268dp` 等基准尺寸均随全局 `displayScale`（`80%-120%`）等比缩放。
