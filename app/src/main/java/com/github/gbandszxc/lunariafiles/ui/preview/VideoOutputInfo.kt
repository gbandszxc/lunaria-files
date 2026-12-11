@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.github.gbandszxc.lunariafiles.ui.preview

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoSize
import androidx.media3.common.util.Util
import java.util.Locale

private fun resolution(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return null
    val prefix = when {
        maxOf(width, height) >= 7680 && minOf(width, height) >= 4320 -> "8K · "
        maxOf(width, height) >= 3840 && minOf(width, height) >= 2160 -> "4K · "
        else -> ""
    }
    return "$prefix$width × $height"
}

internal fun videoSourceLabel(format: Format?, size: VideoSize, mpv: MpvDecodedColor?): String {
    val color = format?.colorInfo
    val signal = when {
        format?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "杜比视界"
        else -> transferLabel(color?.colorTransfer, color?.hdrStaticInfo != null || mpv?.hasContentLightLevel == true)
            ?: mpv?.signal
    }
    val dimensions = format?.let { resolution(it.width, it.height) } ?: resolution(size.width, size.height)
    val depth = (color?.lumaBitdepth?.takeIf { it > 0 } ?: mpv?.bitDepth)?.let { "$it-bit" }
    return listOfNotNull(dimensions, signal ?: "动态范围未标注", depth).joinToString(" · ")
}

internal fun dolbyVisionDecoder(mime: String?): String? = when (mime) {
    MimeTypes.VIDEO_DOLBY_VISION -> "杜比视界"
    MimeTypes.VIDEO_H265 -> "HEVC 兼容层"
    MimeTypes.VIDEO_H264 -> "AVC 兼容层"
    MimeTypes.VIDEO_AV1 -> "AV1 兼容层"
    else -> null
}

private fun transferLabel(transfer: Int?, staticInfo: Boolean): String? = when (transfer) {
    C.COLOR_TRANSFER_ST2084 -> if (staticInfo) "HDR10（PQ）" else "HDR（PQ）"
    C.COLOR_TRANSFER_HLG -> "HDR（HLG）"
    C.COLOR_TRANSFER_SDR, C.COLOR_TRANSFER_SRGB -> "SDR"
    else -> null
}

internal data class MpvDecodedColor(
    val gamma: String? = null,
    val pixelFormat: String? = null,
    val hasContentLightLevel: Boolean = false,
) {
    val signal: String? get() = when (gamma) {
        "pq" -> transferLabel(C.COLOR_TRANSFER_ST2084, hasContentLightLevel)
        "hlg" -> "HDR（HLG）"
        "bt.1886", "srgb", "gamma2.2", "gamma2.4" -> "SDR"
        else -> null
    }
    val bitDepth: Int? get() = when (pixelFormat) {
        "p010", "p010le", "yuv420p10", "yuv420p10le", "yuv422p10", "yuv444p10" -> 10
        "yuv420p", "yuv422p", "yuv444p", "nv12" -> 8
        else -> null
    }
}

internal fun MediaFormat.videoSignal(): String? = runCatching {
    when {
        containsKey(MediaFormat.KEY_HDR10_PLUS_INFO) -> "HDR10+"
        containsKey(MediaFormat.KEY_COLOR_TRANSFER) ->
            transferLabel(getInteger(MediaFormat.KEY_COLOR_TRANSFER), containsKey(MediaFormat.KEY_HDR_STATIC_INFO))
        else -> null
    }
}.getOrNull()

private fun hdmiPort(type: Int?): String? = when (type) {
    AudioDeviceInfo.TYPE_HDMI -> "HDMI"
    AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
    AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI eARC"
    else -> null
}

private fun encodingLabel(encoding: Int): String? = when (encoding) {
    AudioFormat.ENCODING_AC3 -> "AC-3"
    AudioFormat.ENCODING_E_AC3 -> "E-AC-3"
    AudioFormat.ENCODING_E_AC3_JOC -> "E-AC-3 JOC"
    AudioFormat.ENCODING_DOLBY_TRUEHD -> "TrueHD"
    AudioFormat.ENCODING_AC4 -> "AC-4"
    AudioFormat.ENCODING_DTS -> "DTS"
    AudioFormat.ENCODING_DTS_HD -> "DTS-HD"
    AudioFormat.ENCODING_IEC61937 -> "IEC 61937"
    else -> if (Util.isEncodingLinearPcm(encoding)) "PCM" else null
}

internal data class AudioRoute(val route: Int?, val encoding: Int, val offload: Boolean) {
    val compressedMode: String? get() = when {
        Util.isEncodingLinearPcm(encoding) -> null
        offload -> "系统音频卸载"
        else -> "音频直通"
    }

    private val port: String get() = hdmiPort(route) ?: when (route) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "扬声器"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "蓝牙"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "有线耳机"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        null -> "路由未报告"
        else -> "其他设备"
    }

    fun label(): String {
        val mode = when {
            compressedMode == null -> "PCM"
            offload -> "系统卸载"
            else -> (encodingLabel(encoding) ?: "压缩音频") + " 直通"
        }
        return "$port · $mode"
    }
}

internal data class VideoOutputInfo(
    val displayMode: String? = null,
    val higherMode: String? = null,
    val displayHdr: String? = null,
    val hdmi: String? = null,
    val audio: AudioRoute? = null,
    val signal: String? = null,
)

/** 仅在信息面板打开时采样。电视的模式、接收端公布的编码和本次实际路由是三份独立证据。 */
@Suppress("DEPRECATION")
internal fun readVideoOutput(context: Context, display: Display?, stats: VideoPlaybackStats?): VideoOutputInfo {
    val mode = display?.takeIf { it.isValid }?.mode
    val rotated = display?.rotation == Surface.ROTATION_90 || display?.rotation == Surface.ROTATION_270
    fun Display.Mode.dimensions() = if (rotated) resolution(physicalHeight, physicalWidth)
        else resolution(physicalWidth, physicalHeight)
    val modeLabel = mode?.let {
        val hz = String.format(Locale.ROOT, "%.2f", it.refreshRate).trimEnd('0').trimEnd('.')
        it.dimensions()?.let { size -> "$size · $hz Hz" }
    }
    val higherMode = mode?.let { active ->
        display.supportedModes.maxByOrNull { it.physicalWidth * it.physicalHeight }
            ?.takeIf { it.physicalWidth * it.physicalHeight > active.physicalWidth * active.physicalHeight }
            ?.dimensions()
    }
    val hdr = if (mode == null) null else {
        val types = if (Build.VERSION.SDK_INT >= 34) mode.supportedHdrTypes
        else display.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
        types.asList().mapNotNull { type ->
            when (type) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "杜比视界"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                else -> null
            }
        }.joinToString(" / ").ifEmpty { "未报告 HDR 支持" }
    }
    val hdmi = runCatching {
        context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.mapNotNull { device ->
                val port = hdmiPort(device.type) ?: return@mapNotNull null
                val formats = device.encodings.asList().mapNotNull(::encodingLabel).distinct()
                "$port · " + formats.joinToString(" / ").ifEmpty { "编码未报告" }
            }?.distinct()?.joinToString("，")?.ifEmpty { "未检测到 HDMI 音频设备" }
    }.getOrNull()
    return VideoOutputInfo(modeLabel, higherMode, hdr, hdmi, stats?.audioOutput(), stats?.decoderSignal)
}
