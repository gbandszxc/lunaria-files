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

Good TVplorer 是客厅电视上的媒体文件工具。视觉应当冷静、克制、信息密度高，交互以遥控器为主路径、触屏为兜底。

1. **遥控优先**：所有页面必须可用方向键完整遍历，跨区域跳转使用显式焦点目标，禁止依赖几何距离猜测跨区域落点。
2. **焦点必须可见**：焦点目标在电视观看距离下必须有琥珀填充或 2dp 浅琥珀描边；焦点不得只靠颜色差异表达。
3. **内容优先**：不使用卡片套卡片、毛玻璃、装饰性渐变、彩色侧边条或大标题编排；页面空间优先留给文件名、缩略图和媒体内容。
4. **信息密度**：浏览页在 100% 缩放下目标是列表至少 6 行、网格至少 12 张卡片；在 120% 缩放下仍应保持可用密度。
5. **克制动效**：动画只表达状态变化（焦点、展开、加载、面板显隐），时长与曲线统一来自 `TvMotion`；禁止 bounce、elastic、长交错入场。
6. **无原生样式窗体**：不得出现 Toast、Material 下拉菜单、Checkbox、OutlinedTextField、Material 按钮/卡片/进度指示器或系统默认弹窗外观；统一使用本文件定义的 TV 组件。
7. **状态不依赖单一颜色**：选中态同时使用底色、图标色和形状/位置指示；禁用态同时使用透明度和“确认键无效”的行为；加载态使用骨架或弧线。
8. **触屏兜底**：每个可操作控件都必须可点击，独立触控目标不小于 `48dp`；触屏点击可聚焦项时先移动焦点，再次点击才执行打开类动作。

## 3. 色彩

### 3.1 Token 表

所有业务 UI 颜色必须从 `ui/theme/TvTokens.kt` 的 `TvColors` 取用，禁止其他硬编码。例外仅限：媒体画面底色、视频字幕底、封面渐隐使用 `Color.Black`；结构透明使用 `Color.Transparent`。窗口级颜色（状态栏、导航栏、窗口背景）在 `res/values/colors.xml` 中与 `TvColors` 保持同值。

`TvTheme` 在所有页面根部提供 `LocalTvMotionEnabled` 与 TV 配色 `MaterialTheme`：`primary = Focus`、`onPrimary = OnFocus`、`secondary = Accent`、`background = Background`、`onBackground = TextPrimary`、`surface = Surface`、`onSurface = TextPrimary`、`surfaceVariant = Panel`、`onSurfaceVariant = TextSecondary`、`error = Error`、`onError = OnError`、`outline = Outline`、`outlineVariant = OutlineVariant`。Material 3 仅使用 `Text` / `Icon` 图元，不得使用其按钮、卡片、菜单或输入框外观。

| Token | Hex | 用途 |
| --- | --- | --- |
| `Background` | `#0B121A` | App 页面底色、预览页底色、设置内容区底色 |
| `Panel` | `#101A26` | Dock、顶栏容器、快速预览面板、设置侧栏、弹窗/菜单面板、图片/视频覆盖层条 |
| `Surface` | `#152232` | 静止列表行、网格卡片、设置分组、连接行、Neutral/Destructive 动作静止底 |
| `SurfaceRaised` | `#1B2B3D` | 未选中开关轨道、进度条缓冲轨道、骨架微光中间色 |
| `SurfaceSunken` | `#0D1621` | 缩略图井、输入框内底、Chip、歌词面板、文本摘录块 |
| `Focus` | `#FFC857` | 焦点填充；聚焦进度条进度色 |
| `FocusRing` | `#FFE3A1` | 焦点 `2dp` 描边 |
| `OnFocus` | `#151007` | 焦点填充上的主文字/图标 |
| `OnFocusMuted` | `#4C3B12` | 焦点填充上的次级文字（元信息、设置说明、菜单 trailing） |
| `TextPrimary` | `#F3F7FA` | 主文字、图标默认色 |
| `TextSecondary` | `#A8B8C7` | 次级文字、说明、图标弱化色 |
| `TextMuted` | `#728397` | 占位符、行号、弱提示、空封面图标 |
| `Accent` | `#7CC7D8` | 区块标题、选中图标/文字、Chip 强调、加载弧线、进度、光标、路径文件夹图标 |
| `Error` | `#FFA3A3` | 错误文字/图标、Destructive 静止内容、Destructive 聚焦填充 |
| `OnError` | `#351012` | Destructive 聚焦填充上的文字/图标 |
| `Outline` | `#3A4D60` | 输入框静止描边 |
| `OutlineVariant` | `#26384B` | 静止描边、分隔线、Chip 描边、进度条轨道、Dock 标签药丸描边 |
| `Scrim` | `#D9050A0F` | 全屏遮罩；ARGB，约 85% 不透明的近黑色 |

### 3.2 焦点、选中与禁用

- **焦点**：可聚焦容器（动作按钮、列表行、网格卡、Dock 项、设置菜单项）使用 `Focus` 填充 + `OnFocus` 内容 + `2dp FocusRing` 描边。输入框、路径栏、搜索栏、进度条等连续控件不填琥珀底，改用 `2dp FocusRing` + 局部强调（光标、滑块、边框）表达焦点，避免破坏可读性与进度语义。
- **选中 ≠ 焦点**：选中态使用 `Panel`/`Surface` 底 + `Accent` 内容 + 形状/位置指示条；聚焦时焦点样式覆盖选中样式，但保留控件的 `selected` 语义。
  - `TvActionButton`：`Panel` 底 + `Accent` 图标/文字 + 底部 `24dp × 2dp` 指示条。
  - `TvRailAction`：`Accent` 图标 + 底部 `20dp × 2dp` 指示条（距底部 `4dp`）。
  - 设置侧栏菜单项：`Surface` 底 + `Accent` 图标/文字 + 图标与文字之间的 `6dp` Accent 圆点（聚焦且选中时圆点为 `OnFocus`）。
  - 图片胶卷当前项：`Accent` `2dp` 描边 + 右下角“当前”Chip。
  - 音频定时按钮：开启时 `selected`，按钮标签同时显示剩余分钟数。
- **禁用**：`TvActionButton`、`TvRailAction`、设置操作行、保存按钮、翻页按钮、缩放步进按钮保持可聚焦并显示完整焦点样式，内容 alpha `0.45`，确认键不触发；`TvTextField` 禁用时整体 alpha `0.45` 且不可编辑；`TvToggle` 禁用时整体 alpha `0.45` 且不可切换。
- **禁止**：渐变文字、发光、毛玻璃、彩色侧边条、卡片嵌套；封面覆盖层底部的黑色渐隐与字幕底色属于可读性遮罩，不是装饰。

## 4. 间距、圆角与尺寸

### 4.1 间距 token

| Token | 值 | 典型用途 |
| --- | --- | --- |
| `TvSpacing.xs` | `4dp` | 行内小间隔、Chip 纵向内边距 |
| `TvSpacing.sm` | `8dp` | 列表行内边距、列表/网格间距、Chip 横向内边距、Dock 按钮间距 |
| `TvSpacing.md` | `12dp` | 顶栏控件间距、行内图文间距、菜单图标与文字间距 |
| `TvSpacing.lg` | `16dp` | 页面外边距、Dock 与内容区间距、快速预览内边距 |
| `TvSpacing.xl` | `20dp` | 设置侧栏横向内边距、控制面板横向内边距、歌词面板内边距 |
| `TvSpacing.xxl` | `24dp` | 预览页外边距、弹窗内边距、覆盖层横向内边距 |
| `TvSpacing.xxxl` | `32dp` | 设置侧栏纵向内边距、设置内容区上下内边距 |
| `TvSpacing.huge` | `40dp` | 视频错误面板横向内边距 |

### 4.2 圆角与共享形状

| Token | 值 | 用途 |
| --- | --- | --- |
| `TvRadius.sm` | `6dp` | Chip、输入框、缩略图井、骨架块 |
| `TvRadius.md` | `8dp` | 动作按钮、列表行、网格卡、设置菜单项、分组容器、进度条 |
| `TvRadius.lg` | `12dp` | 弹窗/菜单面板、快速预览面板、歌词面板、视频控制面板 |
| `TvRadius.pill` | `100dp` | 提示药丸、开关轨道 |

共享形状：`TvPanelShape`（12dp）、`TvControlShape`（8dp）、`TvChipShape`（6dp）。页面不得重复构造同义圆角。

### 4.3 尺寸 token

| Token | 值 | 用途 |
| --- | --- | --- |
| `TvSizes.action` | `48dp` | 动作高度、列表缩略图、Dock 项、进度条容器高度 |
| `TvSizes.actionCompact` | `40dp` | 紧凑动作（文本预览翻页按钮） |
| `TvSizes.toolbar` | `56dp` | 浏览/预览顶栏高度 |
| `TvSizes.controlBar` | `64dp` | 保留 token；当前没有页面使用 64dp 控制条 |
| `TvSizes.rowMin` | `60dp` | 列表行最小高度 |
| `TvSizes.dock` | `72dp` | 左侧 Dock 宽度 |
| `TvSizes.previewPanel` | `280dp` | 快速预览固定宽度 |
| `TvSizes.icon` | `22dp` | 动作/行内图标 |
| `TvSizes.iconLarge` | `24dp` | Dock、弹窗标题、返回上级行图标 |

### 4.4 页面级尺寸

| 项 | 值 |
| --- | --- |
| 浏览页外边距（含 Dock 右侧） | `16dp`；顶栏与内容区间距 `16dp` |
| 网格卡片最小宽度 | `168dp`；列数按可用宽度计算并限制 `3-6` 列 |
| 列表/网格内部间距 | `8dp`；列表行内边距 `8dp`；网格卡内边距 `8dp` |
| 搜索框折叠/展开宽度 | `48dp` / `280dp` |
| 预览页外边距 | `24dp`（文本、音频）；图片/视频为全屏画面，控制层内使用 `24dp` |
| 图片胶卷高度 / 单项宽度 | `120dp` / `128dp` |
| 文本行号列宽 / 翻页栏高度 | `56dp` / `56dp` |
| 音频封面 / 歌词宽度比 | `36%` / `64%`，间距 `20dp` |
| 设置侧栏宽度 | `240dp`；设置内容区外边距水平 `36dp`、垂直 `32dp` |
| 设置菜单项 / 设置行最小高度 | `64dp` / `84dp` |
| 连接管理外边距 / 连接行最小高度 | `36dp` / `84dp` |
| 网络中心连接行高度 | `64dp` |
| 弹窗宽度 | 默认 `520dp`；SMB 表单 `560dp`；排序菜单 `340dp` |
| 设置侧栏分隔线 | `1dp OutlineVariant` |

所有尺寸随全局显示缩放一起变化，页面不得再乘以缩放倍率。

## 5. 字体

### 5.1 字体角色

使用 Compose 默认单一无衬线字体族；不使用 display 字体、流式字号或独立字体缩放。

| 角色 | 字号 / 行高 | 字重 | 用途 |
| --- | --- | --- | --- |
| `TvType.pageTitle` | `30sp / 36sp` | Bold | 页面标题：设置、设置区块、连接管理 |
| `TvType.sectionTitle` | `22sp / 28sp` | SemiBold | 区块标题、预览页标题、弹窗标题、设置行标题 |
| `TvType.rowTitle` | `22sp / 28sp` | SemiBold | 列表文件名、连接名称、音频标题 |
| `TvType.gridTitle` | `18sp / 24sp` | SemiBold | 网格卡片标题 |
| `TvType.body` | `20sp / 30sp` | Normal | 正文、文本预览、输入文字、歌词基础样式 |
| `TvType.label` | `18sp / 24sp` | SemiBold | 动作标签、路径、搜索、菜单项、设置行说明（常规字重变体） |
| `TvType.meta` | `16sp / 22sp` | Normal | 元信息、Dock 标签药丸、媒体时间 |
| `TvType.caption` | `15sp / 20sp` | Normal | 弱说明、表单说明、字段外部标签 |

专项样式：

| 场景 | 规格 |
| --- | --- |
| 文本预览正文 / 行号 | `TvType.body`（20sp / 30sp） |
| 视频字幕 | `24sp / 32sp` |
| 歌词面板当前行 / 其余行 | `28sp / 40sp` SemiBold / `22sp / 32sp` Normal |
| 全屏歌词当前行 / 其余行 | `34sp / 48sp` SemiBold / `26sp / 40sp` Normal |
| 预览错误文案 | `body` 放大到 `26sp` |
| 输入框内联标签 | `12sp` `TextMuted` |
| 设置页缩放百分比 | `28sp`，居中，固定 `112dp` 宽槽位 |

### 5.2 字号校准与显示缩放

- 字体内置 `0.75` 校准系数，用于把 Android 原始字号校准到电视观看距离下的标准视觉大小；该系数不对用户显示。
- 根 `Density` 使用 `density = baseDensity.density * displayScale`、`fontScale = effectiveFontScale(displayScale) / displayScale`，其中 `effectiveFontScale = 0.75 * displayScale`，因此 `dp` 与 `sp` 各只缩放一次。
- `displayScale` 限制在 `0.8f-1.2f`，九档、步长 `5%`，默认 `100%`。
- 页面必须在 Room 中持久化的比例首次到达后再组合：未就绪时只渲染 `TvColors.Background` 全屏底，不组合业务 UI、不触发焦点请求；禁止先按 `100%` 组合、随后跳到持久化比例。三个 Activity 统一通过 `ui/theme/TvDisplayScale.kt` 的 `TvDisplayScale(fontScale: Float?)` 门控，主页面比例来源为 `MainUiState.fontScale`（`null` 表示未就绪）；设置页内 `+/−` 调整仍实时生效。
- 页面、组件、普通弹窗一律使用设计基准 `dp/sp`，禁止逐层传递缩放参数或手工乘以 `displayScale`。

### 5.3 文本溢出与长文件名

- 列表文件名、网格标题：`maxLines = 1`；未聚焦 `TextOverflow.Ellipsis`，聚焦后改为 `basicMarquee` 横向滚动并把溢出策略改为 `Clip`。
- 网格卡片聚焦时标题只滚动标题行，不改变卡片尺寸或行高。
- 快速预览文件名最多两行并省略；完整名称在预览页标题区最多一行并省略。
- 顶栏标题、路径、搜索词、按钮标签、Dock 标签药丸均单行、不换行；按钮标签在展开期间由 `clipToBounds` 裁切。
- 设置行说明允许换行，行高随内容增加；设置行标题、尾部值单行。
- 文本预览按原始换行断行，长行自动换行；行号列固定 `56dp`。

## 6. 图标系统

- 统一 `24 × 24` viewport，Lucide 风格：`stroke 2`、round cap/join；播放、暂停、上一曲、下一曲使用填充路径。
- 所有 UI 图标必须来自 `ui/theme/TvIcons.kt` 的 `ImageVector`，不得新增图标字体、Material Icons 依赖或新的 XML 矢量 UI 图标。
- 文件类型占位图统一使用 `TvIcons.Folder` / `Image` / `FileText` / `Disc` / `Film` / `File`，与动作图标同一套线性风格；旧的 XML 矢量 UI 图标已移除，不得再新增。
- 可用图标：`Play`、`Pause`、`SkipBack`、`SkipForward`、`Rewind`、`FastForward`、`RotateCcw`、`Rewind10`、`Forward10`、`Timer`、`Gauge`、`AspectRatio`、`Expand`、`ArrowLeft`、`ChevronLeft`、`ChevronRight`、`ChevronUp`、`ChevronDown`、`Search`、`ArrowUpDown`、`Pencil`、`RefreshCw`、`Folder`、`Image`、`FileText`、`File`、`Music`、`Disc`、`Film`、`Grid`、`List`、`Link`、`Settings`、`HardDrive`、`Server`、`Monitor`、`Database`、`FolderUp`、`Plus`、`Minus`、`Trash2`、`Check`、`X`、`Save`、`Info`、`Github`、`WrapText`、`Repeat`、`RepeatOne`、`Shuffle`、`AlertTriangle`、`Eye`。
- 尺寸：动作/行内图标 `22dp`；Dock、弹窗标题、`NavigateUp` 行图标 `24dp`；文件类型缩略图占位 `32dp`，连接行服务器图标 `28dp`；元信息行 `18dp`；空态/错误状态图标 `40dp`；图片胶卷无缩略图占位 `40dp`；视频无媒体/错误图标 `48dp`；音频封面占位 `72dp`，全屏封面占位 `160dp`。
- 图标优先：动作默认未聚焦时只显示图标，标签宽度为 `0` 参与组合；聚焦时标签宽度动画展开到“实测宽度 + 10dp”，透明度同步变化。标签始终保留 `text` 语义，图标本身 `contentDescription = null`，由父节点提供可访问性。
- 标签常显（`TvLabelMode.Always`）仅用于必须持续表明身份或结果的控件：顶栏来源切换（本机/网络）、网络中心“去配置”、连接管理“添加网络地址”、定时弹窗的四个时长档位。
- 动作的图标选择必须表达动作而非装饰：返回用 `ArrowLeft`，刷新用 `RefreshCw`，视图切换用 `Grid`/`List`（显示“将要切换到的视图”），网络位置用 `Link`，连接管理用 `Server`。

## 7. 动效

### 7.1 规格

| 场景 | 规格 |
| --- | --- |
| 焦点颜色/描边 | `120ms`，`LinearOutSlowInEasing` |
| 标签/宽度展开 | `220ms`，`CubicBezierEasing(0.16, 1, 0.3, 1)` |
| 标签/宽度收起 | `140ms`，`CubicBezierEasing(0.4, 0, 1, 1)` |
| 遮罩淡入 | `180ms` 线性 |
| 弹窗/菜单面板进入 | `200ms` 展开曲线 + `scale 0.96 → 1` + fade |
| 弹窗/菜单退出 | 直接随独立窗口关闭，不做退出编排 |
| 预览控制层显隐 | `200ms` 展开曲线，仅 fade，不位移 |
| 网格卡片焦点 | `scale 1.0 → 1.03`，`180ms` 展开曲线 |
| 骨架微光 | `1100ms` 线性循环 |
| 加载弧线旋转 | `1000ms` 线性循环 |
| 提示药丸 | 进入 `180ms` fade + 上移 `12dp`；退出 `140ms`；显示 `2.2s` 后自动消失 |
| 内容切换 | `140ms` Crossfade（`TvMotion.crossfadeMs` 保留，当前页面未调用） |

### 7.2 全局开关

- `LocalTvMotionEnabled` 读取 `Settings.Global.ANIMATOR_DURATION_SCALE`，并用 `ContentObserver` 跟随系统设置实时更新；值为 `0` 时视为关闭。
- 关闭动效时所有时长归零：颜色/描边/宽度/缩放瞬时完成，加载弧线与骨架退化为静止，提示药丸瞬时显隐，面板进入无动画直接呈现。
- 组件统一使用 `if (LocalTvMotionEnabled.current) TvMotion.xxx else tween(0)`；新组件不得绕过该开关。

### 7.3 使用规则

- 动画只表达状态：焦点、展开/收起、显隐、加载、进度。不做页面级编排入场、交错动画或滚动视差。
- 禁止 bounce、elastic、overshoot；开关滑块位移使用展开/收起曲线，滑块尺寸使用展开/收起曲线。
- 网格缩放只作用于卡片自身 `graphicsLayer`，不得改变网格测量尺寸或焦点布局。
- 控制层显隐只改透明度，避免焦点目标在呼出/收起时位置跳动。

## 8. 布局总览

所有 Activity 隐藏状态栏；系统导航栏在浏览、设置、连接管理中保留。图片与视频预览隐藏全部系统栏，并允许边缘手势短暂唤出。所有 Activity 使用 `AppTheme`，窗口背景、状态栏、导航栏均为 `Background`。

### 8.1 浏览主页（列表模式）

```text
┌─────────┬───────────────────────────────────────────────────────────────┐
│ Dock 72 │ 顶栏 56dp                                                     │
│         │ [本机] [网络]  [排序]  [文件夹 /当前/路径 ...........]  [搜索] │
│ 视图 48 │                                                               │
│ 刷新 48 ├───────────────────────────────────────────────┬───────────────┤
│ 返回 48 │ 内容区（列表）                                │ 快速预览 280  │
│         │ ┌───────────────────────────────────────────┐ │ ┌───────────┐ │
│   ...   │ │ [缩略图 48] 文件名 22sp（单行/跑马灯）     │ │ │ 16:10 缩略 │ │
│         │ │             大小  日期  类型 16sp          │ │ │ 文件名     │ │
│ 连接 48 │ └───────────────────────────────────────────┘ │ │ 元数据     │ │
│ 设置 48 │ 行最小 60dp，行间距 8dp                       │ └───────────┘ │
└─────────┴───────────────────────────────────────────────┴───────────────┘
```

- 左侧 Dock 宽 `72dp`，与屏幕上、下、左边界贴合；Dock 与主区域之间、主区域与屏幕上/右/下边界之间均为 `16dp`。
- 顶栏单行 `56dp`，内部控件间距 `12dp`；顶栏与内容区之间 `16dp`。
- 列表模式右侧固定快速预览 `280dp`；预览与内容区之间 `16dp`。

### 8.2 浏览主页（网格模式）

```text
┌─────────┬───────────────────────────────────────────────────────────────┐
│ Dock 72 │ 顶栏 56dp：来源 / 排序 / 路径 / 搜索                          │
│         ├───────────────────────────────────────────────────────────────┤
│ 视图 48 │ 网格：列数 = 可用宽度 / 168dp，限制 3-6 列                    │
│ 刷新 48 │ [16:10 缩略图] [16:10] [16:10] [16:10] ...                    │
│ 返回 48 │  文件名 18sp    文件名   文件名   文件名                       │
│         │  大小/类型 16sp                                                │
│ 连接 48 │                                                               │
│ 设置 48 │ （网格模式不显示快速预览，整行宽度让给卡片）                  │
└─────────┴───────────────────────────────────────────────────────────────┘
```

网格卡片：`16:10` 缩略图 + 单行标题 + 单行元信息；卡内边距 `8dp`，卡片间距 `8dp`，聚焦时整体 `scale 1.03`。

### 8.3 预览页通用骨架

```text
┌──────────────────────────────────────────────────────────────┐
│ 顶栏 56dp                                                    │
│ [← 返回]  标题 22sp                               [状态 chip] │
├──────────────────────────────────────────────────────────────┤
│                                                              │
│ 页面主体                                                     │
│ - 图片/视频：全屏画面，控制层叠加                             │
│ - 文本/音频：外边距 24dp 的常规内容区                         │
│                                                              │
└──────────────────────────────────────────────────────────────┘
```

图片页额外在底部叠加 `120dp` 胶卷；视频页额外在底部叠加圆角控制面板；音频页主体按 `36% / 64%` 分栏。

### 8.4 设置页

```text
┌────────────── 240dp ────────────┬────────────────────────────────────┐
│ 设置 30sp                       │ 显示设置 30sp（Accent）            │
│                                 │                                    │
│ ▌[图标] 显示设置      64dp 菜单 │ ┌────────────────────────────────┐ │
│  [图标] 缓存设置                │ │ 界面缩放            行最小 84dp│ │
│  [图标] 关于                    │ │ [−]   100%   [+]   [恢复默认]  │ │
│                                 │ └────────────────────────────────┘ │
│ [图标] 返回                     │                                    │
└─────────────────────────────────┴────────────────────────────────────┘
```

侧栏 `Panel` 底，内边距水平 `20dp`、垂直 `32dp`；底部留白用 `weight` 把“返回”推到底部。

### 8.5 连接管理

```text
┌ 外边距 36dp ───────────────────────────────────────────────────┐
│ [← 返回]  连接管理 30sp                     [+ 添加网络地址]   │
│ ┌────────────────────────────────────────────────────────────┐ │
│ │ [服务器 28dp] 客厅 NAS                     [编辑] [删除]  │ │
│ │               nas.local:445/media                          │ │
│ └────────────────────────────────────────────────────────────┘ │
│                          行最小 84dp，行间距 12dp              │
└────────────────────────────────────────────────────────────────┘
```

### 8.6 页面外边距汇总

| 页面 | 外边距 |
| --- | --- |
| 浏览 | `16dp`（Dock 与内容区之间同样 `16dp`） |
| 文本预览 | 水平 `24dp`；顶栏 `56dp`；正文顶部 `16dp` |
| 音频预览 | 四周 `24dp`；顶栏 `56dp` |
| 图片预览 | 全屏；顶部控制条高 `56dp`、左右 `24dp`；胶卷高 `120dp`、左右 `24dp`、上下 `8dp` |
| 视频预览 | 全屏；顶部控制条左右 `24dp`；底部控制面板左右 `24dp`、上下 `16dp` |
| 设置 | 侧栏 `20dp × 32dp`；内容区 `36dp × 32dp` |
| 连接管理 | 四周 `36dp` |

## 9. 遥控器焦点导航

遥控器确认键为 `DirectionCenter` / `Enter` / `NumPadEnter`，确认动作在 `KeyUp` 触发；方向键默认在 `KeyDown` 移动焦点。所有跨区域跳转使用 `focusProperties` 显式指定目标，不能依赖几何猜测。

### 9.1 浏览页顶栏

```text
┌────────────────────── 顶栏 56dp ──────────────────────┐
│ [本机] ↔ [网络] ↔ [排序] ↔ [路径] ↔ [搜索]           │
└───┬────────┬──────────┬──────────┬──────────┬─────────┘
    ↓        ↓          ↓          ↓          ↓
 内容区    内容区     内容区*    内容区*    内容区*
              （* 无内容时：排序/路径/搜索停留原位）
```

- 水平顺序固定为：本机 → 网络 → 排序 → 路径 → 搜索。网络 ← 本机；排序 ← 网络；路径 ← 排序；搜索 ← 路径；路径 → 搜索；搜索 → 固定原位（`Cancel`）。
- 顶栏任意控件 ↑ → 当前来源（本机或网络）。
- 来源动作 ↓ → 内容区；无可用内容时回落到路径。
- 排序 / 路径 ↓ → 内容区；无可用内容时保持原位。
- 搜索 ↓ → 内容区；无可用内容时按键被消费并保持原位。
- 路径编辑态：输入框内左右键先移动光标；光标到达起点再按 ← 进入排序，到达终点再按 → 进入搜索；`Enter` 或输入法 `Go` 提交，`Back` 退出编辑。
- 搜索编辑态：光标在起点再按 ← 进入路径；↑ → 当前来源；↓ → 内容区（无内容时消费并停留）；`Back` 在有搜索词时清空搜索词并把焦点移回路径。
- 排序菜单关闭、路径提交/取消后，焦点回到各自触发按钮。

### 9.2 浏览内容区

```text
列表                                     网格
┌───────────────────────────┐            ┌─────┬─────┬─────┐
│ 首项 ↑ → 路径             │            │ ↑   │ ↑   │ ↑   │
│ 其余 ↑/↓ 逐行            │            │ 2D  │ 2D  │ 2D  │
│ 末项 ↓ → 原位            │            │ 2D  │ 2D  │ 2D  │
│ 任意 ← → Dock             │            │ ←   │ 2D  │ →   │
│ 任意 → → 原位             │            └─────┴─────┴─────┘
└───────────────────────────┘            首行 ↑→路径；首列 ←→Dock；
                                          末行 ↓/末列 →→原位
```

- 列表首项（含“返回上一级”）↑ → 路径；网格首行任意列 ↑ → 路径。
- 列表任意项 ← → Dock 上次聚焦项；网格首列 ← → Dock；末列或最后一项 → 固定原位。
- 列表末项 ↓、网格末行 ↓ 固定原位。
- 进入或返回目录、或从详情预览页退出时，焦点锚点记录当前退出文件；列表或网格在组合期计算锚点索引并作为滚动容器初始位置（首帧即定位到锚点，不先渲染列表顶部再跳滚），随后聚焦该文件并恢复右侧快速预览。目录或来源切换时浏览器面板按 `key(来源 + 路径)` 重建，滚动状态不跨目录复用。
- 长按操作：列表行或网格卡片支持遥控器确认键长按（>=500ms）、Menu 菜单键或触屏长按呼出操作菜单（340dp 弹窗），首项提供“文件信息”，点击后打开文件信息弹窗（FileInfoDialog）。
- 触屏点击未聚焦行/卡：只移动焦点并更新快速预览；再次点击已聚焦项才打开。遥控器确认键直接打开当前焦点项。
- “返回上一级”行/卡为触屏单击直接执行；遥控器确认同样直接执行。

### 9.3 左侧 Dock

```text
浏览器模式（宽 72dp）              网络中心模式
┌────────┐                         ┌────────┐
│ [视图] │ ← 聚焦时标签浮在右侧     │  ...   │
│   ↕    │   不改变 Dock 宽度       │   …    │
│ [刷新] │                         │        │
│   ↕    │                         │ [网络  │
│ [返回] │                         │  位置] │
│   ⋮    │ ← 弹性留白              │   ↕    │
│ [连接] │                         │ [连接  │
│   ↕    │                         │  管理] │
│ [设置] │                         │   ↕    │
└────────┘                         │ [设置] │
                                   └────────┘
```

- 浏览器模式：视图切换（图标显示“将要切换到的视图”）、刷新、返回上级从上到下排列，顶部留出 `56dp + 16dp` 空间，避免浮出标签遮挡顶栏来源；底部固定连接管理、设置。浏览页不重复“网络位置”，来源切换在顶栏。
- 网络中心模式：底部固定网络位置（`Link`）、连接管理（`Server`）、设置。
- Dock 上下按视觉顺序移动，不首尾循环；← 固定原位。
- 浏览模式 `→`：顶部“切换视图”动作直接回到顶栏上次焦点（默认“编辑路径”），不先回内容区；其余动作（刷新、返回上级、连接管理、设置）回到主区域最后焦点（来源/顶栏控件/内容区）。
- 网络中心模式 `→`：所有 Dock 动作仍回到主区域最后焦点。
- 确认 Dock 动作后，焦点继续停留在原按钮，直到用户再次使用方向键。
- `TvRailAction` 标签药丸绘制在按钮右侧 `x = 56dp`，使用 `Panel` 底 + `1dp OutlineVariant` + `TvType.meta`，不参与布局，因此不推挤内容。

### 9.4 快速预览、排序菜单、搜索

- 快速预览只读，不加入焦点图，不获得焦点。
- 排序按钮打开 `TvMenu`：宽 `340dp`，右上角，顶部留 `72dp`、右侧 `24dp`。菜单项为 3 个字段 × 2 个方向共 6 项，每项显示字段图标、字段名和 `↑/↓`；打开时焦点落在当前选中项，上下移动，确认应用并关闭，`Back` 关闭并回到排序按钮。
- 搜索框折叠 `48dp`、聚焦或已有搜索词时展开到 `280dp`；展开/收起分别使用展开/收起曲线。搜索递归检索当前目录树，结果刷新不得移动焦点。

### 9.5 网络中心

- 顶栏 `56dp` 显示本机/网络来源动作（标签常显），`↓` 进入首个连接；无连接时进入“去配置”主 CTA。
- “去配置”↑ → 网络来源；← → Dock 上次聚焦项（默认连接管理）；其余方向固定原位。
- 连接行：高 `64dp`、`Surface` 底、圆角 `8dp`、`1dp OutlineVariant`，聚焦 `Focus` 底 + `2dp FocusRing`；`Server` 图标 `24dp Accent`，名称 `rowTitle`，目标 `meta`（`host` + 可选 `/share`，不含端口）。
- 连接行：首行 ↑ → 来源；末行 ↓ 固定原位；任意 ← → Dock 上次聚焦项；→ 固定原位。
- 标题“网络位置”使用 `Accent` + `sectionTitle`。
- 空态：居中 `sectionTitle` 标题“尚未配置 SMB / NAS” + `body` 说明“添加连接后即可浏览网络媒体库。” + `Primary` 主 CTA“去配置”。

### 9.6 设置页

```text
侧栏（240dp）                     内容区
[显示设置] ──→ 首个可操作控件       [−] ↔ 100% ↔ [+] ↔ [恢复默认]
[播放设置] ──→ 快进/快退步长       [5秒] ↔ [10秒] ↔ [15秒] ↔ [30秒]
[缓存设置] ──→ 清理缓存行
[关于]     ──→ 检查更新行
[返回]
```

- 进入设置页初始焦点在“显示设置”。
- 侧栏菜单上下按视觉顺序；`→` 进入当前区块首个可操作控件：显示设置 → 减号（已在 80% 下限时改为加号），播放设置 → 首个步长选项（5秒），缓存设置 → 清理缓存行，关于 → 检查更新行。
- 播放设置：快退与快进步长提供 5 秒、10 秒、15 秒、30 秒四档，默认 10 秒；选中项常显 `Check` 图标与 Accent 指示条。
- 可操作设置行（清理缓存、检查更新、GitHub）`←` 回到对应侧栏菜单项；缩放的减号 `←` 固定回侧栏；其余缩放按钮按行内几何移动，恢复默认 `→` 固定原位。
- 侧栏点击时选中态与焦点同步移动到被点击项；菜单项暴露 `selected` 语义并使用 `Role.Tab`。
- 清理缓存、检查更新、GitHub 为操作行；项目信息、当前缓存为静态行，不可聚焦。

### 9.7 连接管理

```text
顶栏： [← 返回]  连接管理 30sp .................... [+ 添加网络地址]
                                                          │
                                                          ▼
协议弹窗（520dp）                                    SMB 表单（560dp）
┌──────────────────────────┐               ┌──────────────────────────────┐
│ 选择网络协议，当前仅 SMB │               │ 名称 0                       │
│ [SMB]        [取消]      │               │   ↕                          │
└──────────────────────────┘               │ 主机 1 ── 端口 2（同排）      │
        │                                  │   ↕                          │
        └── 同一 Dialog 窗口切换内容 ──────→│ 共享目录 3                   │
                                           │   ↕                          │
                                           │ 匿名访问 4                   │
                                           │   ↕（未匿名）                │
                                           │ 用户名 5 ── 密码 6（同排）    │
                                           │   ↕                          │
                                           │ 域 7                         │
                                           │   ↕                          │
                                           │ [取消] ↔ [保存]              │
                                           └──────────────────────────────┘
```

- 协议选择与 SMB 表单共用同一个 `TvDialog` 窗口，只切换内容，不重建窗口；因此协议 → 表单不会丢失窗口焦点。
- 协议弹窗初始焦点在 SMB；SMB `↓` 保持原位、`→` 进入取消；取消 `↑/←` 回 SMB。
- 表单焦点链固定为 `0 名称 → 1 主机 → 2 端口 → 3 共享目录 → 4 匿名访问 → 5 用户名 → 6 密码 → 7 域 → 取消 → 保存`；勾选匿名访问后跳过 5、6，链变为 `4 → 7`。
- 表单上下键在 KeyDown 被消费、KeyUp 按焦点链显式移动，阻止系统几何搜索抢先移动；输入框内左右键保留给光标。域 `↓` 固定进入取消；取消/保存 `↑` 回域；取消 `←` 固定原位、`→` 保存；保存 `←` 取消、`→` 固定原位。
- 焦点进入任意字段时自动滚入可视区域；表单内容最大高度 `360dp`，超出后纵向滚动。
- 删除确认弹窗宽 `520dp`，操作顺序为取消、删除（Destructive）。
- 连接管理页未显式设置初始焦点；首个可聚焦节点为顶栏返回动作。

### 9.8 图片预览

- 全屏画面是焦点根，初始焦点在画面。
- 画面 `OK`（KeyUp）呼出控制层，`Back`（KeyDown）收起；左右键切换上一张/下一张。
- 控制层展开时初始焦点落在胶卷当前项；画面 `↓` 进入胶卷；顶部返回动作 `←/→/↑` 固定原位。
- 胶卷内左右键按排序切换选中图片，确认键切图；点击胶卷项直接切图，不要求二次确认。
- 控制层收起后焦点回到全屏画面；`Back` 在控制层隐藏时返回文件列表。
- 触屏：单击切换控制层，左右滑动切图。

### 9.9 文本预览

- 加载完成初始焦点在正文；错误态初始焦点在顶部返回动作。
- 正文持焦：`←`/`PageUp` 上一页，`→`/`PageDown` 下一页；`↑` 回返回动作，`↓` 进入“上一页”按钮。
- 翻页按钮持焦时，左右键用于在“上一页/下一页”之间移动焦点，不再翻页；两个按钮 `↑` 均回返回动作，`↓` 固定原位。
- 正文支持触屏左右滑动翻页；底部按钮始终可点击。
- 页码 Chip 显示 `当前页 / 总页数`，不可聚焦。

### 9.10 视频预览

```text
控制层展开（OK 呼出 / Back 收起；初始焦点播放/暂停）
┌──────────────────────────────────────────────────────────────┐
│ [← 返回]  文件名 22sp               [无字幕 chip]  [ℹ 信息]   │ 56dp
├──────────────────────────────────────────────────────────────┤
│                    视频画面 / 字幕 24sp/32sp                 │
│                                                              │
│ ┌──────────────────────────────────────────────────────────┐ │
│ │ [上一个] [◀◀ −N秒] [播放/重播] [▶▶ +N秒] [下一个] [1.0×] │ │ 48dp
│ │  00:12  ▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬  04:56             │ │
│ └──────────────────────────────────────────────────────────┘ │
└──────────────────────────────────────────────────────────────┘
```

- 控制层展开时初始焦点为播放/暂停；返回动作 `↓` → 播放/暂停，`→` → 顶栏“信息”；“信息” `←` → 返回、`↓` → 播放/暂停、其余方向固定原位；顶栏右侧提供“信息”动作打开文件信息弹窗。
- 控制行顺序固定为：上一个 → 快退（`Rewind`，标签显示 `−N 秒`） → 播放/暂停/重播 → 快进（`FastForward`，标签显示 `+N 秒`） → 下一个 → 倍速 → 画面比例；行内左右依次移动，任意按钮 `↑` → 顶栏返回，`↓` → 进度条。
- 进度条交互：
  - `←/→`：直接在进度条上原地调整进度（seek），不移出焦点；
  - 长按梯度加速：左右键长按 <0.8s 为单步进（设置时长），0.8s~2s 步进翻倍（>=20s），2s~4s 步进 60s，>=4s 步进 120s；松开按键后重置；
  - `↑` 回到离开前聚焦的按钮（默认播放/暂停），`↓` 原地停留；时长未知时不响应左右键。
- 快退/快进按钮：按确认键执行快退/快进指定时长（步长由设置页决定，可选 5s / 10s / 15s / 30s，默认 10s）。
- 播放结束重播：ExoPlayer 到达 `STATE_ENDED` 时自动呼出控制层，播放键切换为重播状态（`RotateCcw` 图标与“重播”标签），焦点自动落在重播按钮上，按确认键直接从头播放；画面中央同时显示半透明“播放结束，按确认键重播”提示卡片。
- 控制层隐藏时：`OK`（KeyUp 消费，避免顺带触发按钮）呼出；`←/→` 切换上一个/下一个视频；`Back` 返回文件列表。
- 视频错误态初始焦点在“重试”，与“返回”并列；无字幕时顶栏显示“未检测到字幕”Chip。
- 倍速循环：`1.0× → 1.25× → 1.5× → 2.0× → 1.0×`。
- 画面比例循环：适应屏幕 → 铺满屏幕 → 拉伸全屏 → 原始比例 → 16:9 → 4:3；原始比例在尺寸未知时回退适应屏幕。
### 9.11 音频预览

```text
┌──────────────────────────────────────────────────────────────┐
│ [← 返回]  标题 22sp / 艺术家 · 专辑 16sp                     │ 56dp
├──────────────────────────────────────────────────────────────┤
│ ┌──────── 36% ────────┐  ┌──────────── 64% ─────────────────┐│
│ │                     │  │ 歌词面板 SurfaceSunken 12dp 圆角  ││
│ │      封面（可聚焦）  │  │ 当前行 28sp，其余 22sp            ││
│ │                     │  │                                  ││
│ └─────────────────────┘  └──────────────────────────────────┘│
│ ▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬         01:23 / 04:56        │
│ [顺序播放] [定时 15 分]  歌词来源：同名 .lrc                  │
│ [上一首] [播放/暂停] [下一首] [播放模式] [定时] [全屏歌词]     │
└──────────────────────────────────────────────────────────────┘
```

- 进入音频页初始焦点在播放/暂停；封面 `↓` → 播放/暂停。
- 进度条 `↑` → 封面，`↓` → 播放/暂停；左右键 ±10 秒并在进度条上原地步进（音频控制行没有 ±10 秒按钮，这是唯一的遥控器 seek 入口）；时长未知时不响应。
- 六个控制动作 `↑` 均回进度条；`FlowRow` 允许在极端缩放下换行，换行后第二行按钮 `↑` 仍指向进度条。
- 状态行常显：播放模式 Chip；定时开启时追加“定时 N 分”强调 Chip；歌词来源以 `caption` 文本显示（不是 Chip）。
- 播放模式循环：顺序播放 → 单曲循环 → 列表循环 → 随机播放；顺序播放到末尾停止，其余模式按规则续播。
- 封面：可聚焦，确认键或点击打开全屏封面；全屏封面为页面内覆盖层，模糊封面作背景、原图 Fit 居中、底部显示标题/副标题；`OK`、`Back` 或点击关闭，关闭后焦点回封面。
- 全屏歌词：顶栏返回动作初始聚焦；当前行 `34sp/48sp`、其余 `26sp/40sp` 居中；触屏点击歌词行跳转；`Back` 或返回动作关闭，关闭后焦点回“全屏歌词”按钮。歌词行跳转为触屏专属，遥控器调整进度需先关闭歌词层。
- 歌词滚动：自动把当前行定位到视口约 `1/3` 处；用户触摸拖动暂停跟随，停止滚动 `4s` 后恢复。
- 定时弹窗：`TvDialog` 宽 `520dp`，`15 / 30 / 60 / 120` 四档常显标签，初始焦点在“15 分钟”；“关闭定时”为 Destructive，未开启时禁用；“取消”关闭。经 `Back`、取消、选择档位关闭后，焦点统一回到“定时退出”按钮。
- 定时按墙上时钟推进，暂停期间继续计时；到期停止播放、返回文件列表并提示“定时结束，已停止播放”。播放模式与定时只在本会话有效。

### 9.12 Back 语义

| 位置 | 行为 |
| --- | --- |
| 浏览内容区持焦且路径非空 | 返回上一级 |
| 浏览页其他位置（顶栏、Dock、根目录、网络中心） | 第一次提示“再按一次返回退出应用”，2 秒内第二次退出 |
| 路径编辑 / 搜索有词 / 排序菜单 | 先退出编辑、清空搜索或关闭菜单 |
| 图片/视频控制层展开 | 收起控制层 |
| 图片/视频控制层隐藏、文本、音频无覆盖层 | 返回文件列表 |
| 音频封面/歌词覆盖层 | 关闭覆盖层 |
| 定时弹窗、连接弹窗、排序菜单 | 关闭弹窗/菜单 |
| 设置、连接管理 | 结束当前 Activity |

## 10. 组件规范

### 10.1 TvActionButton

```kotlin
TvActionButton(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: TvActionTone = TvActionTone.Neutral,
    labelMode: TvLabelMode = TvLabelMode.OnFocus,
    compact: Boolean = false,
    selected: Boolean = false,
    contentDescription: String? = null,
)
```

| Tone | 静止底 | 静止内容 | 静止描边 | 聚焦底 / 内容 |
| --- | --- | --- | --- | --- |
| `Neutral` | `Surface` | `TextPrimary` | `1dp OutlineVariant` | `Focus` / `OnFocus` |
| `Primary` | `Panel` | `Accent` | 无 | `Focus` / `OnFocus` |
| `Destructive` | `Surface` | `Error` | `1dp Error 35%` | `Error` / `OnError` |
| `Ghost` | 透明 | `TextSecondary` | 无 | `Focus` / `OnFocus` |

- 尺寸：高 `48dp`（`compact` 为 `40dp`），最小宽 `48dp`，圆角 `8dp`，横向内容内边距 `13dp`。
- 内容：图标 `22dp` + `10dp` 间距 + 标签 `TvType.label`；`icon = null` 时仅渲染标签（必须配合 `labelMode = Always`），用于纯文字动作（如弹窗「关闭」）；未聚焦标签宽度 `0`、透明度 `0`，聚焦时宽度展开到“实测宽度 + 10dp”；标签单行、不换行、裁切。
- `selected`（且未聚焦）：`Panel` 底 + `Accent` 内容 + 底部 `24dp × 2dp Accent` 指示条；聚焦时指示条隐藏，焦点样式优先。
- 禁用：保持可聚焦与完整焦点样式，内容 alpha `0.45`，确认键不触发。
- 无 ripple：`tvClickable` 使用 `indication = null`；触屏与遥控器确认都触发同一动作。
- 共享交互修饰符：`tvClickable(enabled, role, onClick, onTouchClick?)` 用于所有按钮、行、卡，`OK/Enter` 在 `KeyUp` 触发；`tvTabClick(selected, onClick)` 用于设置侧栏，使用 `Role.Tab` + `selectable`，同时暴露 `selected` 语义并让触屏点击同步焦点。
- 语义：合并节点，`Role.Button`，`contentDescription = contentDescription ?: label`，`text = AnnotatedString(label)`；图标 `contentDescription = null`，内部标签文本清空语义避免重复。

### 10.2 TvRailAction

- 固定 `48dp × 48dp`，圆角 `8dp`；图标 `24dp`；静止透明底 + `TextPrimary` 图标。
- 焦点：`Focus` 填充 + `2dp FocusRing` + `OnFocus` 图标。
- 选中（未聚焦）：`Accent` 图标 + 底部 `20dp × 2dp` 指示条（距底 `4dp`）。
- 标签药丸：聚焦时绘制在按钮右侧 `x = 56dp`，`Panel` 底 + `1dp OutlineVariant` + `TvType.meta` 文本；尺寸为文本宽 + `20dp`、文本高 + `12dp`，只做透明度动画，不参与布局，不改变 Dock 宽度。
- 禁用：alpha `0.45`，可聚焦，确认无效。
- 语义同 `TvActionButton`，`contentDescription` 与 `text` 均为 `label`。

### 10.3 FocusSurface（列表行 / 网格卡）

- 形状圆角 `8dp`；静止 `Surface` 底 + `1dp OutlineVariant`；聚焦 `Focus` 底 + `2dp FocusRing`，内容改 `OnFocus` / `OnFocusMuted`。
- 网格卡额外 `scale 1.0 → 1.03`，`180ms` 展开曲线；列表行不缩放。
- 列表行：最小高 `60dp`，内边距 `8dp`，缩略图 `48dp`，图文间距 `12dp`；第一行文件名 `rowTitle`，第二行元信息 `meta`，元信息项间距 `12dp`。
  - 文件：`大小  日期  类型`；目录：`文件夹  日期`。缺失项不显示。
- 网格卡：内边距 `8dp`，缩略图 `16:10`、圆角 `6dp`、`SurfaceSunken` 底；标题 `gridTitle`；元信息为文件大小，大小为空时显示类型。
- “返回上一级”行/卡使用 `FolderUp` 图标，网格卡同样使用 `16:10` 占位区与固定标题区，尺寸不随文件名变化；网格卡在标题下以等高元信息行占位（空格文本），与普通文件卡片保持同高。
- 触屏：`touchFocusFirst = true` 时首次点击只聚焦，二次点击才打开；遥控器确认直接打开。图片胶卷与“返回上一级”行/卡不使用二次确认。

### 10.4 TvSeekBar

- 容器高 `48dp`、圆角 `8dp`；静止 `1dp OutlineVariant` 描边、透明底；聚焦 `2dp FocusRing` 描边 + `Surface` 底。
- 轨道：高 `8dp`、全圆角，左右内边距 `12dp`；静止轨道 `OutlineVariant`；缓冲轨道 `SurfaceRaised`；进度 `Accent`，聚焦时 `Focus`。
- 滑块：静止直径 `12dp`、聚焦直径 `16dp`，`Surface` 填充 + `1dp OutlineVariant` / `2dp FocusRing` 描边；可隐藏（`showThumb = false`）。
- 触屏：点击立即 seek；水平拖动只更新预览，松手提交，取消不提交。
- 遥控器：左右键步进 `10s` 并消费；`durationMs <= 0` 时不消费方向键、不响应触屏，进度显示 `0`。
- 上下键不消费，交给页面焦点图；页面可在自身 `onPreviewKeyEvent` 中接管左右键（预览阶段先于组件）。
- 语义：`contentDescription = "播放进度，左右键或触屏拖动调整"`。

### 10.5 TvTextField

```kotlin
TvTextField(
    value, onValueChange, label,
    modifier = Modifier,          // 真正获得焦点的 BasicTextField
    containerModifier = Modifier, // 外层布局约束
    placeholder = "", enabled = true,
    visualTransformation = None,
    keyboardType = Text, imeAction = Next,
    singleLine = true, inlineLabel = false,
)
```

- 容器高 `56dp`（`inlineLabel = true` 时 `52dp`）、圆角 `6dp`、`SurfaceSunken` 底；静止 `1dp Outline`，聚焦 `2dp FocusRing`；文字 `TvType.body`，光标 `Accent`。
- 默认模式：`caption` 标签在容器上方、间距 `4dp`。
- `inlineLabel = true`：标签与输入行都在 `52dp` 容器内，标签 `12sp TextMuted`，输入行 `body`；SMB 表单统一使用该模式。
- `BasicTextField` 自带 SetText 语义，仪器测试通过 `hasSetTextAction()` 命中；焦点相关修饰符必须挂在 `modifier`（字段自身），布局约束挂在 `containerModifier`。
- 禁用：整体 alpha `0.45`、不可编辑。

### 10.6 TvToggle

- 自绘胶囊轨道 `52dp × 30dp`，圆点 `22dp`，四周内缩 `4dp`；使用 `Role.Checkbox`，单一焦点节点。
- 选中：轨道 `Accent`、圆点 `Panel`；未选中：轨道 `SurfaceRaised`、圆点 `TextSecondary`。
- 静止描边 `1dp OutlineVariant`，聚焦 `2dp FocusRing`；圆点位移使用展开/收起曲线。
- 标签在轨道右侧，`TvType.label`，间距 `12dp`；整行可点击，触屏按下时同时把焦点移到该控件。
- 禁用：整体 alpha `0.45`，不可切换。SMB 表单使用 `testTag("smb-anonymous-toggle")`。

### 10.7 TvChip / TvSpinner / TvProgressBar / TvSkeleton / TvMetaRow

| 组件 | 规范 |
| --- | --- |
| `TvChip` | `SurfaceSunken` 底 + `1dp OutlineVariant` + 圆角 `6dp`；内边距水平 `8dp`、垂直 `4dp`；`caption` 单行；`accent = true` 时文字用 `Accent`；不可聚焦。 |
| `TvSpinner` | 自绘 `270°` 弧线，默认 `28dp`、线宽 `3dp`、`Accent` 色、`1000ms` 线性旋转；关闭动效时静止。 |
| `TvProgressBar` | 高 `8dp` 全圆角；轨道 `OutlineVariant`，进度 `Accent`（`focused` 时 `Focus`）。作为通用组件保留，当前页面未直接使用。 |
| `TvSkeleton` | 圆角 `6dp` 块；动效开启时用 `Surface → SurfaceRaised → Surface` 线性渐变横向扫过，周期 `1100ms`；关闭动效时静止为 `SurfaceRaised`。 |
| `TvMetaRow` | 图标 `18dp` + `8dp` 间距 + `meta` 文本；图标与文字均 `TextSecondary`，单行。 |

### 10.8 TvHintHost

- `TvHintState.show(message)` 显示一条消息，`revision` 自增以重置计时；`TvHintHost` 负责展示和自动清除。
- 底部居中药丸：`Panel` 底 + `1dp OutlineVariant` + `pill` 圆角；内边距水平 `16dp`、垂直 `10dp`；`body` 文本。
- 进入 `180ms` fade + 上移 `12dp`，退出 `140ms`，显示 `2.2s` 后消失；关闭动效时瞬时。
- 用于替代 Toast/Snackbar：退出确认、定时结束、设置页占位提示等。

### 10.9 TvMenuItem

- 高 `52dp`、圆角 `8dp`、横向内边距 `12dp`；图标 `22dp` + `12dp` + 标签 `label` + 可选 trailing `meta`。
- 聚焦：`Focus` 底 + `OnFocus` 内容 + `2dp FocusRing`；选中：`Accent` 内容；trailing 聚焦时为 `OnFocusMuted`，否则 `TextSecondary`。
- 可通过 `focusRequester` 指定初始焦点；点击/确认后由调用方关闭菜单。
- 语义：合并节点，`contentDescription` 与 `text` 均为标签。

### 10.10 TvDialog / TvMenu

```kotlin
TvDialog(
    visible, onDismissRequest, title,
    modifier = Modifier, icon = null,
    width = 520.dp, dismissible = true,
    titleTrailing = null,
    onPreviewKeyEvent = null,
    content, actions,
)

TvMenu(
    expanded, onDismissRequest,
    modifier = Modifier, width = 340.dp,
    content,
)
```

- 使用 `Dialog(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)`；窗口必须设置 `dimAmount = 0`、透明背景、`setWindowAnimations(0)`，并把窗口铺满屏幕；遮罩由组件自绘 `Scrim`，不得使用系统 dim。
- 面板：居中（`TvDialog`）或右上角（`TvMenu`，顶部 `72dp`、右侧 `24dp`）；`Panel` 底 + `1dp OutlineVariant` + 圆角 `12dp`；`TvDialog` 内边距 `24dp`，`TvMenu` 内边距 `8dp`。
- `TvDialog` 面板高度上限为“窗口可用高度 - `16dp`”（`TvSpacing.lg`）；正文槽包在 `Column(Modifier.fillMaxWidth().weight(1f, fill = false))` 中，窗口不足时正文先收缩，标题与操作区因此始终可见；窗口富余时正文仍按内容自然高度布局，既有弹窗外观不变。
- 进入动画：遮罩 `180ms` 线性；面板 `200ms` 展开曲线 + `scale 0.96 → 1` + fade；退出随窗口关闭。
- `TvDialog` 标题行：可选 `Accent` 图标 `24dp` + `sectionTitle` 标题；可选 `titleTrailing` 弱提示槽位于标题行右端（默认 `null` 不渲染，不占正文高度）；标题与正文间距 `20dp`，正文与操作区间距 `20dp`，操作区右对齐、按钮间距 `8dp`。
- `onPreviewKeyEvent`（默认 `null`）挂在弹窗根节点（`fillMaxSize` 的 `BoxWithConstraints`，覆盖面板与自绘遮罩），在焦点链之前接管按键；默认 `null` 时按键行为与既有弹窗完全一致。用于关闭按钮持焦时由上层接管方向键（见 `FileInfoDialog`）。
- `TvDialog` 默认宽 `520dp`，SMB 表单固定 `560dp`；`dismissOnClickOutside = false`，仅 `Back` 关闭（`dismissible` 控制）。
- `TvMenu` 默认宽 `340dp`，遮罩可点击关闭；面板内使用 `TvMenuItem`；打开时由调用方把焦点放到当前选中项。
- 弹窗是独立窗口，可能重置 `LocalDensity`：`TvDialog` / `TvMenu` 必须在创建前捕获已缩放 `Density` 并在内容根部重新 provide，保证 80%-120% 缩放生效。
- 焦点被困在独立窗口内：关闭前焦点不会落回底层页面；关闭后由调用方恢复触发按钮焦点（排序菜单、音频定时弹窗、音频覆盖层均已显式恢复）。
- 弹窗整体必须位于视口内：面板高度上限跟随窗口，正文先收缩并为调用方的滚动容器让出空间，标题与操作区常驻可见（SMB 表单正文最大高度 `360dp`，FileInfoDialog 正文最大 `380dp`）。

### 10.11 FileInfoDialog（文件信息弹窗）

```kotlin
FileInfoDialog(
    visible: Boolean,
    info: FileInfoModel?,
    onDismissRequest: () -> Unit,
    loading: Boolean = false,
)
```

- 统一基于 `TvDialog` 构建，宽度固定 `560dp`，标题为“文件信息”，图标为 `TvIcons.Info`。
- 结构：卡片式分块展示“基本信息”与“媒体元信息”，单卡片使用 `Surface` 底色 + `1dp OutlineVariant` 描边 + `8dp` 圆角。
- 属性行：左侧标签宽 `112dp`（`TextSecondary`，单行），右侧属性值（`TextPrimary`），行内垂直居中对齐（避免中英文字形行高差造成的基线错位），正文容器上限 `heightIn(max = 380.dp)`，超出时纵向滚动；窗口更矮时由 `TvDialog` 面板上限与正文收缩进一步压缩，仍可滚动阅读。
- 滚动：使用 `ScrollState`，仅 `KeyEventType.KeyDown` 且内容可滚动（`scrollState.maxValue > 0`）时处理——↑/↓ 每次约 `72dp`，`PageUp`/`PageDown` 翻一屏（取视口高度，未测量时回退 `300dp`），通过 `dispatchRawDelta` 立即滚动；其余按键（含 `KeyUp`、OK、Back）交回默认处理。
- 关闭按钮始终持焦（打开时请求焦点），滚动由 `TvDialog` 的 `onPreviewKeyEvent` 在 preview 阶段接管，不移动焦点。
- 可滚动时标题行右侧显示 `TvType.caption` + `TvColors.TextMuted` 的“按 ↑ ↓ 滚动”；正文右侧绘制 `3dp` 指示条（`OutlineVariant` 轨道 + `Accent` 滑块，`TvRadius.pill`，滑块最小 `24dp`），只覆盖绘制、不参与正文布局；不可滚动时提示与指示条都不出现。
- 媒体信息加载中显示 `TvSpinner(24dp)` + “正在读取媒体元信息…”。
- 底部操作区为单个高 `48dp` 的 Primary“关闭”纯文字动作按钮（无图标），按 OK 或 Back 关闭。

### 10.12 稳定 testTag 与语义

仪器测试依赖以下标识，重命名或移除必须同步测试：

| testTag | 所属 |
| --- | --- |
| `main-layout` | 主界面根 |
| `main-dock` | 左侧 Dock |
| `source-bar` | 顶栏来源动作容器 |
| `browser-toolbar` | 浏览顶栏 |
| `browser-content` | 浏览内容行容器 |
| `browser-items` | 列表/网格滚动容器 |
| `preview-panel` / `preview-content` | 快速预览面板 / 内容 |
| `connection-dialog` | SMB 表单弹窗面板 |
| `file-info-content` | 文件信息弹窗正文滚动容器 |
| `smb-anonymous-toggle` | 匿名访问开关 |

关键可访问性文案：本机、网络、排序、编辑路径、搜索当前目录、切换为网格视图、切换为列表视图、刷新、返回上级、连接管理、设置、去配置、缩小界面、放大界面、保存、取消、返回。

## 11. 无原生样式窗体（禁令）

以下组件与外观禁止出现在 UI 代码中：

| 禁止 | 替代 |
| --- | --- |
| `android.widget.Toast`、Material Snackbar | `TvHintHost` + `rememberTvHintState` |
| `DropdownMenu` / `ExposedDropdownMenu` | `TvMenu` + `TvMenuItem` |
| `AlertDialog`、系统默认弹窗外观 | `TvDialog`（自绘 Scrim + Panel） |
| Material `Checkbox` / `Switch` | `TvToggle` |
| Material `OutlinedTextField` / `TextField` | `TvTextField`（`BasicTextField` + 自绘容器） |
| Material `Button` / `IconButton` / `FilledTonalButton` | `TvActionButton` / `TvRailAction` |
| Material `Card` / `Surface` 作为容器 | `Modifier.clip` + `background(TvColors…)` + `border` |
| `CircularProgressIndicator` / `LinearProgressIndicator` | `TvSpinner` / `TvProgressBar` |
| Material Icons / 图标字体 / 新增 XML UI 图标 | `TvIcons` |
| ripple / 水波纹 | `tvClickable`（`indication = null`）、`TvToggle`（`indication = null`） |
| 业务色硬编码 | `TvColors`；仅媒体画面/字幕底/渐隐可用 `Color.Black`，结构透明可用 `Color.Transparent`；窗口色仅在 `colors.xml` 与 token 同值 |
| 默认 Material 窗口外观 | `AppTheme`：`Background` 窗口/状态栏/导航栏、`Focus` accent、无 ActionBar、无内容过渡 |

窗口主题要求：

- 三个 Activity 全部使用 `AppTheme`（`android:style/Theme.Material.NoActionBar` 基础上覆盖窗口色，不显示 ActionBar）。
- `windowBackground`、`statusBarColor`、`navigationBarColor` = `#0B121A`；`colorAccent` = `#FFC857`；`windowFullscreen = true`（状态栏隐藏）；`windowContentTransitions = false`。
- 图片/视频预览进入沉浸模式时隐藏全部系统栏，退出后恢复导航栏；不得让系统栏默认颜色与页面底色不一致。

## 12. 各页面规范

### 12.1 浏览页

- 结构：左侧 `72dp` Dock + `16dp` 间距 + 主区域；主区域内顶栏 `56dp` + `16dp` 间距 + 内容区；主区域上/右/下外边距 `16dp`。
- 顶栏单行：本机、网络、排序、路径、搜索。来源动作 `48dp`、标签常显；选中态 `Panel` 底 + `Accent` 内容 + 底部指示条。
- 排序：图标动作，标签 `排序：<字段> <↑/↓>`；菜单 `TvMenu`；每项字段图标 + 字段名 + 方向箭头，共 6 项。
- 路径：`48dp` 高、`Panel` 底、圆角 `8dp`、`1dp OutlineVariant`，聚焦/编辑 `2dp FocusRing`；文件夹图标 + 单行路径；聚焦时显示铅笔图标；确认进入编辑，`Back` 退出，`Enter`/`Go` 提交。
- 搜索：折叠 `48dp`、展开 `280dp`；折叠态搜索图标在 `48dp` 内精确居中，展开后图标在左、输入框从图标右侧开始；占位“搜索当前目录”；`Back` 清空并回到路径。
- 列表：两行行项；第一行文件名，第二行元信息；目录始终排在文件之前；字段排序值相同时按文件名、再按路径排序；行高最小 `60dp`，行间距 `8dp`；聚焦跑马灯。
- 网格：列数按 `(可用宽度 / 168dp).toInt().coerceIn(3, 6)`；卡片间距 `8dp`；聚焦 `scale 1.03`。
- 快速预览：仅列表模式显示；标题“快速预览” + 类型 Chip；缩略图/封面/帧图、文件名、大小、日期、类型；图片/音频/视频补充可用元数据；文本显示前 6 行摘录；元数据后台读取，焦点切换时取消过期任务；面板只读、不参与焦点；低高度时可触屏纵向滚动。
- 加载：6 行骨架（`48dp` 缩略图块 + 两条文本块）+ “正在读取目录…”。
- 空目录：`Folder` 图标 `40dp` + “目录为空” + 提示（可返回时为“选择返回上一级，或刷新当前目录。”，根目录为“刷新当前目录以重新检查文件。”）。
- 搜索无结果：`Search` 图标 + “未找到匹配项目” + “尝试修改搜索词。”；搜索中：`TvSpinner` + “正在递归搜索” + “正在检索当前目录及其子目录。”。
- 错误：`AlertTriangle` `40dp` + “连接或读取失败” + 具体原因 + “使用左侧刷新按钮重试”。
- Dock：图标动作宽 `48dp`，上下间距 `8dp`；三个浏览动作从 Dock 顶部内边距开始上对齐；底部固定连接管理、设置。

### 12.2 图片预览

- 全屏黑色底，原图 `ContentScale.Fit`，无额外页面内边距；加载中保留已有缩略图并叠加 `36dp` 加载弧线。
- 控制层：顶部条 `56dp`、`Panel 92%` 底、左右内边距 `24dp`，含返回动作、单行文件名、`当前序号 / 总数` Chip；底部胶卷高 `120dp`、`Panel 92%` 底、左右 `24dp`、上下 `8dp`。
- 胶卷单项宽 `128dp`、圆角 `8dp`、间距 `12dp`；静止 `Surface` + `1dp OutlineVariant`；当前项 `2dp Accent` 描边 + “当前”Chip；聚焦 `Focus` 底 + `2dp FocusRing`（焦点优先于选中）。
- 控制层显隐 `200ms` fade，不做位移；展开时自动滚到当前项并聚焦。
- 触屏：单击切换控制层，左右滑动切图，点击胶卷项直接切图。
- 加载失败：保留占位图，叠加半透明 `SurfaceSunken` 错误面板（`AlertTriangle` + 错误文案）。
- 胶卷缩略图只为可见项请求，离屏或退出时释放。

### 12.3 文本预览

- 结构：水平外边距 `24dp`；顶栏 `56dp`（返回动作 + 文件名 + “自动换行”静态标签：chip 外观 + `WrapText` 图标，不可聚焦）；正文顶部 `16dp`；底部翻页栏 `56dp`。
- 正文：行号列宽 `56dp`、`TextMuted`；正文 `20sp / 30sp`、`TextPrimary`；每页行数按 `可用高度 / 30sp 行高` 计算并限制 `6-30`，首帧默认 `14`；原始行号保留。
- 翻页栏：页码 Chip + “上一页”/“下一页”紧凑动作（`40dp` 高），到达边界时禁用但保持可聚焦。
- 超过 `1 MiB` 时在正文上方显示 `Accent` 文本“仅显示前 1MB”。
- 加载中居中 `36dp` 弧线；错误显示 `PreviewErrorPanel` 并把初始焦点放到返回动作。
- 触屏左右滑动翻页；按钮始终存在。

### 12.4 视频预览

- 全屏黑色底；视频画面按画面比例模式绘制，字幕 `24sp / 32sp` 居中底部，带 `Black 70%` 圆角底；控制层展开时字幕底部预留 `208dp`，避免被控制面板遮挡。
- 控制层顶部条 `56dp`（返回动作 + 文件名 + “未检测到字幕”Chip + “信息”动作）；底部面板 `Panel 92%` 底 + 圆角 `12dp` + 内边距水平 `20dp`、垂直 `16dp`。
- 控制行：高 `48dp`，按钮间距 `10dp`，顺序见 9.10；进度行：左侧当前时间、右侧总时长（`meta`），中间 `TvSeekBar` 显示缓冲。
- 加载中：黑色底 + 居中 `36dp` 弧线；无可用视频：`Film` 图标 `48dp` + “没有可用的视频”。
- 播放错误：面板内 `AlertTriangle` + 错误文案 + “重试/返回”，初始焦点“重试”；播放中断的错误用居中半透明 `Panel` 条提示。
- 播放/暂停/重播、上一个/下一个、快退/快进（步长设置可调）、倍速、画面比例均为 `TvActionButton`；倍速与画面比例标签直接显示当前值。
- 控制层展开/收起、Back、左右切视频、点击画面切换控制层、播放结束重播的行为见 9.10。

### 12.5 音频预览

- 结构：四周 `24dp`；顶栏 `56dp`：返回动作 + 标题（缺失时回退文件名）+ 艺术家 · 专辑副标题。
- 主体分栏：封面 `36%`、歌词 `64%`，间距 `20dp`，顶部 `16dp`；封面圆角 `12dp`、`Panel` 底、静止 `1dp OutlineVariant`、聚焦 `2dp FocusRing`，聚焦时底部浮出“确认键查看全屏封面”Chip。
- 歌词面板：`SurfaceSunken` 底、圆角 `12dp`、内边距 `20dp`；当前行 `28sp/40sp` SemiBold `TextPrimary`，其余 `22sp/32sp` `TextSecondary`，行间距 `6dp`；自动跟随当前行到视口约 `1/3`。
- 进度行：`TvSeekBar` 占满剩余宽度，右侧 `当前时间 / 总时长` 文本；下方状态行与六按钮控制行，间距 `12dp`，按钮间距 `10dp`。
- 控制按钮：上一首、播放/暂停、下一首、播放模式、定时退出、全屏歌词。播放模式图标：顺序播放 `List`、单曲循环 `RepeatOne`、列表循环 `Repeat`、随机播放 `Shuffle`。
- 全屏封面、全屏歌词、定时弹窗见 9.11；歌词为空时显示 `Music` 图标 + “未找到歌词” + “支持同名 .lrc 或内嵌歌词”；加载中显示弧线 + “歌词加载中…”。
- 加载中/无媒体/错误在主体区域居中显示图标 + 文案，不显示半成品控制条。

### 12.6 设置页

- 独立 Activity；侧栏宽 `240dp`、`Panel` 底、内边距 `20dp × 32dp`；标题“设置” `pageTitle`；菜单项高 `64dp`、圆角 `8dp`、横向内边距 `12dp`，图标 `22dp` + `12dp` + 文字 `sectionTitle`；选中 `Surface` 底 + `Accent` 内容 + 左侧 `3dp × 20dp` 指示条；聚焦 `Focus` 底 + `2dp FocusRing`；底部“返回”。
- 侧栏与内容区之间 `1dp OutlineVariant` 分隔线。
- 内容区外边距水平 `36dp`、垂直 `32dp`；区块标题 `pageTitle` + `Accent`；标题与内容间距 `24dp`；内容可纵向滚动。
- 分组：`Surface` 底 + `1dp OutlineVariant` + 圆角 `8dp` + 内边距 `4dp`；组内分隔线 `1dp`、左右 `20dp`。
- 设置行：最小高 `84dp`，内边距水平 `20dp`、垂直 `14dp`；图标 `22dp`；标题 `sectionTitle` + 尾部值 `label`；说明 `label` 常规字重（18sp），可换行。
- 显示设置：界面缩放说明 + `[−] 100% [+] [恢复默认]`。百分比固定 `112dp` 宽、最小高 `48dp`、`28sp` 居中；减号在 80% 禁用、加号在 120% 禁用（仍可聚焦）；恢复默认回到 100%。
- 播放设置：快进 / 快退步长说明 + `[ 5秒 ] [ 10秒 ] [ 15秒 ] [ 30秒 ]`。四档单选常显标签，选中项高亮并显示 `Check` 图标，更改实时持久化。
- 缓存设置：当前缓存（静态）、清理缓存（操作行，缓存为 0 或统计中时禁用但可聚焦）。
- 关于：项目信息（静态，版本 + ABI）、检查更新（操作行，提示“检查更新功能开发中”）、GitHub（操作行，打开项目主页）。
- 提示统一使用 `TvHintHost`，禁止 Toast。

### 12.7 连接管理

- 独立 Activity；外边距 `36dp`；顶栏行：返回动作 + “连接管理” `pageTitle` + 右侧“添加网络地址”主 CTA（`Primary`、标签常显）。
- 连接列表：行最小高 `84dp`、`Surface` 底、圆角 `8dp`、`1dp OutlineVariant`、内边距水平 `20dp`、垂直 `14dp`；服务器图标 `28dp Accent`；名称 `rowTitle`；目标 `18sp TextSecondary`，始终包含端口；右侧编辑、删除动作（删除为 Destructive）。
- 空态：居中“当前暂无网络连接”。
- 新增：先打开协议选择 `TvDialog`（`520dp`，标题“添加网络地址”，图标 `Link`，说明“选择网络协议。当前仅支持 SMB。”，SMB 动作 + 取消）；选择 SMB 后同一个 Dialog 切换为表单（`560dp`，`testTag("connection-dialog")`，标题“新增 SMB”/“编辑 SMB”）。
- SMB 表单：`TvTextField` 内联标签模式；名称独占一行；主机与端口同行（端口固定 `128dp`）；共享目录独占一行；匿名访问开关独占一行；用户名与密码同行（等宽）；域独占一行。字段间距 `8dp`，内容最大高度 `360dp` 可滚动（6 行共 `352dp`，默认模式完整可见）。
- 说明文案：新建为“主机必填；共享目录留空时展示服务器全部共享；用户名和密码均留空时匿名连接。”，编辑改为“修改连接信息；……”。
- 匿名访问勾选后隐藏用户名/密码，保存时写入空凭据；主机为空时保存禁用但可聚焦。
- 删除确认 `520dp`：说明为 `将删除“<名称>”，此操作无法撤销。`，操作为取消 + 删除（Destructive）。
- 所有输入、开关、按钮均可遥控器聚焦与触屏点击；字段获得焦点时自动滚入可视区域。

## 13. 显示缩放接入

- 设置页提供 `80%-120%` 九档，步长 `5%`，默认 `100%`；`100%` 表示应用标准尺寸。
- 每个 Compose Activity 必须在 `setContent` 的内容根部读取显示设置，并通过 `CompositionLocalProvider` 同时提供缩放后的 `LocalDensity.density` 与校准后的 `fontScale`；禁止只缩放文字。
- `displayScale` 必须限制在 `0.8f-1.2f`。根 Density 使用：
  - `density = baseDensity.density * displayScale`
  - `fontScale = effectiveFontScale(displayScale) / displayScale`，其中 `effectiveFontScale = 0.75 * displayScale`
- 页面、组件和普通弹窗直接使用设计基准 `dp/sp`，不得逐层传缩放参数或手工乘以 `displayScale`，避免遗漏和双重缩放。
- `Dialog` 等独立窗口可能重置 `LocalDensity`：创建前捕获已缩放 `Density`，在弹窗内容根部重新 provide。`TvDialog` / `TvMenu` 已统一实现。
- 新增 Activity 或独立窗口必须补充 `80%` 与 `120%` 回归测试，以原始像素边界验证固定尺寸与文字均随缩放变化；两档物理尺寸比例应为 `1.5`。现有测试覆盖：连接管理外边距 `36dp`、返回与标题间距 `12dp`、端口字段 `128dp`、SMB 弹窗 `560dp`。
- 浏览页 Dock、来源动作、快速预览宽度、行高、网格列数均随缩放变化；120% 下仍需保证至少 4 行列表或 8 张网格卡片可见。

## 14. 启动资产

- Android TV Banner：以 `320 × 180 px` 的 xhdpi PNG 为基准，按各密度提供等比资源；包含完整产品名 `Good TVplorer`。
- Banner 延续深石板背景与琥珀强调色；角色与文件媒体元素位于左侧，产品名位于右侧安全区。
- 启动图标按 `80 / 120 / 160 / 240 / 320 px` 提供 mdpi 到 xxxhdpi 资源，并保留透明安全边距。
- Adaptive icon 使用独立前景与背景层；TV 平台不提供 themed monochrome 图层。

## 15. 可访问性与语义

- 每个可操作控件都必须可聚焦，并同时支持遥控器确认与触屏点击；独立触控目标不小于 `48dp`。
- 焦点状态必须在电视观看距离下清晰可见；焦点样式覆盖选中样式，但控件的 `selected` 语义必须保留。
- 不只依赖颜色表达状态：选中使用指示条/描边/Chip 文案，禁用使用透明度与无效确认，加载使用骨架或弧线。
- 图标动作的父节点必须提供 `contentDescription` 与 `text` 语义；纯装饰图标使用 `contentDescription = null`。
- 文本与焦点控件保持高对比度；错误信息不得泄露密码、SMB 凭据或内部日志。
- 背光遥控器无触屏时，所有主路径必须仅靠方向键、确认键与返回键完成。
