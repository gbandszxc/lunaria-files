package com.github.gbandszxc.lunariafiles.ui.preview

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertNull

@OptIn(UnstableApi::class)
class VideoOutputInfoTest {
    @Test
    fun `杜比视界片源保留原始规格而实际解码可能仅有兼容层或已经转为 SDR`() {
        val source = Format.Builder()
            .setWidth(3840).setHeight(2160)
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setColorInfo(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build())
            .build()
        val fallback = MpvDecodedColor(gamma = "bt.1886", pixelFormat = "yuv420p10")
        val label = videoSourceLabel(source, VideoSize(1920, 1080), fallback)
        assertContains(label, "4K")
        assertContains(label, "杜比视界")
        assertContains(dolbyVisionDecoder(MimeTypes.VIDEO_H265).orEmpty(), "兼容层")
        assertNull(dolbyVisionDecoder(null))
        assertContains(fallback.signal.orEmpty(), "SDR")
        val untagged = source.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setColorInfo(null).build()
        val main10 = videoSourceLabel(untagged, VideoSize.UNKNOWN, fallback)
        assertContains(main10, "10-bit")
        assertFalse(main10.contains("HDR"))
    }

    @Test
    fun `同一 eARC 端口可输出 PCM 或直通且路由丢失与音频卸载不能冒充 HDMI 直通`() {
        val direct = AudioRoute(AudioDeviceInfo.TYPE_HDMI_EARC, AudioFormat.ENCODING_DOLBY_TRUEHD, false)
        assertContains(direct.label(), "eARC")
        assertContains(direct.label(), "TrueHD 直通")
        val pcm = direct.copy(encoding = AudioFormat.ENCODING_PCM_16BIT)
        assertNull(pcm.compressedMode)
        assertContains(pcm.label(), "PCM")
        assertFalse(direct.copy(route = null).label().contains("HDMI"))
        assertFalse(direct.copy(offload = true).label().contains("直通"))
    }
}
