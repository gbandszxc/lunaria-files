# Lunaria Files 插件开发指南

给 Lunaria Files 写插件，就是写一个 Android 应用，再让 Lunaria Files 从指定页面打开你的 Activity。例如，文本插件可以接收用户正在看的文件，用自己的界面做分析或转换。

## 安装和使用插件

1. **安装 APK。** 把插件 APK 装到运行 Lunaria Files 的同一台电视。也可以在 Lunaria Files 找到 APK，按菜单键选择「安装」。
2. **添加并启用。** 打开「设置 → 插件 → 添加插件」，选择已安装的插件，再进入详情打开「启用插件」。
3. **打开扩展。** 进入插件支持的页面，从顶栏「扩展」菜单打开它。插件提供设置时，也可从其详情页进入「插件设置」。

删除 Lunaria Files 里的插件登记后，APK 仍可在 Android 中管理。内置的「动画弹幕」可以直接启用，从视频页的「弹幕匹配」联网匹配或导入弹幕文件。

## 写第一个插件

下面的例子可以从主页打开，也可以从文本预览读取文件开头。先用 Android Studio 创建一个独立的 Android 项目，示例包名为 `com.example.lunariaextension`。只需要 Android SDK，`minSdk = 23` 可覆盖 Lunaria Files 支持的系统版本。

### 1. 告诉 Lunaria Files 在哪打开插件

在 `app/src/main/AndroidManifest.xml` 的 `<application>` 里加入下面的 Activity 声明。`android:label` 是插件菜单显示的名字，`lunaria.surfaces` 决定它出现在哪些页面。每个 Activity 都可以独立登记。

<details>
<summary>展开 AndroidManifest.xml 示例</summary>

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

</details>

- `lunaria.surfaces` 至少填写一个页面。可选值是主页 `home`、文本 `text`、音频 `audio`、视频 `video`、图像 `image` 和连接管理 `network`。用逗号分隔。
- 要提供设置页，就加上 `lunaria.settings=true`，并在同一个 Activity 里处理 `surface=settings`。
- 要读当前文件，就加上 `lunaria.readFile=true`，并保留示例中的两个 Intent 过滤器。第一个让 Lunaria Files 找到插件，第二个接收带文件 URI 的启动。只需要页面信息时，保留第一个即可。 [Android Intent 过滤器](https://developer.android.com/guide/components/intents-filters?hl=zh-cn)

### 2. 在 Activity 里接收调用

将下面的代码保存为 `app/src/main/java/com/example/lunariaextension/ExtensionActivity.java`。它显示主页和设置入口收到的上下文，并在后台读取文本预览传来的文件开头。

打开插件时，Lunaria Files 会在 Intent 里传入页面名 `surface`、文件名 `name` 和相对路径 `path`。主页的路径是当前目录，连接管理和插件设置入口的文件名与路径都为空。

文件内容通过 `intent.data` 里的临时只读 URI 提供。用户退出插件后授权会收回，所以请在当前 Activity 中用 `ContentResolver` 读取，并处理 URI 缺失或文件不可读取的情况。SMB 文件可能只能顺序读，建议先用流式读取。本机或 SMB 的相对路径可以显示给用户。 [Android ContentResolver](https://developer.android.com/reference/android/content/ContentResolver#openInputStream(android.net.Uri))

<details>
<summary>展开 ExtensionActivity.java 示例</summary>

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

</details>

处理其它应用发来的请求时，请检查 action、页面值、文件类型和大小。插件自行保存设置，涉及写入、上传或分享时由用户在插件内确认。

### 3. 在电视或模拟器上跑通

1. 构建 Debug APK，用 Android Studio 安装，或执行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。
2. 按前面的步骤添加并启用「文本扩展示例」。从主页顶栏打开它，应显示 `home` 和当前目录。
3. 打开一个 UTF-8 文本，再从预览页顶栏打开它，应显示 `text`、文件名和文本开头。面向 NAS 的插件也用 SMB 文件试一次。
4. 从插件详情打开「插件设置」，应显示 `settings`。停用插件后，检查示例是否已从「扩展」菜单消失。

## 常见问题

- **在「添加插件」里找不到。** 检查 APK 是否在同一个 Android 用户下安装，再核对 Manifest 里的 action、`android:exported="true"` 和 `lunaria.surfaces`。已添加的插件可在插件列表里找到。
- **菜单能打开，但读不到文件。** 从已加载的文件预览打开插件，检查 `lunaria.readFile=true`，再用 `intent.data` 读取。主页和设置入口只传页面信息。
- **升级后显示插件已移除。** 检查包名和 Activity 类名，宿主用它们定位插件。更名后可以移除旧记录，再登记新入口。
- **想在原播放器上绘制叠层。** 第三方 V1 插件从独立 Activity 打开。动画弹幕所用的播放器叠层属于内置插件能力。

精确字段、宿主源码和验收清单见 [Agent 版插件指南](plugin-development-agent.md)。
