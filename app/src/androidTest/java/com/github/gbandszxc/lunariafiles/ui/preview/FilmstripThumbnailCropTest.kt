package com.github.gbandszxc.lunariafiles.ui.preview

import android.graphics.Bitmap
import android.graphics.Color
import coil3.size.Size
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FilmstripThumbnailCropTest {
    @Test
    fun removesCameraPaddingAndRetainsThePhotoEdges() = runBlocking {
        val thumbnail = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        thumbnail.eraseColor(Color.rgb(14, 12, 15))
        val photo = IntArray(160 * 106) { if (it < 160) Color.GREEN else Color.BLUE }
        thumbnail.setPixels(photo, 0, 160, 0, 7, 160, 106)

        val cropped = FilmstripThumbnailCrop.transform(thumbnail, Size.ORIGINAL)

        assertEquals(160, cropped.width)
        assertEquals(106, cropped.height)
        assertEquals(Color.GREEN, cropped.getPixel(80, 0))
        assertEquals(Color.BLUE, cropped.getPixel(80, 105))
    }

    @Test
    fun preservesDarkContentWithoutTwoMatchingBorders() = runBlocking {
        val thumbnail = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        thumbnail.eraseColor(Color.BLACK)
        assertSame(thumbnail, FilmstripThumbnailCrop.transform(thumbnail, Size.ORIGINAL))

        val photo = IntArray(160 * 113) { Color.BLUE }
        thumbnail.setPixels(photo, 0, 160, 0, 7, 160, 113)
        assertSame(thumbnail, FilmstripThumbnailCrop.transform(thumbnail, Size.ORIGINAL))
    }
}
