package com.github.gbandszxc.lunariafiles.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Lucide 风格图标集（24x24 viewport，stroke 2，round cap/join）。
 *
 * 颜色统一使用 [Color.Black] 占位，实际颜色由 `Icon(tint = ...)` 覆盖，
 * 因此同一 [ImageVector] 可在任意色调下复用。图标在 [TvIcons] 首次访问时构建一次，
 * 之后是稳定的不可变实例，不会在重组中重建。
 */
private class TvIconPath(val data: String, val filled: Boolean = false)

private fun stroke(data: String) = TvIconPath(data)

private fun filled(data: String) = TvIconPath(data, filled = true)

/**
 * 等价于 Compose 新版 `Builder.path(pathData: String, ...)` 重载：
 * 当前依赖的 Compose 版本只提供 `addPath(List<PathNode>)`，
 * 因此先用 [addPathNodes] 解析 SVG 路径字符串。
 */
private fun ImageVector.Builder.addStrokePath(data: String) {
    addPath(
        pathData = addPathNodes(data),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
}

private fun ImageVector.Builder.addFilledPath(data: String) {
    addPath(
        pathData = addPathNodes(data),
        fill = SolidColor(Color.Black),
    )
}

private fun tvIcon(name: String, vararg paths: TvIconPath): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
    paths.forEach { path ->
        if (path.filled) {
            builder.addFilledPath(path.data)
        } else {
            builder.addStrokePath(path.data)
        }
    }
    return builder.build()
}

object TvIcons {
    val Danmaku: ImageVector by lazy {
        tvIcon("Danmaku", stroke("M4 4h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1h-8l-5 3v-3H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z"),
            stroke("M6 8h5M14 8h4M9 13h8"))
    }
    // ---- 播放控制 ----

    val Play: ImageVector by lazy {
        tvIcon("TvIcon.Play", filled("M6 3l14 9-14 9V3z"))
    }

    val Pause: ImageVector by lazy {
        tvIcon(
            "TvIcon.Pause",
            filled(
                "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z" +
                    "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z",
            ),
        )
    }

    val SkipBack: ImageVector by lazy {
        tvIcon(
            "TvIcon.SkipBack",
            filled("M19 20 9 12l10-8v16z"),
            stroke("M5 19V5"),
        )
    }

    val SkipForward: ImageVector by lazy {
        tvIcon(
            "TvIcon.SkipForward",
            filled("M5 4l10 8-10 8V4z"),
            stroke("M19 5v14"),
        )
    }

    val Stop: ImageVector by lazy {
        tvIcon("TvIcon.Stop", filled("M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z"))
    }

    private const val HeartShape =
        "M12 21 4.1 13.2A5.9 5.9 0 0 1 12 4.5a5.9 5.9 0 0 1 7.9 8.7Z"

    val Heart: ImageVector by lazy { tvIcon("TvIcon.Heart", stroke(HeartShape)) }
    val HeartFilled: ImageVector by lazy { tvIcon("TvIcon.HeartFilled", filled(HeartShape)) }

    private const val Crescent = "M21 13a9 9 0 1 1-10-10 8 8 0 0 0 10 10Z"

    val Sleep: ImageVector by lazy { tvIcon("TvIcon.Sleep", stroke(Crescent)) }
    val SleepActive: ImageVector by lazy { tvIcon("TvIcon.SleepActive", filled(Crescent)) }

    val Lyrics: ImageVector by lazy {
        tvIcon(
            "TvIcon.Lyrics",
            stroke("M8 3H4a1 1 0 0 0-1 1v4m13-5h4a1 1 0 0 1 1 1v4M3 16v4a1 1 0 0 0 1 1h4m13-5v4a1 1 0 0 1-1 1h-4"),
            stroke("M7 10h10M9 14h6"),
        )
    }

    val AudioLibrary: ImageVector by lazy {
        tvIcon(
            "TvIcon.AudioLibrary",
            stroke("M3 5h12M3 10h8M3 15h5M18 17V7l3 2M18 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z"),
        )
    }

    val ReturnToFiles: ImageVector by lazy {
        tvIcon(
            "TvIcon.ReturnToFiles",
            stroke("M2 6a2 2 0 0 1 2-2h5l3 3h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2Z"),
            stroke("M16 13h-8m3-3-3 3 3 3"),
        )
    }

    val Locate: ImageVector by lazy {
        tvIcon(
            "TvIcon.Locate",
            stroke("M20 12a8 8 0 1 1-16 0 8 8 0 1 1 16 0ZM12 2v4m0 12v4M2 12h4m12 0h4"),
            filled("M14 12a2 2 0 1 1-4 0 2 2 0 1 1 4 0Z"),
        )
    }

    val Rewind: ImageVector by lazy {
        tvIcon(
            "TvIcon.Rewind",
            filled("M11 19 2 12l9-7v14z"),
            filled("M22 19 13 12l9-7v14z"),
        )
    }

    val FastForward: ImageVector by lazy {
        tvIcon(
            "TvIcon.FastForward",
            filled("M13 19 22 12l-9-7v14z"),
            filled("M2 19 11 12l-9-7v14z"),
        )
    }

    val RotateCcw: ImageVector by lazy {
        tvIcon(
            "TvIcon.RotateCcw",
            stroke("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"),
            stroke("M3 3v5h5"),
        )
    }

    val Rewind10: ImageVector get() = Rewind
    val Forward10: ImageVector get() = FastForward

    val Timer: ImageVector by lazy {
        tvIcon(
            "TvIcon.Timer",
            stroke("M10 2h4"),
            stroke("M12 14l3-3"),
            stroke("M12 6a8 8 0 1 0 0 16 8 8 0 0 0 0-16z"),
        )
    }

    val Gauge: ImageVector by lazy {
        tvIcon(
            "TvIcon.Gauge",
            stroke("M12 14l4-4"),
            stroke("M3.34 19a10 10 0 1 1 17.32 0"),
        )
    }

    val AspectRatio: ImageVector by lazy {
        tvIcon(
            "TvIcon.AspectRatio",
            stroke("M4 6h16a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z"),
        )
    }

    val Expand: ImageVector by lazy {
        tvIcon(
            "TvIcon.Expand",
            stroke("M8 3H5a2 2 0 0 0-2 2v3"),
            stroke("M21 8V5a2 2 0 0 0-2-2h-3"),
            stroke("M3 16v3a2 2 0 0 0 2 2h3"),
            stroke("M16 21h3a2 2 0 0 0 2-2v-3"),
        )
    }

    // ---- 导航与方向 ----

    val History: ImageVector by lazy {
        tvIcon(
            "TvIcon.History",
            stroke("M3 12a9 9 0 1 0 2.64-6.36L3 8"),
            stroke("M3 3v5h5M12 7v5l4 2"),
        )
    }

    val ArrowLeft: ImageVector by lazy {
        tvIcon(
            "TvIcon.ArrowLeft",
            stroke("M12 19l-7-7 7-7"),
            stroke("M19 12H5"),
        )
    }

    val ChevronLeft: ImageVector by lazy {
        tvIcon("TvIcon.ChevronLeft", stroke("m15 18-6-6 6-6"))
    }

    val ChevronRight: ImageVector by lazy {
        tvIcon("TvIcon.ChevronRight", stroke("m9 18 6-6-6-6"))
    }

    val ChevronUp: ImageVector by lazy {
        tvIcon("TvIcon.ChevronUp", stroke("m18 15-6-6-6 6"))
    }

    val ChevronDown: ImageVector by lazy {
        tvIcon("TvIcon.ChevronDown", stroke("m6 9 6 6 6-6"))
    }

    val ArrowUpToLine: ImageVector by lazy {
        tvIcon(
            "TvIcon.ArrowUpToLine",
            stroke("M5 3h14"),
            stroke("m18 13-6-6-6 6"),
            stroke("M12 7v14"),
        )
    }

    // ---- 搜索与排序 ----

    val Search: ImageVector by lazy {
        tvIcon(
            "TvIcon.Search",
            stroke("M11 3a8 8 0 1 0 0 16 8 8 0 0 0 0-16z"),
            stroke("m21 21-4.3-4.3"),
        )
    }

    val ArrowLeftRight: ImageVector by lazy {
        tvIcon("TvIcon.ArrowLeftRight", stroke("M3 12h18M8 7l-5 5 5 5M16 7l5 5-5 5"))
    }

    val ArrowUpDown: ImageVector by lazy {
        tvIcon(
            "TvIcon.ArrowUpDown",
            stroke("m21 16-4 4-4-4"),
            stroke("M17 20V4"),
            stroke("m3 8 4-4 4 4"),
            stroke("M7 4v16"),
        )
    }

    // ---- 编辑与刷新 ----

    val Pencil: ImageVector by lazy {
        tvIcon(
            "TvIcon.Pencil",
            stroke("M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z"),
            stroke("m15 5 4 4"),
        )
    }

    val RefreshCw: ImageVector by lazy {
        tvIcon(
            "TvIcon.RefreshCw",
            stroke("M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"),
            stroke("M21 3v5h-5"),
            stroke("M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"),
            stroke("M8 16H3v5"),
        )
    }

    // ---- 文件与媒体类型 ----

    val Folder: ImageVector by lazy {
        tvIcon(
            "TvIcon.Folder",
            stroke(
                "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z",
            ),
        )
    }

    val Image: ImageVector by lazy {
        tvIcon(
            "TvIcon.Image",
            stroke("M4 3h16a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z"),
            stroke("M9 9a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"),
            stroke("m21 15-3.09-3.09a2 2 0 0 0-2.82 0L6 21"),
        )
    }

    val SinglePage: ImageVector by lazy {
        tvIcon("TvIcon.SinglePage", stroke("M7 3h10a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z"))
    }

    val DoublePage: ImageVector by lazy {
        tvIcon("TvIcon.DoublePage", stroke("M12 5Q7 3 2 5v15q5-2 10 0 5-2 10 0V5Q17 3 12 5v15"))
    }

    val ReadFromLeft: ImageVector by lazy {
        tvIcon("TvIcon.ReadFromLeft", stroke("M3 5v14M7 12h14m-5-5 5 5-5 5"))
    }

    val ReadFromRight: ImageVector by lazy {
        tvIcon("TvIcon.ReadFromRight", stroke("M21 5v14M17 12H3m5-5-5 5 5 5"))
    }

    val PagePair: ImageVector by lazy {
        tvIcon("TvIcon.PagePair", stroke("M3 5h6v14H3zM15 5h6v14h-6zM7 12h10"))
    }

    val FileText: ImageVector by lazy {
        tvIcon(
            "TvIcon.FileText",
            stroke("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z"),
            stroke("M14 2v4a2 2 0 0 0 2 2h4"),
            stroke("M10 9H8"),
            stroke("M16 13H8"),
            stroke("M16 17H8"),
        )
    }

    val File: ImageVector by lazy {
        tvIcon(
            "TvIcon.File",
            stroke("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z"),
            stroke("M14 2v4a2 2 0 0 0 2 2h4"),
        )
    }

    val Music: ImageVector by lazy {
        tvIcon(
            "TvIcon.Music",
            stroke("M9 18V5l12-2v13"),
            stroke("M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"),
            stroke("M21 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"),
        )
    }

    val Disc: ImageVector by lazy {
        tvIcon(
            "TvIcon.Disc",
            stroke("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z"),
            stroke("M12 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"),
        )
    }

    val Film: ImageVector by lazy {
        tvIcon(
            "TvIcon.Film",
            stroke("M2 6h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z"),
            stroke("m16 13 5.223 3.482a.5.5 0 0 0 .777-.416V7.87a.5.5 0 0 0-.752-.432L16 10.5"),
        )
    }

    // ---- 视图切换 ----

    val Grid: ImageVector by lazy {
        tvIcon(
            "TvIcon.Grid",
            stroke("M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z"),
            stroke("M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z"),
            stroke("M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z"),
            stroke("M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z"),
        )
    }

    val List: ImageVector by lazy {
        tvIcon(
            "TvIcon.List",
            stroke("M8 6h13"),
            stroke("M8 12h13"),
            stroke("M8 18h13"),
            stroke("M3 6h.01"),
            stroke("M3 12h.01"),
            stroke("M3 18h.01"),
        )
    }

    val Link: ImageVector by lazy {
        tvIcon(
            "TvIcon.Link",
            stroke("M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71"),
            stroke("M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"),
        )
    }

    // ---- 系统与存储 ----

    val Settings: ImageVector by lazy {
        tvIcon(
            "TvIcon.Settings",
            stroke(
                "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08" +
                    "a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51" +
                    "a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08" +
                    "a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18" +
                    "a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39" +
                    "a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09" +
                    "a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25" +
                    "a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
            ),
            stroke("M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"),
        )
    }

    val HardDrive: ImageVector by lazy {
        tvIcon(
            "TvIcon.HardDrive",
            stroke("M22 12H2"),
            stroke(
                "M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89" +
                    "A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z",
            ),
            stroke("M6 16h.01"),
            stroke("M10 16h.01"),
        )
    }

    val Server: ImageVector by lazy {
        tvIcon(
            "TvIcon.Server",
            stroke("M4 2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z"),
            stroke("M4 14h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2z"),
            stroke("M6 6h.01"),
            stroke("M6 18h.01"),
        )
    }

    val Monitor: ImageVector by lazy {
        tvIcon(
            "TvIcon.Monitor",
            stroke("M4 3h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z"),
            stroke("M8 21h8"),
            stroke("M12 17v4"),
        )
    }

    val Database: ImageVector by lazy {
        tvIcon(
            "TvIcon.Database",
            stroke("M12 2a9 3 0 1 0 0 6 9 3 0 0 0 0-6z"),
            stroke("M3 5v14a9 3 0 0 0 18 0V5"),
            stroke("M3 12a9 3 0 0 0 18 0"),
        )
    }

    val FolderUp: ImageVector by lazy {
        tvIcon(
            "TvIcon.FolderUp",
            stroke(
                "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z",
            ),
            stroke("M12 10v6"),
            stroke("m9 13 3-3 3 3"),
        )
    }

    val FolderPlus: ImageVector by lazy {
        tvIcon(
            "TvIcon.FolderPlus",
            stroke(
                "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z",
            ),
            stroke("M12 10v6"),
            stroke("M9 13h6"),
        )
    }

    // ---- 通用动作 ----

    val Plus: ImageVector by lazy {
        tvIcon(
            "TvIcon.Plus",
            stroke("M5 12h14"),
            stroke("M12 5v14"),
        )
    }

    val Minus: ImageVector by lazy {
        tvIcon("TvIcon.Minus", stroke("M5 12h14"))
    }

    val Trash2: ImageVector by lazy {
        tvIcon(
            "TvIcon.Trash2",
            stroke("M3 6h18"),
            stroke("M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6"),
            stroke("M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"),
            stroke("M10 11v6"),
            stroke("M14 11v6"),
        )
    }

    val Check: ImageVector by lazy {
        tvIcon("TvIcon.Check", stroke("M20 6 9 17l-5-5"))
    }

    val Clipboard: ImageVector by lazy {
        tvIcon("TvIcon.Clipboard", stroke("M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2"),
            stroke("M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1Z"))
    }

    val Scissors: ImageVector by lazy {
        tvIcon("TvIcon.Scissors", stroke("M6 6m-3 0a3 3 0 1 0 6 0a3 3 0 1 0-6 0"),
            stroke("M6 18m-3 0a3 3 0 1 0 6 0a3 3 0 1 0-6 0"), stroke("M8 8l12 12M14 14l6-6M8 16l4-4"))
    }

    val Copy: ImageVector by lazy {
        tvIcon("TvIcon.Copy", stroke("M8 8h12a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2ZM16 8V4a2 2 0 0 0-2-2H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h4"))
    }

    val Archive: ImageVector by lazy {
        tvIcon("TvIcon.Archive", stroke("M4 3h16a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z"),
            stroke("M4 10v9a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-9M10 14h4"))
    }

    val X: ImageVector by lazy {
        tvIcon(
            "TvIcon.X",
            stroke("M18 6 6 18"),
            stroke("m6 6 12 12"),
        )
    }

    val Save: ImageVector by lazy {
        tvIcon(
            "TvIcon.Save",
            stroke(
                "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5" +
                    "a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
            ),
            stroke("M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7"),
            stroke("M7 3v4a1 1 0 0 0 1 1h7"),
        )
    }

    val Info: ImageVector by lazy {
        tvIcon(
            "TvIcon.Info",
            stroke("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z"),
            stroke("M12 16v-4"),
            stroke("M12 8h.01"),
        )
    }

    val Github: ImageVector by lazy {
        tvIcon(
            "TvIcon.Github",
            stroke(
                "M15 22v-4a4.8 4.8 0 0 0-1-3.5c3 0 6-2 6-5.5.08-1.25-.27-2.48-1-3.5" +
                    ".28-1.15.28-2.35 0-3.5 0 0-1 0-3 1.5-2.64-.5-5.36-.5-8 0C6 2 5 2 5 2" +
                    "c-.3 1.15-.3 2.35 0 3.5A5.403 5.403 0 0 0 4 9c0 3.5 3 5.5 6 5.5" +
                    "-.39.49-.68 1.05-.85 1.65-.17.6-.22 1.23-.15 1.85v4",
            ),
            stroke("M9 18c-4.51 2-5-2-7-2"),
        )
    }

    val WrapText: ImageVector by lazy {
        tvIcon(
            "TvIcon.WrapText",
            stroke("M3 6h18"),
            stroke("M3 12h15a3 3 0 1 1 0 6h-4"),
            stroke("m16 16-2 2 2 2"),
            stroke("M3 18h7"),
        )
    }

    val RepeatOff: ImageVector by lazy {
        tvIcon(
            "TvIcon.RepeatOff",
            stroke("M3 3l18 18"),
            stroke("m17 2 4 4-4 4M10 6h11M3 11v-1a4 4 0 0 1 1-2.65"),
            stroke("m7 22-4-4 4-4M3 18h11M21 13v1a4 4 0 0 1-1 2.65"),
        )
    }

    val ListPlay: ImageVector by lazy {
        tvIcon(
            "TvIcon.ListPlay",
            stroke("M3 5h18M3 12h8M3 19h8"),
            filled("M15 10l8 5.5-8 5.5z"),
        )
    }

    val Repeat: ImageVector by lazy {
        tvIcon(
            "TvIcon.Repeat",
            stroke("m17 2 4 4-4 4"),
            stroke("M3 11v-1a4 4 0 0 1 4-4h14"),
            stroke("m7 22-4-4 4-4"),
            stroke("M21 13v1a4 4 0 0 1-4 4H3"),
        )
    }

    val RepeatOne: ImageVector by lazy {
        tvIcon(
            "TvIcon.RepeatOne",
            stroke("m17 2 4 4-4 4"),
            stroke("M3 11v-1a4 4 0 0 1 4-4h14"),
            stroke("m7 22-4-4 4-4"),
            stroke("M21 13v1a4 4 0 0 1-4 4H3"),
            stroke("M11 10h1v4"),
        )
    }

    val Shuffle: ImageVector by lazy {
        tvIcon(
            "TvIcon.Shuffle",
            stroke("m18 14 4 4-4 4"),
            stroke("m18 2 4 4-4 4"),
            stroke("M2 18h1.973a4 4 0 0 0 3.3-1.7l5.454-8.6a4 4 0 0 1 3.3-1.7H22"),
            stroke("M2 6h1.972a4 4 0 0 1 3.6 2.2"),
            stroke("M22 18h-6.041a4 4 0 0 1-3.3-1.8l-.359-.45"),
        )
    }

    val AlertTriangle: ImageVector by lazy {
        tvIcon(
            "TvIcon.AlertTriangle",
            stroke("m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3z"),
            stroke("M12 9v4"),
            stroke("M12 17h.01"),
        )
    }

    val Eye: ImageVector by lazy {
        tvIcon(
            "TvIcon.Eye",
            stroke("M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7z"),
            stroke("M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"),
        )
    }

    val Camera: ImageVector by lazy {
        tvIcon(
            "TvIcon.Camera",
            stroke("M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z"),
            stroke("M12 10a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"),
        )
    }

    val Keyboard: ImageVector by lazy {
        tvIcon(
            "TvIcon.Keyboard",
            stroke("M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z"),
            stroke("M6 8h.01"),
            stroke("M10 8h.01"),
            stroke("M14 8h.01"),
            stroke("M18 8h.01"),
            stroke("M8 12h.01"),
            stroke("M12 12h.01"),
            stroke("M16 12h.01"),
            stroke("M7 16h10"),
        )
    }

    // ---- 网页浏览器与协作 ----

    val Globe: ImageVector by lazy {
        tvIcon(
            "TvIcon.Globe",
            stroke("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z"),
            stroke("M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20"),
            stroke("M2 12h20"),
        )
    }

    val ArrowRight: ImageVector by lazy {
        tvIcon(
            "TvIcon.ArrowRight",
            stroke("M5 12h14"),
            stroke("m12 5 7 7-7 7"),
        )
    }

    val Home: ImageVector by lazy {
        tvIcon(
            "TvIcon.Home",
            stroke("M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8"),
            stroke("M3 10a2 2 0 0 1 .709-1.528l7-5.999a2 2 0 0 1 2.582 0l7 5.999A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
        )
    }

    val MousePointer: ImageVector by lazy {
        tvIcon(
            "TvIcon.MousePointer",
            stroke("M3 3l7.07 16.97 2.51-7.39 7.39-2.51L3 3z"),
            stroke("M13 13l6 6"),
        )
    }

    val Compass: ImageVector by lazy {
        tvIcon(
            "TvIcon.Compass",
            stroke("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z"),
            stroke("m16.24 7.76-2.12 6.36-6.36 2.12 2.12-6.36 6.36-2.12z"),
        )
    }

    val QrCode: ImageVector by lazy {
        tvIcon(
            "TvIcon.QrCode",
            stroke("M3 3h5v5H3zM16 3h5v5h-5zM3 16h5v5H3z"),
            stroke("M21 16h-3a2 2 0 0 0-2 2v3"),
            stroke("M21 21v.01M12 7v3a2 2 0 0 1-2 2H7M3 12h.01M12 3h.01M12 16v.01M16 12h1M21 12v.01M12 21v-1"),
        )
    }

    val Shield: ImageVector by lazy {
        tvIcon(
            "TvIcon.Shield",
            stroke("M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z"),
        )
    }

    val Download: ImageVector by lazy {
        tvIcon(
            "TvIcon.Download",
            stroke("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"),
            stroke("M7 10l5 5 5-5"),
            stroke("M12 15V3"),
        )
    }

    private const val BookmarkShape = "M19 21l-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z"
    val Bookmark: ImageVector by lazy { tvIcon("TvIcon.Bookmark", stroke(BookmarkShape)) }
    val BookmarkFilled: ImageVector by lazy { tvIcon("TvIcon.BookmarkFilled", filled(BookmarkShape)) }

    val Layers: ImageVector by lazy {
        tvIcon(
            "TvIcon.Layers",
            stroke("M12 2 2 7l10 5 10-5-10-5z"),
            stroke("M2 17l10 5 10-5"),
            stroke("M2 12l10 5 10-5"),
        )
    }

    val BookOpen: ImageVector by lazy {
        tvIcon(
            "TvIcon.BookOpen",
            stroke("M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z"),
            stroke("M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z"),
        )
    }

    val Smartphone: ImageVector by lazy {
        tvIcon(
            "TvIcon.Smartphone",
            stroke("M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z"),
            stroke("M12 18h.01"),
        )
    }

    val ZoomIn: ImageVector by lazy {
        tvIcon(
            "TvIcon.ZoomIn",
            stroke("M11 3a8 8 0 1 0 0 16 8 8 0 0 0 0-16z"),
            stroke("m21 21-4.3-4.3"),
            stroke("M11 8v6"),
            stroke("M8 11h6"),
        )
    }

    val ZoomOut: ImageVector by lazy {
        tvIcon(
            "TvIcon.ZoomOut",
            stroke("M11 3a8 8 0 1 0 0 16 8 8 0 0 0 0-16z"),
            stroke("m21 21-4.3-4.3"),
            stroke("M8 11h6"),
        )
    }

    val ExternalLink: ImageVector by lazy {
        tvIcon(
            "TvIcon.ExternalLink",
            stroke("M15 3h6v6"),
            stroke("M10 14 21 3"),
            stroke("M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"),
        )
    }

    val Blocks: ImageVector by lazy {
        tvIcon(
            "TvIcon.Blocks",
            stroke("M10 22V7a1 1 0 0 0-1-1H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5a1 1 0 0 0-1-1H2"),
            stroke("M15 2h6a1 1 0 0 1 1 1v6a1 1 0 0 1-1 1h-6a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z"),
        )
    }

    val MoreHorizontal: ImageVector by lazy {
        tvIcon(
            "TvIcon.MoreHorizontal",
            filled("M5 12m-1.5 0a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0"),
            filled("M12 12m-1.5 0a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0"),
            filled("M19 12m-1.5 0a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0"),
        )
    }

    val Pin: ImageVector by lazy {
        tvIcon(
            "TvIcon.Pin",
            stroke("M12 17v5"),
            stroke("M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z"),
        )
    }
}
