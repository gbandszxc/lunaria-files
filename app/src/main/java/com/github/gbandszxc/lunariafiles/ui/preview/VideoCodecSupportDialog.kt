package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil.DecoderQueryException
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CodecAvailability(val label: String) {
    Supported("可用"), Unavailable("未报告"), Unknown("检测失败"),
}

private data class VideoCodecSupport(val name: String, val hardware: CodecAvailability, val software: CodecAvailability)

@OptIn(UnstableApi::class)
private fun detectVideoCodecSupport(): List<VideoCodecSupport> = listOf(
    "H.264 / AVC" to MimeTypes.VIDEO_H264,
    "H.265 / HEVC" to MimeTypes.VIDEO_H265,
    "Dolby Vision" to MimeTypes.VIDEO_DOLBY_VISION,
    "AV1" to MimeTypes.VIDEO_AV1,
    "VP9" to MimeTypes.VIDEO_VP9,
    "VP8" to MimeTypes.VIDEO_VP8,
    "MPEG-4 Part 2" to MimeTypes.VIDEO_MP4V,
    "MPEG-2" to MimeTypes.VIDEO_MPEG2,
    "VC-1" to MimeTypes.VIDEO_VC1,
).map { (name, mime) ->
    try {
        // 查询与视频播放器相同的非加密解码器和硬解分类。
        val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, false, false)
        VideoCodecSupport(
            name,
            if (codecs.any { it.hardwareAccelerated }) CodecAvailability.Supported else CodecAvailability.Unavailable,
            if (codecs.any { !it.hardwareAccelerated }) CodecAvailability.Supported else CodecAvailability.Unavailable,
        )
    } catch (_: DecoderQueryException) {
        VideoCodecSupport(name, CodecAvailability.Unknown, CodecAvailability.Unknown)
    }
}

@Composable
internal fun VideoCodecSupportDialog(onDismiss: () -> Unit) {
    val closeFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<VideoCodecSupport>?>(null) }
    LaunchedEffect(Unit) {
        results = withContext(Dispatchers.IO) { detectVideoCodecSupport() }
    }

    TvDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = "编码支持",
        icon = TvIcons.Info,
        titleTrailing = if (scroll.maxValue > 0) {
            { Text("按 ↑ ↓ 滚动", color = TvColors.TextSecondary, style = TvType.caption) }
        } else null,
        onPreviewKeyEvent = { event ->
            val direction = when (event.key) {
                Key.DirectionUp -> -1
                Key.DirectionDown -> 1
                else -> 0
            }
            if (direction != 0 && scroll.maxValue > 0) {
                if (event.type == KeyEventType.KeyDown) {
                    scope.launch { scroll.scrollTo(scroll.value + direction * scroll.viewportSize / 4) }
                }
                true
            } else false
        },
        content = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(scroll)) {
                val codecs = results
                if (codecs == null) {
                    Text("正在检测…", color = TvColors.TextSecondary, style = TvType.body)
                } else {
                    CodecSupportRow("视频编码", "系统硬解", "系统软解", header = true)
                    codecs.forEach { CodecSupportRow(it.name, it.hardware.label, it.software.label) }
                    Text(
                        "实际播放还取决于编码规格与设备性能。系统解码不可用时，可回退到内置 mpv 软解。",
                        color = TvColors.TextSecondary,
                        style = TvType.meta,
                        modifier = Modifier.padding(top = TvSpacing.sm),
                    )
                }
            }
        },
        actions = {
            LaunchedEffect(Unit) { closeFocus.requestFocus() }
            TvActionButton(
                icon = TvIcons.ArrowLeft,
                label = "关闭",
                onClick = onDismiss,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.focusRequester(closeFocus),
            )
        },
    )
}

@Composable
private fun CodecSupportRow(name: String, hardware: String, software: String, header: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = TvSpacing.xs)) {
        val style = if (header) TvType.label else TvType.meta
        val color = if (header) TvColors.TextPrimary else TvColors.TextSecondary
        Text(name, Modifier.weight(1.5f), color = color, style = style)
        Text(hardware, Modifier.weight(1f), color = color, style = style)
        Text(software, Modifier.weight(1f), color = color, style = style)
    }
}
