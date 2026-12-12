package com.github.gbandszxc.lunariafiles.ui.preview

import android.annotation.SuppressLint
import android.content.res.Resources
import android.net.Uri
import android.util.Log
import android.view.TextureView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.text.CueEncoder
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.SubtitleTranscodingExtractorOutput
import androidx.media3.extractor.ts.AdtsExtractor
import com.github.gbandszxc.lunariafiles.R
import io.github.peerless2012.ass.AssTrack
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.AssHandlerConfig
import io.github.peerless2012.ass.media.type.AssRenderType
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import java.lang.ref.SoftReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

@UnstableApi
internal class AssSubtitles(private val resources: Resources) {
    private val handlerLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AssHandler(AssRenderType.OVERLAY_OPEN_GL, AssHandlerConfig(cacheSize = 32, maxRenderPixels = 1920 * 1080))
    }
    val handler: AssHandler
        get() = handlerLazy.value
    private val embeddedTracks = mutableMapOf<String, AssTrack>()
    val sampleRevision = AtomicInteger()
    @Volatile var onSampleUpdated: (() -> Unit)? = null
    private var loadedSidecar: AssTrack? = null
    private var fontsLoaded = false
    private var released = false

    @Synchronized
    fun embeddedTrack(format: Format): AssTrack? {
        if (released) return null
        val id = format.id ?: return null
        return embeddedTracks[id] ?: loadTrack {
            val header = format.initializationData.getOrNull(1) ?: return@loadTrack null
            val bytes = useMiSansInAss(header.decodeToString()).encodeToByteArray()
            handler.createTrack(Format.Builder().setId("embedded-${embeddedTracks.size}").build()).also {
                it.readBuffer(bytes)
                embeddedTracks[id] = it
            }
        }
    }

    @Synchronized
    fun selectEmbedded(format: Format?, merged: Boolean): AssTrack? {
        val id = format?.takeIf { it.codecs == MimeTypes.TEXT_SSA }?.id ?: return null
        return embeddedTracks[if (merged) id.removePrefix("0:") else id]
    }

    @Synchronized
    fun sidecar(script: String): AssTrack? {
        if (released) return null
        return loadTrack {
            val bytes = useMiSansInAss(script).encodeToByteArray()
            handler.createTrack(Format.Builder().setId("sidecar").build()).also {
                it.readBuffer(bytes)
                loadedSidecar?.release()
                loadedSidecar = it
            }
        }
    }

    private inline fun loadTrack(load: () -> AssTrack?): AssTrack? = try {
        if (!fontsLoaded) {
            AssFontCache.fonts(resources).forEach { (name, bytes) ->
                handler.ass.addFont(name, bytes)
            }
            fontsLoaded = true
        }
        load()
    } catch (error: Exception) {
        Log.w("AssSubtitles", "Cannot load ASS subtitle", error)
        null
    } catch (error: LinkageError) {
        Log.w("AssSubtitles", "Cannot load libass", error)
        null
    }

    @Synchronized
    fun release() {
        released = true
        onSampleUpdated = null
        if (handlerLazy.isInitialized()) {
            handlerLazy.value.release()
        }
        embeddedTracks.clear()
    }
}

internal object AssFontCache {
    private var cached: SoftReference<Map<String, ByteArray>>? = null

    fun warmUp(resources: Resources) {
        fonts(resources)
    }

    @SuppressLint("ResourceType")
    @Synchronized
    fun fonts(resources: Resources): Map<String, ByteArray> {
        cached?.get()?.let { return it }
        val loaded = mapOf(
            "MiSans-Regular.otf" to resources.openRawResource(R.font.misans_regular).use { it.readBytes() },
            "MiSans-Bold.otf" to resources.openRawResource(R.font.misans_bold).use { it.readBytes() },
        )
        cached = SoftReference(loaded)
        return loaded
    }
}

private val assOverride = Regex("""\{[^{}]*\}""")
// 字体名可以带地区后缀，如 "Family (SC)"。只匹配成对括号，保留 \t(...) 的结束符和后续标签。
private val assFontTag = Regex("""\\fn((?:[^\\(){}]|\([^\\(){}]*\))*+)""")

private fun useMiSansInAss(script: String): String {
    var section = ""
    var fontColumn = 1
    val out = StringBuilder(script.length)
    var first = true
    for (line in script.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
            section = trimmed.lowercase()
            fontColumn = 1
        }
        if (section == "[fonts]") continue
        val rewritten = when {
            section == "[v4+ styles]" || section == "[v4 styles]" || section == "[v4++ styles]" -> {
                val key = trimmed.substringBefore(':')
                val values = trimmed.substringAfter(':').split(',')
                if (key.equals("Format", ignoreCase = true)) {
                    fontColumn = values.indexOfFirst { it.trim().equals("Fontname", ignoreCase = true) }
                    line
                } else if (key.equals("Style", ignoreCase = true) && fontColumn in values.indices) {
                    "$key:" + values.mapIndexed { i, value ->
                        if (i == fontColumn) miSansFamily(value) else value
                    }.joinToString(",")
                } else {
                    line
                }
            }
            section == "[events]" && trimmed.startsWith("Dialogue:", ignoreCase = true) -> useMiSansInAssDialogue(line)
            else -> line
        }
        if (!first) out.append('\n') else first = false
        out.append(rewritten)
    }
    return out.toString()
}

private fun miSansFamily(font: String) = if (font.trimStart().startsWith('@')) "@MiSans" else "MiSans"

private fun useMiSansInAssDialogue(dialogue: String): String {
    if ('{' !in dialogue || "\\fn" !in dialogue) return dialogue
    return assOverride.replace(dialogue) { block ->
        assFontTag.replace(block.value) { tag ->
            val family = tag.groupValues[1]
            // 空 \fn 表示恢复当前样式的字体，包括竖排方向。
            if (family.isBlank()) tag.value else "\\fn${miSansFamily(family)}"
        }
    }
}

@UnstableApi
internal fun AssSubtitles.extractorsFactory(): ExtractorsFactory {
    val default = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
    val defaultSubtitles = DefaultSubtitleParserFactory()
    val allButStyledAss = object : SubtitleParser.Factory by defaultSubtitles {
        override fun supportsFormat(format: Format): Boolean =
            format.sampleMimeType != MimeTypes.TEXT_SSA && defaultSubtitles.supportsFormat(format)
    }
    fun wrap(extractors: Array<Extractor>): Array<Extractor> = extractors.mapNotNull { extractor ->
        // 仅主视频和字幕读取器使用此工厂。裸 MP3 / ADTS 不含视频，逐字节同步扫描会延误未知容器回退。
        if (extractor is Mp3Extractor || extractor is AdtsExtractor) return@mapNotNull null
        if (extractor !is MatroskaExtractor) return@mapNotNull extractor
        val matroska = MatroskaExtractor(allButStyledAss)
        object : Extractor by matroska {
            override fun init(output: ExtractorOutput) {
                val fallback = SubtitleTranscodingExtractorOutput(output, defaultSubtitles)
                matroska.init(object : ExtractorOutput by output {
                    override fun track(id: Int, type: Int): TrackOutput {
                        val delegate = output.track(id, type)
                        return if (type == C.TRACK_TYPE_TEXT) {
                            AssTrackOutput(delegate, this@extractorsFactory) { fallback.track(id, type) }
                        } else delegate
                    }
                })
            }
        }
    }.toTypedArray()

    return object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = wrap(default.createExtractors())

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
            val normalizedUri = uri.lastPathSegment?.let { last ->
                val lower = last.lowercase(Locale.ROOT)
                if (lower == last) uri else uri.buildUpon().path("/media/$lower").build()
            } ?: uri
            return wrap(default.createExtractors(normalizedUri, responseHeaders))
        }
    }
}

@UnstableApi
private class AssTrackOutput(
    private val output: TrackOutput,
    private val subtitles: AssSubtitles,
    private val createFallback: () -> TrackOutput,
) : ForwardingTrackOutput(output) {
    private var ass: AssTrack? = null
    private var fallback: TrackOutput = output
    private var sample: String? = null
    private val encoder = CueEncoder()
    private val reusableCueBytes = ParsableByteArray()
    private var lastCueDurationMs = -1L
    private var lastEmptyCue: ByteArray? = null

    override fun format(format: Format) {
        if (format.sampleMimeType != MimeTypes.TEXT_SSA) {
            output.format(format)
            return
        }
        ass = subtitles.embeddedTrack(format)
        if (ass == null) {
            fallback = createFallback()
            fallback.format(format)
        } else {
            output.format(format.buildUpon()
                .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES)
                .setCodecs(MimeTypes.TEXT_SSA)
                .setSelectionFlags(format.selectionFlags or C.SELECTION_FLAG_DEFAULT)
                .setCueReplacementBehavior(Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE)
                .build())
        }
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (ass == null) fallback.sampleData(data, length, sampleDataPart)
        else if (sampleDataPart == TrackOutput.SAMPLE_DATA_PART_MAIN) sample = data.readString(length)
        else data.skipBytes(length)
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        val track = ass
        if (track == null) {
            fallback.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        val raw = sample ?: return
        sample = null
        // Media3 adds an SSA start/end prefix to each Matroska packet before forwarding it here.
        val fields = raw.split(',', limit = 3)
        if (fields.size < 3) return
        val durationMs = assDurationMs(fields[1]) ?: return
        track.readChunk(timeUs / 1000, durationMs, useMiSansInAssDialogue(fields[2]).encodeToByteArray())
        subtitles.sampleRevision.incrementAndGet()
        subtitles.onSampleUpdated?.invoke()
        val emptyCue = if (durationMs == lastCueDurationMs && lastEmptyCue != null) {
            checkNotNull(lastEmptyCue)
        } else {
            encoder.encode(emptyList(), durationMs * 1000).also {
                lastCueDurationMs = durationMs
                lastEmptyCue = it
            }
        }
        reusableCueBytes.reset(emptyCue, emptyCue.size)
        output.sampleData(reusableCueBytes, emptyCue.size)
        output.sampleMetadata(timeUs, flags, emptyCue.size, 0, null)
    }
}

private fun assDurationMs(timecode: String): Long? {
    val parts = timecode.split(':', '.')
    if (parts.size != 4) return null
    val (hours, minutes, seconds, centiseconds) = parts.map { it.toLongOrNull() ?: return null }
    return ((hours * 60 + minutes) * 60 + seconds) * 1000 + centiseconds * 10
}

@Composable
@UnstableApi
internal fun AssSubtitleLayer(
    subtitles: AssSubtitles, track: AssTrack, player: Player, size: VideoSize, mode: VideoScaleMode,
    onView: (android.view.View?) -> Unit,
) {
    val handler = subtitles.handler
    var assChild by remember(handler) { mutableStateOf<android.view.View?>(null) }
    val wakeups = rememberPlayerWakeupChannel(player, handler, track, size)
    DisposableEffect(subtitles, wakeups) {
        subtitles.onSampleUpdated = { wakeups.trySend(Unit) }
        onDispose { subtitles.onSampleUpdated = null }
    }
    LaunchedEffect(handler, track, player, size, wakeups) {
        val render = handler.render ?: return@LaunchedEffect
        if (size.width > 0 && size.height > 0) render.setStorageSize(size.width, size.height)
        render.setTrack(track)
        var lastPosition = -1L
        var lastRevision = -1
        while (true) {
            val (position, isPlaying, surfaceReady) = onPlayerMainThread {
                val child = assChild
                val ready = (child as? TextureView)?.isAvailable ?: (child != null)
                Triple(player.currentPosition, player.isPlaying, ready)
            }
            val revision = subtitles.sampleRevision.get()
            val draw = handler.videoTimeCallback
            if (!surfaceReady) {
                lastPosition = -1L
                lastRevision = -1
            } else if (draw != null && (position != lastPosition || revision != lastRevision)) {
                // Pass >= 1us so AssRenderThread.sizeChangedInternal (which checks != 0L) also redraws at 0ms.
                draw((position * 1000L).coerceAtLeast(1L))
                lastPosition = position
                lastRevision = revision
            }
            if (isPlaying || draw == null || !surfaceReady) {
                withFrameNanos {}
            } else {
                wakeups.receive()
            }
        }
    }
    val density = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val ratio = mode.targetRatio ?: (size.width * size.pixelWidthHeightRatio / size.height).takeIf {
            it.isFinite() && it > 0f
        } ?: (maxWidth / maxHeight)
        val width = when (mode) {
            VideoScaleMode.Stretch -> maxWidth
            VideoScaleMode.Original -> (size.width / density).dp
            VideoScaleMode.Fill -> max(maxWidth.value, maxHeight.value * ratio).dp
            else -> min(maxWidth.value, maxHeight.value * ratio).dp
        }
        val height = if (mode == VideoScaleMode.Stretch) maxHeight else width / ratio
        AndroidView(
            factory = { AssSubtitleView(it, handler) },
            modifier = Modifier.requiredSize(width, height),
            update = {
                val child = it.getChildAt(0)
                assChild = child
                onView(child)
            },
            onRelease = {
                assChild = null
                onView(null)
            },
        )
    }
}
