package com.github.gbandszxc.lunariafiles.ui.preview

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput

private const val WindowUs = 2_000_000L

/** Estimates the selected track's bitrate from compressed samples already read for playback. */
@UnstableApi
internal class VideoTrackBitrates {
    private data class TrackKey(val source: Int, val type: Int, val id: Int)
    private val tracks = mutableMapOf<TrackKey, TrackSamples>()

    @Synchronized
    fun estimate(source: Int, type: Int, formatId: String?, positionMs: Long): Long? {
        val candidates = tracks.filterKeys { it.source == source && it.type == type }.values
        val track = if (formatId != null) candidates.singleOrNull { it.formatId == formatId }
        else candidates.singleOrNull()
        return track?.estimate(positionMs * 1000 / WindowUs)
    }

    @Synchronized
    private fun track(source: Int, type: Int, id: Int): TrackSamples = tracks.getOrPut(TrackKey(source, type, id)) { TrackSamples() }

    fun observe(factory: ExtractorsFactory, source: Int): ExtractorsFactory = object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = wrap(factory.createExtractors())

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            wrap(factory.createExtractors(uri, responseHeaders))

        private fun wrap(extractors: Array<Extractor>): Array<Extractor> = extractors.map { extractor ->
            object : ForwardingExtractor(extractor) {
                private val observed = mutableSetOf<TrackSamples>()

                override fun init(output: ExtractorOutput) {
                    super.init(object : ExtractorOutput by output {
                        override fun track(id: Int, type: Int): TrackOutput {
                            val delegate = output.track(id, type)
                            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_VIDEO) return delegate
                            val samples = track(source, type, id).also { observed += it }
                            return object : ForwardingTrackOutput(delegate) {
                                override fun format(format: Format) {
                                    samples.formatId = format.id
                                    super.format(format)
                                }

                                override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                                    samples.add(timeUs, size)
                                    super.sampleMetadata(timeUs, flags, size, offset, cryptoData)
                                }
                            }
                        }
                    })
                }

                override fun seek(position: Long, timeUs: Long) {
                    observed.forEach(TrackSamples::clear)
                    super.seek(position, timeUs)
                }
            }
        }.toTypedArray()
    }

    private class TrackSamples {
        @Volatile var formatId: String? = null
        private val windows = linkedMapOf<Long, Window>()

        @Synchronized
        fun add(timeUs: Long, size: Int) {
            if (timeUs < 0 || size <= 0) return
            val window = windows.getOrPut(timeUs / WindowUs) { Window(timeUs, timeUs) }
            window.firstUs = minOf(window.firstUs, timeUs)
            window.lastUs = maxOf(window.lastUs, timeUs)
            window.bytes += size
            if (windows.size > 48) windows.remove(windows.keys.first())
        }

        @Synchronized
        fun estimate(index: Long): Long? = windows[index]?.bitrate() ?: windows[index - 1]?.bitrate() ?: windows[index + 1]?.bitrate()

        @Synchronized
        fun clear() = windows.clear()
    }

    private data class Window(var firstUs: Long, var lastUs: Long, var bytes: Long = 0) {
        fun bitrate(): Long? = (lastUs - firstUs).takeIf { it >= 500_000L }?.let { bytes * 8_000_000L / it }
    }
}
