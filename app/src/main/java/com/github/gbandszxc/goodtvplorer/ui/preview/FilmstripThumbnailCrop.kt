package com.github.gbandszxc.goodtvplorer.ui.preview

import android.graphics.Bitmap
import android.graphics.Color
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.abs
import kotlin.math.roundToInt

internal object FilmstripThumbnailCrop : Transformation() {
    override val cacheKey = "FilmstripThumbnailCrop"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val height = input.height
        // shortcut: 识别相机 4:3 缩略图中的 3:2 画面，遇到其他相机的补边格式时再扩展。
        if (abs(width * 3 - height * 4) > 4) return input
        val expected = ((height - width * 2f / 3) / 2).roundToInt()
        if (expected < 2) return input

        val row = IntArray(width)
        val allowed = maxOf(2, expected - 1)..(expected + 1)
        fun borderDepth(edge: Int, step: Int): Int {
            for (depth in 0..allowed.last) {
                input.getPixels(row, 0, width, 0, edge + step * depth, width, 1)
                val nonBlack = row.count { maxOf(Color.red(it), Color.green(it), Color.blue(it)) > 32 }
                if (nonBlack > width / 50) return depth
            }
            return allowed.last + 1
        }

        val top = borderDepth(0, 1)
        if (top !in allowed) return input
        val bottom = borderDepth(height - 1, -1)
        if (bottom !in allowed || abs(top - bottom) > 1) return input
        return Bitmap.createBitmap(input, 0, top, width, height - top - bottom)
    }
}
