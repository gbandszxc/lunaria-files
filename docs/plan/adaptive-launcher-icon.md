# Android 自适应启动图标决策记录

## 背景

项目使用一张 `1254 × 1254` 的 PNG 作为启动图标原图，路径为 `docs/raw/icon/raw_icon.png`。原图需要同时支持 Android 6–7 的旧式图标与 Android 8+ 的自适应图标。

自适应图标由前景和背景两层组成，启动器会按设备的圆形、圆角方形等掩膜裁切它。`108dp` 前景画布中，官方保证不会裁切的区域是中央 `66dp` 圆形；完整方图无法同时做到铺满图标且在所有掩膜下保留四个角。

## 方案演进

1. 初版将原图铺满 `108dp` 前景画布。图标主体很大，但设备掩膜裁掉了过多边缘画面。
2. 随后将原图缩至 `46dp`，使完整方图落入 `66dp` 安全圆内。画面虽完整，但留白过大；深色背景 `#101418` 在设备上形成明显黑框。
3. 曾采用 `80dp` 居中的方形原图配合深蓝黑背景 `#06101E → #040D1D`。
4. 品牌视觉升级为新版银扇草 Lunaria 看板娘后，新原图 `docs/raw/icon/raw_icon.png` 自带透明圆角裁切与浅紫细描边；若仍按 `80dp` 放置，透明圆角会略微落入部分启动器的 `72dp` 可视区内形成双重边框，因此将自适应前景调整为 `86dp`，并将背景改为贴合品牌字标与服饰暗部的深暮紫对角渐变。同时脚本也统一生成 5 档密度的 TV Banner（`app_banner.png`）。

## 当前实现

- `mipmap-*/ic_launcher.png`：Android 6–7 的旧式图标，原图铺满，保留原图自带圆角与浅紫描边。
- `drawable-*/ic_launcher_foreground.png`：Android 8+ 自适应前景，透明 `108dp` 画布内放置 `86dp` 原图，使透明四角退至 `72dp` 视口外并完整保留面部、红框眼镜与右侧银扇草发饰。
- `drawable/ic_launcher_background.xml`：`#362466 → #181229` 深暮紫对角渐变，衔接动态视差时露出的边缘。
- `mipmap-anydpi-v26/ic_launcher.xml`：组合上述背景与前景。
- `drawable-*/app_banner.png`：基于 `docs/raw/banner/app_banner.png` 生成 `mdpi`（`160×90`）至 `xxxhdpi`（`640×360`）五档 TV 横幅。

## 后续更换原图

替换 `docs/raw/icon/raw_icon.png` 或 `docs/raw/banner/app_banner.png` 后，在仓库根目录执行：

```powershell
.\scripts\generate-launcher-icons.ps1
.\gradlew.bat assembleDebug
```

脚本要求图标原图为正方形，并会同步生成 `mdpi`、`hdpi`、`xhdpi`、`xxhdpi`、`xxxhdpi` 五组图标与 TV Banner 资源。

## 验证与调参

已通过 `assembleDebug` 构建。应在目标电视或启动器上实际安装确认图标观感。

若主体仍偏小或边缘裁切过多，只调整 `scripts/generate-launcher-icons.ps1` 中的 `$adaptiveForegroundDp` 后重新生成资源和构建。不要低于 `46dp`，否则会重现大面积背景框；不要期望大于 `66dp` 的方图在所有启动器掩膜下完整显示。
