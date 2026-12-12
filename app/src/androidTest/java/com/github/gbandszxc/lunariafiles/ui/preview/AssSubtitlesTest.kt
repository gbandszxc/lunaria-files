package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.peerless2012.ass.AssTexType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class AssSubtitlesTest {
    @Test
    fun keepsDifferentStyleSizesAndInlineSizeAnimationWhenReplacingFonts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val subtitles = AssSubtitles(context.resources)
        try {
            // 用同样的字比较字形，排除不同语言本身的字面高度差异。
            val script = SCRIPT.substringBefore("Style:") + """
                Style: CN,Missing,48,&H000000FF,&H0,&H0,&H0,0,0,0,0,100,100,0,0,1,0,0,7,0,0,0,1
                Style: JP,Other,24,&H0000FF00,&H0,&H0,&H0,0,0,0,0,100,100,0,0,1,0,0,7,0,0,0,1

                [Events]
                Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
                Dialogue: 0,0:00:00.00,0:00:05.00,CN,,0,0,0,,{\pos(10,10)}山川日月
                Dialogue: 0,0:00:00.00,0:00:05.00,JP,,0,0,0,,{\pos(10,90)}山川日月
                Dialogue: 0,0:00:00.00,0:00:05.00,JP,,0,0,0,,{\pos(10,170)\fnOther (SC)\fs48\1c&HFF0000&\t(1000,2000,\fs24)}山川日月
            """.trimIndent()
            val track = requireNotNull(subtitles.sidecar(script))
            val renderer = requireNotNull(subtitles.handler.render)
            renderer.setStorageSize(640, 360)
            renderer.setFrameSize(640, 360)
            renderer.setTrack(track)
            fun widths(time: Long) = requireNotNull(renderer.renderFrame(time, AssTexType.BITMAP_RGBA)?.images)
                .associate { (it.color ushr 8) to it.w }
            val before = widths(500)
            val after = widths(2500)
            val cn = before.getValue(0xff0000)
            val jp = before.getValue(0x00ff00)
            assertTrue(cn > jp * 1.5)
            assertEquals(cn, before.getValue(0x0000ff))
            assertEquals(jp, after.getValue(0x0000ff))
            assertEquals(
                """{\pos(10,170)\fnMiSans\fs48\1c&HFF0000&\t(1000,2000,\fs24)}山川日月""",
                requireNotNull(track.getEvents()).last().text,
            )
        } finally {
            subtitles.release()
        }
    }

    @Test
    fun rendersMiSansWhileKeepingColorsAndMovement() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val subtitles = AssSubtitles(context.resources)
        try {
            val track = requireNotNull(subtitles.sidecar(SCRIPT))
            val event = requireNotNull(track.getEvents()).single()
            assertTrue(event.text.contains("\\fnMiSans\\1c&HFF00FF&"))
            val renderer = requireNotNull(subtitles.handler.render)
            renderer.setStorageSize(640, 360)
            renderer.setFrameSize(640, 360)
            renderer.setTrack(track)

            val start = requireNotNull(renderer.renderFrame(500, AssTexType.BITMAP_RGBA))
            val later = requireNotNull(renderer.renderFrame(1500, AssTexType.BITMAP_RGBA))
            val magenta = 0xff00ff00.toInt()
            val initialX = requireNotNull(start.images).first { it.color and -256 == magenta }.x
            val laterX = requireNotNull(later.images).first { it.color and -256 == magenta }.x
            assertTrue(laterX - initialX >= 80)
        } finally {
            subtitles.release()
        }
    }

    private companion object {
        val SCRIPT = """
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 640
            PlayResY: 360

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,NonexistentFont,30,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,2,7,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,{\move(40,50,240,50,0,2000)\fnWingdings\1c&HFF00FF&}中文 ×
        """.trimIndent()
    }
}
