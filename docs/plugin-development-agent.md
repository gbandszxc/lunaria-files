# Lunaria Files 插件 V1 · Agent 速查

交付独立 Android APK，使用自己的 application ID。`minSdk=23` 可覆盖宿主支持的 Android 版本。复制[已验收的 Manifest 与 Java 示例](plugin-development.md#写第一个插件)，再按任务裁剪。

## 协议

- **发现**使用导出 Activity。Intent filter 的 action 为 `com.github.gbandszxc.lunariafiles.PLUGIN_V1`，category 为 `android.intent.category.DEFAULT`，发现用 filter 不带 data。要接文件 URI，再加一条同 action/category、`android:scheme="content"` 的 filter。Activity 标签是显示名，完整 `ComponentName` 是登记 ID。
- **Activity metadata** 中，`lunaria.surfaces` 为逗号分隔字符串，至少一个 `home,text,audio,video,image,network`。匹配忽略大小写和两侧空格。`lunaria.settings`、`lunaria.readFile` 是布尔值，默认 `false`。
- **调用**使用同 action 的显式 Intent，字符串 extras 为 `surface`、`name`、`path`。文件 URI 见 `Intent.data`。Activity 返回仅用于收回文件授权。

| `surface` | `name` | `path` | `data` |
| --- | --- | --- | --- |
| `home` | 空串 | 来源内当前目录，根目录可为空 | 无 |
| `text` / `audio` / `video` / `image` | 文件名 | 来源内相对文件路径 | `readFile=true` 且文件已就绪时为 `content:` URI |
| `network` / `settings` | 空串 | 空串 | 无。设置由 `lunaria.settings` 开启 |

- **读取**使用 `ContentResolver`，`path` 只作上下文。URI 授权为 `FLAG_GRANT_READ_URI_PERMISSION`，调用返回、宿主页面销毁或下一次启动扩展时收回。处理空 URI、授权回收和 I/O 失败。`getType()` 查询 MIME，`OpenableColumns.DISPLAY_NAME` / `SIZE` 查询文件名和可空大小。
- **I/O 边界**中，本地文件可 seek。SMB 在 API ≥ 26 且大小已知时可 seek，其余用顺序流。后台分块读取。插件自行保存设置并校验外部 Intent，SMB 凭据归宿主管理。播放器叠层和宿主内设置 Compose 界面是内置插件能力。

## 源码入口

- 发现与启动见 [Plugins.kt](../app/src/main/java/com/github/gbandszxc/lunariafiles/plugins/Plugins.kt) 的 `discoverPlugins`、`enabledPlugins`、`launchPlugin`、`PluginActions`。
- 目录、登记、开关、移除、设置见 [PluginSettings.kt](../app/src/main/java/com/github/gbandszxc/lunariafiles/PluginSettings.kt) 和 [PluginRepository.kt](../app/src/main/java/com/github/gbandszxc/lunariafiles/data/persistence/PluginRepository.kt)。
- URI 及回收见 [PluginFileProvider.kt](../app/src/main/java/com/github/gbandszxc/lunariafiles/plugins/PluginFileProvider.kt) 和 [PluginFileProviderTest.kt](../app/src/androidTest/java/com/github/gbandszxc/lunariafiles/plugins/PluginFileProviderTest.kt)。

## 验收

Debug APK 覆盖安装 → 「设置 → 插件 → 添加插件」登记（默认停用）→ 启用 → 在声明的页面从「扩展」启动。核对 extras；请求读文件时用实际本地样本验证读取，支持 SMB 时加 SMB 样本。声明设置时验证 `surface=settings`。停用后入口消失，移除后仍装在设备上的 APK 可重新登记。
