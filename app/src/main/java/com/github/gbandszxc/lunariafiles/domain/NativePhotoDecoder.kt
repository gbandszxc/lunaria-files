package com.github.gbandszxc.lunariafiles.domain

import android.graphics.Bitmap
import android.util.Size
import java.nio.ByteBuffer

/** 先检查原图尺寸和内存预算，再将首帧写入调用方分配的目标位图。 */
internal object NativePhotoDecoder {
    init {
        System.loadLibrary("lunaria_image")
    }

    fun size(input: ByteBuffer, format: ImageFormat): Size? {
        val packed = process(input, format == ImageFormat.JXL, null)
        return if (packed == 0L) null else Size((packed ushr 32).toInt(), packed.toInt())
    }

    fun decode(input: ByteBuffer, format: ImageFormat, target: Bitmap): Boolean =
        process(input, format == ImageFormat.JXL, target) != 0L

    external fun reduce(source: Bitmap, target: Bitmap, opaque: Boolean): Boolean

    private external fun process(input: ByteBuffer, jpegXl: Boolean, bitmap: Bitmap?): Long
}
