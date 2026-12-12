package com.github.gbandszxc.lunariafiles.domain

import java.nio.ByteBuffer

/** 文件列表只按扩展名路由。真正打开时再用文件头纠正扩展名歧义。 */
internal enum class ImageFormat(val mime: String, vararg val suffixes: String) {
    JPEG("image/jpeg", "jpg", "jpeg", "jpe", "jfif", "jif", "jfi"),
    PNG("image/png", "png"),
    APNG("image/apng", "apng"),
    WEBP("image/webp", "webp"),
    GIF("image/gif", "gif"),
    BMP("image/bmp", "bmp"),
    SVG("image/svg+xml", "svg"),
    HEIF("image/heif", "heif", "heic", "hif"),
    AVIF("image/avif", "avif", "avifs"),
    JXL("image/jxl", "jxl"),
    TIFF("image/tiff", "tiff", "tif"),
    ICO("image/x-icon", "ico");

    val customDecoder get() = when (this) {
        SVG, HEIF, AVIF, JXL, TIFF, ICO -> true
        else -> false
    }

    /** 老系统的 BitmapFactory 可能完全不识别动态 WebP。画布尺寸可直接从头部读取。 */
    fun animationHeader(bytes: ByteArray): ImageHeader? {
        fun byte(i: Int) = bytes[i].toInt() and 255
        fun u16(i: Int) = byte(i) or (byte(i + 1) shl 8)
        fun u24(i: Int) = u16(i) or (byte(i + 2) shl 16)
        return when {
            this == GIF && bytes.size >= 10 -> ImageHeader(u16(6), u16(8), mime)
            this == WEBP && bytes.size >= 30 && bytes.animatedWebP() -> ImageHeader(1 + u24(24), 1 + u24(27), mime)
            this == APNG && bytes.size >= 24 -> ByteBuffer.wrap(bytes).let { ImageHeader(it.getInt(16), it.getInt(20), mime) }
            else -> null
        }?.takeIf { it.width > 0 && it.height > 0 }
    }

    companion object {
        private val bySuffix = entries.flatMap { format -> format.suffixes.map { it to format } }.toMap()
        val extensions = bySuffix.keys

        fun fromName(name: String): ImageFormat? = bySuffix[name.substringAfterLast('.', "").lowercase()]

        fun sniff(prefix: ByteArray, fallback: ImageFormat?): ImageFormat? = when {
            prefix.ascii(0, "\u00ff\u00d8\u00ff") -> JPEG
            prefix.ascii(0, "\u0089PNG\r\n\u001a\n") -> if (prefix.animatedPng()) APNG else PNG
            prefix.ascii(0, "RIFF") && prefix.ascii(8, "WEBP") -> WEBP
            prefix.ascii(0, "GIF8") -> GIF
            prefix.ascii(0, "BM") -> BMP
            prefix.ascii(0, "II*\u0000") || prefix.ascii(0, "MM\u0000*") -> TIFF
            prefix.ascii(0, "\u0000\u0000\u0001\u0000") -> ICO
            prefix.ascii(0, "\u00ff\n") || prefix.ascii(4, "JXL \r\n\u0087\n") -> JXL
            prefix.ascii(4, "ftyp") -> prefix.photoFormat() ?: if (fallback == AVIF) AVIF else HEIF
            prefix.isXml() -> SVG
            else -> fallback
        }
    }
}

// mif1 / msf1 是通用容器标记。跳过次版本字段，仅读取 ftyp 内对齐的兼容品牌。
private fun ByteArray.photoFormat(): ImageFormat? {
    fun brand(offset: Int) = when {
        ascii(offset, "avif") || ascii(offset, "avis") -> ImageFormat.AVIF
        ascii(offset, "hei") || ascii(offset, "hev") -> ImageFormat.HEIF
        else -> null
    }
    val input = ByteBuffer.wrap(this)
    val length = input.int.toLong() and 0xffff_ffffL
    val major = if (length == 1L) 16 else 8
    if (size < major + 4) return null
    val boxSize = if (length == 1L) input.getLong(8) else length
    if (boxSize < major + 8) return null
    brand(major)?.let { return it }
    val end = minOf(boxSize, size.toLong()).toInt()
    for (offset in major + 8..end - 4 step 4) {
        brand(offset)?.let { return it }
    }
    return null
}

private fun ByteArray.isXml(): Boolean {
    var offset = if (ascii(0, "\u00ef\u00bb\u00bf")) 3 else 0
    while (offset < size && this[offset].toInt().toChar().isWhitespace()) offset++
    return ascii(offset, "<")
}

private fun ByteArray.ascii(offset: Int, value: String): Boolean =
    offset >= 0 && size - offset >= value.length &&
        value.indices.all { this[offset + it].toInt() and 255 == value[it].code }

internal fun ByteArray.animatedWebP(): Boolean =
    size >= 21 && ascii(12, "VP8X") && this[20].toInt() and 2 != 0

private fun ByteArray.animatedPng(): Boolean {
    val input = ByteBuffer.wrap(this)
    var offset = 8
    while (offset <= size - 12) {
        if (ascii(offset + 4, "acTL")) return true
        if (ascii(offset + 4, "IDAT")) break
        val length = input.getInt(offset)
        if (length !in 0..(size - offset - 12)) break
        offset += 12 + length
    }
    return false
}
