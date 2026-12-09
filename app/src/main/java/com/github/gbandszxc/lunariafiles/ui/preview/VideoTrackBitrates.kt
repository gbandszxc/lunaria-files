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
        private val windowIndices = LongArray(RING_SIZE) { Long.MIN_VALUE }
        private val firstUs = LongArray(RING_SIZE)
        private val lastUs = LongArray(RING_SIZE)
        private val bytes = LongArray(RING_SIZE)

        @Synchronized
        fun add(timeUs: Long, size: Int) {
            if (timeUs < 0 || size <= 0) return
            val index = timeUs / WindowUs
            val slot = (index and RING_MASK).toInt()
            if (windowIndices[slot] != index) {
                windowIndices[slot] = index
                firstUs[slot] = timeUs
                lastUs[slot] = timeUs
                bytes[slot] = size.toLong()
            } else {
                if (timeUs < firstUs[slot]) firstUs[slot] = timeUs
                if (timeUs > lastUs[slot]) lastUs[slot] = timeUs
                bytes[slot] += size.toLong()
            }
        }

        @Synchronized
        fun estimate(index: Long): Long? =
            bitrateAt(index) ?: bitrateAt(index - 1) ?: bitrateAt(index + 1)

        private fun bitrateAt(index: Long): Long? {
            if (index < 0) return null
            val slot = (index and RING_MASK).toInt()
            if (windowIndices[slot] != index) return null
            val span = lastUs[slot] - firstUs[slot]
            return if (span >= 500_000L) bytes[slot] * 8_000_000L / span else null
        }

        @Synchronized
        fun clear() {
            windowIndices.fill(Long.MIN_VALUE)
        }
    }

    private companion object {
        const val RING_SIZE = 64
        const val RING_MASK = 63L
    }
}
