package com.github.gbandszxc.lunariafiles.domain

import coil3.decode.DataSource
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SmbFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.cacheKey
import java.io.InputStream

data class ImageModel(
    val source: FileSource,
    val item: FileItem,
) {
    val cacheKey: String = item.cacheKey()

    suspend fun open(): OpenedImage {
        return OpenedImage(
            if (source is SmbFileSource) source.openImageStream(item) else source.openStream(item.handle.path, item.size),
            if (item.handle.sourceKind == SourceKind.Smb) DataSource.NETWORK else DataSource.DISK,
        )
    }
}

data class OpenedImage(val stream: InputStream, val dataSource: DataSource)
