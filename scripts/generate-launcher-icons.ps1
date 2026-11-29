param(
    [string]$Source = (Join-Path $PSScriptRoot "..\docs\raw\icon\raw_icon.png"),
    [string]$BannerSource = (Join-Path $PSScriptRoot "..\docs\raw\banner\app_banner.png")
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Drawing

if (-not (Test-Path -LiteralPath $Source -PathType Leaf)) {
    throw "找不到图标原图：$Source"
}
if (-not (Test-Path -LiteralPath $BannerSource -PathType Leaf)) {
    throw "找不到横幅原图：$BannerSource"
}

function Save-ScaledImage(
    [System.Drawing.Image]$Image,
    [string]$Destination,
    [int]$CanvasWidth,
    [int]$CanvasHeight,
    [int]$DrawWidth = $CanvasWidth,
    [int]$DrawHeight = $CanvasHeight
) {
    $bitmap = [System.Drawing.Bitmap]::new($CanvasWidth, $CanvasHeight)
    try {
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try {
            $graphics.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
            $graphics.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
            $graphics.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
            $graphics.Clear([System.Drawing.Color]::Transparent)
            $offsetX = ($CanvasWidth - $DrawWidth) / 2
            $offsetY = ($CanvasHeight - $DrawHeight) / 2
            $graphics.DrawImage($Image, $offsetX, $offsetY, $DrawWidth, $DrawHeight)
            $bitmap.Save($Destination, [System.Drawing.Imaging.ImageFormat]::Png)
        } finally {
            $graphics.Dispose()
        }
    } finally {
        $bitmap.Dispose()
    }
}

$root = Join-Path $PSScriptRoot "..\app\src\main\res"
$adaptiveForegroundDp = 86
$densities = @{
    mdpi = @(48, 108, 160, 90)
    hdpi = @(72, 162, 240, 135)
    xhdpi = @(96, 216, 320, 180)
    xxhdpi = @(144, 324, 480, 270)
    xxxhdpi = @(192, 432, 640, 360)
}

$image = [System.Drawing.Image]::FromFile((Resolve-Path -LiteralPath $Source))
try {
    if ($image.Width -ne $image.Height) {
        throw "启动图标原图必须为正方形，当前尺寸为 $($image.Width)x$($image.Height)。"
    }

    foreach ($density in $densities.GetEnumerator()) {
        $mipmap = Join-Path $root "mipmap-$($density.Key)"
        $drawable = Join-Path $root "drawable-$($density.Key)"
        New-Item -ItemType Directory -Force $mipmap, $drawable | Out-Null
        Save-ScaledImage $image (Join-Path $mipmap "ic_launcher.png") $density.Value[0] $density.Value[0]
        $foregroundSize = [math]::Round($density.Value[1] * $adaptiveForegroundDp / 108)
        Save-ScaledImage $image (Join-Path $drawable "ic_launcher_foreground.png") $density.Value[1] $density.Value[1] $foregroundSize $foregroundSize
    }
} finally {
    $image.Dispose()
}

$banner = [System.Drawing.Image]::FromFile((Resolve-Path -LiteralPath $BannerSource))
try {
    foreach ($density in $densities.GetEnumerator()) {
        $drawable = Join-Path $root "drawable-$($density.Key)"
        New-Item -ItemType Directory -Force $drawable | Out-Null
        Save-ScaledImage $banner (Join-Path $drawable "app_banner.png") $density.Value[2] $density.Value[3]
    }
} finally {
    $banner.Dispose()
}
