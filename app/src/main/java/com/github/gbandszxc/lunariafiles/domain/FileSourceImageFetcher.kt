package com.github.gbandszxc.lunariafiles.domain

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import okio.buffer
import okio.source

class ImageModelKeyer : Keyer<ImageModel> {
    override fun key(data: ImageModel, options: Options): String = data.cacheKey
}

class FileSourceImageFetcher(
    private val data: ImageModel,
    private val options: Options,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val opened = data.open()
        val stream = opened.stream.source().buffer()
        var delegated = false
        try {
            val fallback = ImageFormat.fromName(data.item.name)
            // 只窥视头部。PNG 的 acTL 在首个 IDAT 前，常见相机照片只需前几个字节。
            stream.request(if (fallback == ImageFormat.PNG || fallback == ImageFormat.APNG) 8192L else 32L)
            val prefix = stream.peek().use { it.readByteArray(stream.buffer.size.coerceAtMost(8192)) }
            val format = ImageFormat.sniff(prefix, fallback)
            if (format != null && ExtendedImageDecoder.needsDecoder(format, prefix)) {
                val image = ExtendedImageDecoder.decode(data, stream, format, options)
                return ImageFetchResult(image, isSampled = true, dataSource = opened.dataSource)
            }
            return SourceFetchResult(
                source = ImageSource(stream, options.fileSystem),
                mimeType = format?.mime,
                dataSource = opened.dataSource,
            ).also { delegated = true }
        } finally {
            if (!delegated) stream.close()
        }
    }

    class Factory : Fetcher.Factory<ImageModel> {
        override fun create(data: ImageModel, options: Options, imageLoader: ImageLoader): Fetcher =
            FileSourceImageFetcher(data, options)
    }
}
