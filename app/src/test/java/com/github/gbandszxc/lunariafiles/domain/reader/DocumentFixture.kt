package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import java.io.File
import java.io.InputStream

internal class DocumentFixture(
    private val bytes: ByteArray,
    private val readLimit: Int = Int.MAX_VALUE,
) : FileSource {
    override val key = "smb:test"
    override val kind = SourceKind.Smb
    override val title = "共享书架"
    var read = 0L
    val accesses = mutableListOf<LongRange>()

    override suspend fun list(path: String): List<FileItem> = error("无需枚举目录")
    override suspend fun openStream(path: String): InputStream = error("必须使用范围读取")
    override suspend fun copyTo(path: String, target: File) = error("禁止复制整本书")
    override suspend fun readRange(path: String, offset: Long, maxBytes: Int): ByteArray {
        val size = minOf(maxBytes, readLimit, bytes.size - offset.toInt())
        if (size <= 0) return ByteArray(0)
        read += size
        accesses += offset until offset + size
        return bytes.copyOfRange(offset.toInt(), offset.toInt() + size)
    }

    fun media(name: String, size: Long? = bytes.size.toLong()): StreamingMedia =
        StreamingMedia(this, FileItem(name, FileHandle(key, kind, name), FileKind.Text, size, 0))
}
