# Lunaria Files 插件开发指南

第三方插件是独立安装的 Android APK，通过 **Android 插件协议 V1** 接入 Lunaria Files。用户先在同一台设备上安装 APK，再进入「设置 → 插件 → 添加插件」选择扩展。添加后默认停用，在插件详情页打开「启用插件」即可使用。

「添加插件」展示设备上已安装且兼容的扩展。如果 APK 已传到电视，可以用 Lunaria Files 找到它，按菜单键选择「安装」，按 Android 的提示完成安装，再回到插件目录。停用后，该插件会从对应页面的「扩展」菜单中隐藏。移除会清除 Lunaria Files 内的登记，APK 和第三方应用自己的设置仍由 Android 和该应用管理。

内置的「动画弹幕」可以直接在插件页启用，再从视频页的「弹幕匹配」手动联网匹配或从文件导入。

## 1. 创建扩展 APK

用 Android Studio 创建独立的 Android 应用，使用自己的 application ID。以下示例使用 Java、`com.example.lunariaextension`，只依赖 Android SDK。设置 `minSdk = 23` 可覆盖宿主目前支持的 Android 版本。调试时使用已提供「插件」菜单的 Lunaria Files 构建。

在 `app/src/main/AndroidManifest.xml` 的 `<application>` 内加入以下声明。目录展示 Activity 的标签。一个 APK 可以声明多个入口，每个入口以自己的包名和完整 Activity 类名独立登记。

```xml
<activity
    android:name="com.example.lunariaextension.ExtensionActivity"
    android:exported="true"
    android:label="文本扩展示例">
    <intent-filter>
        <action android:name="com.github.gbandszxc.lunariafiles.PLUGIN_V1" />
        <category android:name="android.intent.category.DEFAULT" />
    </intent-filter>
    <intent-filter>
        <action android:name="com.github.gbandszxc.lunariafiles.PLUGIN_V1" />
        <category android:name="android.intent.category.DEFAULT" />
        <data android:scheme="content" />
    </intent-filter>
    <meta-data android:name="lunaria.surfaces" android:value="home,text" />
    <meta-data android:name="lunaria.settings" android:value="true" />
    <meta-data android:name="lunaria.readFile" android:value="true" />
</activity>
```

第一个过滤器用于发现插件和处理无文件的入口，保留原样。示例同时处理带 `content:` URI 的启动，因此声明第二个过滤器。扩展 Activity 需要允许宿主启动，扩展自己的其它 Activity 可以按需限制导出。 [Android Intent 过滤器](https://developer.android.com/guide/components/intents-filters?hl=zh-cn)

| Activity 元数据 | 类型 | 用途 |
| --- | --- | --- |
| `lunaria.surfaces` | 字符串，必填 | 逗号分隔的页面值，至少声明一个受支持的值。 |
| `lunaria.settings` | 布尔值，默认 `false` | 在插件详情显示「插件设置」，由同一个 Activity 处理。 |
| `lunaria.readFile` | 布尔值，默认 `false` | 用户从文件预览调用扩展时，可取得当前文件的临时只读 URI。 |

## 2. 接收页面与文件

用户在相应页面的工具栏选择「扩展」，再选择你的插件。宿主用 V1 action 和指定 Activity 的显式 Intent 启动扩展，携带三个字符串 extra。设置入口也使用同一个 action。

| `surface` | 入口 | `name` | `path` | `intent.data` |
| --- | --- | --- | --- | --- |
| `home` | 文件管理器主页 | 空 | 当前目录的来源内相对路径，根目录可以为空 | 无 |
| `text` | 文本预览 | 当前文件名 | 当前文件的来源内相对路径 | 可有 |
| `audio` | 音频预览 | 当前文件名 | 当前文件的来源内相对路径 | 可有 |
| `video` | 视频预览 | 当前文件名 | 当前文件的来源内相对路径 | 可有 |
| `image` | 图像预览 | 当前文件名 | 当前文件的来源内相对路径 | 可有 |
| `network` | 连接管理 | 空 | 空 | 无 |
| `settings` | 插件详情中的「插件设置」 | 空 | 空 | 无 |

`settings` 由 `lunaria.settings` 开启，`lunaria.surfaces` 只填写前六个页面值。把 `path` 当作显示或业务上下文。读取文件时使用 `ContentResolver.openInputStream(intent.data)`，并处理空 URI、权限撤销和读失败。 [Android ContentResolver](https://developer.android.com/reference/android/content/ContentResolver#openInputStream(android.net.Uri))

- 文件已就绪且声明了 `lunaria.readFile` 时，宿主通过 `FLAG_GRANT_READ_URI_PERMISSION` 临时授权当前文件，扩展结束时收回。请在本次操作内完成读取。MIME 类型可用 `getType()` 查询，文件名和大小可用 `query()` 查询 `OpenableColumns.DISPLAY_NAME` 和 `OpenableColumns.SIZE`。
- 本机文件支持随机读取。Android 8.0 及以上的已知大小 SMB 文件也支持随机读取，其余 SMB 文件按顺序读取。大文件请在后台分块处理；要给依赖随机读取的库使用时，按需在本次授权期间复制至自己的缓存。
- 第三方代码在自己的 Android 应用进程和权限下运行，设置由插件自己保存。SMB 地址和凭据由宿主管理。V1 的第三方界面通过独立 Activity 展示，播放器叠层和宿主进程内的设置界面目前属于内置插件的能力。

### 最小 Activity 示例

将下面的代码保存为 `app/src/main/java/com/example/lunariaextension/ExtensionActivity.java`。它显示主页和设置入口收到的上下文，并在后台读取文本预览传来的文件开头。

```java
package com.example.lunariaextension;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class ExtensionActivity extends Activity {
    private static final String ACTION = "com.github.gbandszxc.lunariafiles.PLUGIN_V1";
    private static final String HOST = "com.github.gbandszxc.lunariafiles";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent request = getIntent();
        String surface = textExtra(request, "surface");
        if (!ACTION.equals(request.getAction())
                || !("home".equals(surface) || "text".equals(surface) || "settings".equals(surface))) {
            finish();
            return;
        }

        TextView content = new TextView(this);
        content.setTextSize(20);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        setContentView(scroll);

        String summary = "页面 " + surface + "\n文件 " + textExtra(request, "name")
                + "\n路径 " + textExtra(request, "path");
        content.setText(summary);
        if (!"text".equals(surface)) return;

        Uri file = request.getData();
        if (!isLunariaFile(file)) {
            content.setText(summary + "\n当前文件不可读取");
            return;
        }
        new Thread(() -> {
            String preview;
            try (InputStream input = getContentResolver().openInputStream(file)) {
                if (input == null) throw new IOException("文件不可用");
                try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                    char[] buffer = new char[4096];
                    int count = reader.read(buffer);
                    preview = count < 0 ? "" : new String(buffer, 0, count);
                }
            } catch (IOException | SecurityException error) {
                preview = "当前文件不可读取";
            }
            String result = summary + "\n\n" + preview;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) content.setText(result);
            });
        }, "lunaria-text-preview").start();
    }

    private static String textExtra(Intent request, String key) {
        String value = request.getStringExtra(key);
        return value == null ? "" : value;
    }

    private static boolean isLunariaFile(Uri uri) {
        return uri != null && "content".equals(uri.getScheme())
                && ((HOST + ".plugin-files").equals(uri.getAuthority())
                || (HOST + ".debug.plugin-files").equals(uri.getAuthority()));
    }
}
```

导出的 Activity 会收到外部输入，请校验 action、页面值、文件类型和数据大小。示例识别官方构建和 Debug 构建的文件 URI，Android 负责检查临时读取权限。字符串 extra 仅供展示或业务判断，涉及写入、上传或分享时应由用户在插件内确认。

## 3. 安装与验证

1. 用 Android Studio 构建 Debug APK，执行 `adb install -r app/build/outputs/apk/debug/app-debug.apk` 安装到电视或模拟器。
2. 打开 Lunaria Files，在「设置 → 插件 → 添加插件」登记「文本扩展示例」，进入详情启用它。
3. 用主页顶栏「扩展」打开示例，核对当前目录。再预览一个 UTF-8 文本，从顶栏「扩展」打开示例，核对文件名、相对路径和文本内容。若插件面向网络文件，再用 SMB 文件重复一遍。
4. 从「插件设置」打开示例，核对 `surface=settings`。停用后检查工具栏入口，移除后检查它是否重新出现在「添加插件」。

如果目录中看不到扩展，先核对 APK 是否安装在同一 Android 用户下，再核对 action、Activity 的 `android:exported` 和至少一个有效的 `lunaria.surfaces` 值。如果升级后宿主提示扩展已移除，检查包名或 Activity 类名是否改变，旧登记可以移除后重新添加。

宿主的发现与启动逻辑见 [Plugins.kt](../app/src/main/java/com/github/gbandszxc/lunariafiles/plugins/Plugins.kt)，文件访问见 [PluginFileProvider.kt](../app/src/main/java/com/github/gbandszxc/lunariafiles/plugins/PluginFileProvider.kt)。
