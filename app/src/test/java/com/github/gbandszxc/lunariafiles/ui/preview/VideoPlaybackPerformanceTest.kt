package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
class VideoPlaybackPerformanceTest {
    @Test
    fun `VideoTrackBitrates 环形缓存正确估算码率并在回绕及 seek 后保持准确`() {
        val bitrates = VideoTrackBitrates()
        lateinit var emittedTrack: TrackOutput
        val fakeExtractor = object : Extractor {
            override fun sniff(input: ExtractorInput): Boolean = true
            override fun init(output: ExtractorOutput) {
                emittedTrack = output.track(1, C.TRACK_TYPE_VIDEO).apply {
                    format(Format.Builder().setId("v1").build())
                }
            }
            override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = Extractor.RESULT_END_OF_INPUT
            override fun seek(position: Long, timeUs: Long) = Unit
            override fun release() = Unit
        }
        val wrapped = bitrates.observe(ExtractorsFactory { arrayOf(fakeExtractor) }, source = 0).createExtractors().single()
        val noopTrack = object : TrackOutput {
            override fun format(format: Format) = Unit
            override fun sampleData(input: androidx.media3.common.DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int = 0
            override fun sampleData(data: androidx.media3.common.util.ParsableByteArray, length: Int, sampleDataPart: Int) = Unit
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = Unit
        }
        wrapped.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = noopTrack
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        })

        // 窗口 0 (0..2s) 内累计 250_000 字节、跨度 1_000_000us -> 2_000_000 bps。
        emittedTrack.sampleMetadata(100_000L, 0, 100_000, 0, null)
        emittedTrack.sampleMetadata(1_100_000L, 0, 150_000, 0, null)
        assertEquals(2_000_000L, bitrates.estimate(0, C.TRACK_TYPE_VIDEO, "v1", 500L))

        // 推进 64 个窗口（128s，回绕覆盖槽位 0），写入 500_000 字节/1s -> 4_000_000 bps。
        val wrappedWindowUs = 128_000_000L
        emittedTrack.sampleMetadata(wrappedWindowUs + 100_000L, 0, 200_000, 0, null)
        emittedTrack.sampleMetadata(wrappedWindowUs + 1_100_000L, 0, 300_000, 0, null)
        assertEquals(4_000_000L, bitrates.estimate(0, C.TRACK_TYPE_VIDEO, "v1", 128_500L))
        // 旧窗口已被环形覆盖，返回 null 而不返回错误陈旧值。
        assertNull(bitrates.estimate(0, C.TRACK_TYPE_VIDEO, "v1", 500L))

        wrapped.seek(0L, 0L)
        assertNull(bitrates.estimate(0, C.TRACK_TYPE_VIDEO, "v1", 128_500L))
    }

    @Test
    fun `VideoSeekCoordinator 合并连按防抖并支持长按 scrubbing 模式与边界钳制`() = runBlocking {
        var clock = 1_000L
        val backend = FakeSeekBackend(currentPositionMs = 30_000L, durationMs = 100_000L, isSeekable = true)
        val coordinator = VideoSeekCoordinator(backend, this) { clock }

        // 单次点击立即提交，并保留乐观累加起点。
        coordinator.stepSeek(10_000L)
        assertEquals(listOf(40_000L), backend.seeks)
        assertEquals(40_000L, coordinator.activeTargetMs)
        assertEquals(SeekHudState(10_000L, 40_000L, 100_000L), coordinator.hudState)

        // 窗口内快速连按两次不再重复触发 seek，等待防抖后一次提交总偏移 (+30s = 60s)。
        clock += 60L
        coordinator.stepSeek(10_000L)
        clock += 60L
        coordinator.stepSeek(10_000L)
        assertEquals(1, backend.seeks.size)
        assertEquals(60_000L, coordinator.activeTargetMs)
        delay(180L)
        assertEquals(listOf(40_000L, 60_000L), backend.seeks)

        // 长按连发开启 scrubbing 模式、按 200ms 限流预览、松手关闭 scrubbing 并精确提交钳制后的边界位置。
        clock += 500L
        backend.currentPositionMs = 60_000L
        coordinator.stepSeek(30_000L, isLongPress = true)
        assertTrue(backend.isScrubbingActive)
        assertEquals(listOf(90_000L), backend.scrubs)

        clock += 50L
        coordinator.stepSeek(30_000L, isLongPress = true)
        // 未超过 200ms 节流间隔不重复发送 scrub，但目标已钳制到 durationMs (100_000L)。
        assertEquals(1, backend.scrubs.size)
        assertEquals(100_000L, coordinator.activeTargetMs)

        coordinator.finishScrubbingOrKeyHold()
        assertEquals(false, backend.isScrubbingActive)
        assertEquals(100_000L, backend.seeks.last())
        coordinator.reset()
    }

    @Test
    fun `VideoDecoderPreference 优先将 rmvb 交给 mpv 且容器解析失败直接跳过系统软解`() {
        val rmvb = streamingMedia("movie.rmvb")
        val mp4 = streamingMedia("movie.mp4")

        val rmvbOrder = VideoDecoderPreference.HardwareFirst.decoderOrder(rmvb)
        assertEquals(VideoDecoder.Mpv, rmvbOrder.first())

        val mp4Order = VideoDecoderPreference.HardwareFirst.decoderOrder(mp4)
        assertEquals(listOf(VideoDecoder.Hardware, VideoDecoder.SystemSoftware, VideoDecoder.Mpv), mp4Order)

        assertEquals(2, nextDecoderIndexAfterError(mp4Order, 0, isContainerParseError = true))
        assertEquals(1, nextDecoderIndexAfterError(mp4Order, 0, isContainerParseError = false))
        assertEquals(mp4Order.size, nextDecoderIndexAfterError(mp4Order, mp4Order.lastIndex, isContainerParseError = true))
    }

    @Test
    fun `smart playback retries only the broken stage and terminates without reusing a failed video path`() {
        val order = VideoDecoderPreference.Smart.decoderOrder(streamingMedia("movie.mkv"))
        val start = DecoderRoute()
        val audio = requireNotNull(start.next(order, PlaybackFailure.Audio, canRetryAudio = true))
        assertEquals(start.copy(preferFfmpegAudio = true), audio)
        val mpv = requireNotNull(audio.next(order, PlaybackFailure.Audio, canRetryAudio = true))
        assertEquals(VideoDecoder.Mpv, order[mpv.index])
        assertEquals(true, mpv.mpvHardware)
        assertEquals(null, mpv.next(order, PlaybackFailure.Engine))
        assertEquals(mpv, start.next(order, PlaybackFailure.Container))
        assertEquals(mpv.copy(mpvHardware = false), start.next(order, PlaybackFailure.Container, allowMpvHardware = false))
        assertEquals(mpv.copy(mpvHardware = false), start.next(order, PlaybackFailure.NoVideoDecoder))
        assertEquals(null, start.next(order, PlaybackFailure.Source))

        val software = requireNotNull(audio.next(order, PlaybackFailure.Video))
        assertEquals(VideoDecoder.SystemSoftware, order[software.index])
        assertEquals(true, software.preferFfmpegAudio)
        assertEquals(mpv.copy(mpvHardware = false), software.next(order, PlaybackFailure.NoAudioDecoder))
        assertEquals(mpv.copy(mpvHardware = false), start.next(order, PlaybackFailure.Video, videoAlreadySoftware = true))
        assertEquals(null, start.next(order - VideoDecoder.Mpv, PlaybackFailure.Container))
    }

    private fun streamingMedia(name: String): StreamingMedia {
        val source = object : FileSource {
            override val key = "smb:nas"
            override val kind = SourceKind.Smb
            override val title = "NAS"
            override suspend fun list(path: String) = emptyList<FileItem>()
            override suspend fun readRange(path: String, offset: Long, maxBytes: Int) = ByteArray(0)
            override suspend fun openStream(path: String): InputStream = ByteArrayInputStream(ByteArray(0))
            override suspend fun copyTo(path: String, target: File) = Unit
        }
        val item = FileItem(name, FileHandle(source.key, source.kind, name), FileKind.Video, size = 1024L, modifiedAtMillis = null)
        assertNotNull(item.size)
        return StreamingMedia(source, item)
    }

    private class FakeSeekBackend(
        override var currentPositionMs: Long,
        override var durationMs: Long,
        override var isSeekable: Boolean,
    ) : SeekBackend {
        val seeks = mutableListOf<Long>()
        val scrubs = mutableListOf<Long>()
        var isScrubbingActive = false

        override fun seekTo(positionMs: Long) {
            seeks += positionMs
            currentPositionMs = positionMs
        }

        override fun scrubTo(positionMs: Long) {
            scrubs += positionMs
        }

        override fun setScrubbing(enabled: Boolean) {
            isScrubbingActive = enabled
        }
    }
}
