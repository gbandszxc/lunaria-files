package com.github.gbandszxc.lunariafiles.domain

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

class ImageFormatTest {
    @Test
    fun heifBrandsOverrideExtensionsOnlyInsideTheDeclaredFileTypeBox() {
        val bytes = ByteBuffer.allocate(32)
            .putInt(24).put("ftypmif1".encodeToByteArray())
            .putInt(0).put("miafavis".encodeToByteArray())
            .putInt(8).put("mdat".encodeToByteArray())
            .array()
        assertEquals(ImageFormat.AVIF, ImageFormat.sniff(bytes, ImageFormat.HEIF))
        assertEquals(ImageFormat.HEIF, ImageFormat.sniff(bytes.copyOf(23), ImageFormat.HEIF))

        // 次版本和 ftyp 之后的字节即使恰好为 AVIF 标记，也不代表图像编码。
        ByteBuffer.wrap(bytes).putInt(0, 20)
        "avif".encodeToByteArray().copyInto(bytes, destinationOffset = 12)
        assertEquals(ImageFormat.HEIF, ImageFormat.sniff(bytes, ImageFormat.HEIF))
        val extended = ByteBuffer.allocate(28)
            .putInt(1).put("ftyp".encodeToByteArray()).putLong(28)
            .put("msf1".encodeToByteArray()).putInt(0).put("heic".encodeToByteArray())
            .array()
        assertEquals(ImageFormat.HEIF, ImageFormat.sniff(extended, ImageFormat.AVIF))
    }
}
