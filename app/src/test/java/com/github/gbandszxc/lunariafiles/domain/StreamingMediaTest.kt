package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.ui.preview.findActiveSubtitleCueIndex
import com.github.gbandszxc.lunariafiles.ui.preview.formatVideoTime
import com.github.gbandszxc.lunariafiles.ui.preview.nextSubtitleWakeupDelayMs
import kotlin.test.Test
import kotlin.test.assertEquals

class StreamingMediaTest {
    @Test
    fun `解析 lrc 时间并以前后歌词划分区间`() {
        val cues = parseLrc("[00:01.20]第一句\n[00:03.50]第二句")
        assertEquals(TimedTextCue(1200, 3500, "第一句"), cues[0])
    }

    @Test
    fun `解析 srt 多行字幕`() {
        val cues = parseSrt("1\n00:00:01,000 --> 00:00:03,500\n第一行\n第二行")
        assertEquals(TimedTextCue(1000, 3500, "第一行\n第二行"), cues.single())
    }

    @Test
    fun `lrc offset 按正负值整体平移歌词`() {
        val delayed = parseLrc("[OFFSET:+500]\n[00:01.00]第一句\n[00:02.00]第二句")
        assertEquals(
            listOf(TimedTextCue(1500, 2500, "第一句"), TimedTextCue(2500, Long.MAX_VALUE, "第二句")),
            delayed,
        )

        val advanced = parseLrc("[offset:-500]\n[00:01.00]第一句")
        assertEquals(TimedTextCue(500, Long.MAX_VALUE, "第一句"), advanced.single())
    }

    @Test
    fun `currentCueIndex 返回最后一个起始时间不晚于当前位置的歌词`() {
        val cues = parseLrc("[00:01.00]第一句\n[00:02.00]第二句\n[00:03.00]第三句")

        assertEquals(-1, currentCueIndex(emptyList(), 1000))
        assertEquals(-1, currentCueIndex(cues, 999))
        assertEquals(0, currentCueIndex(cues, 1000))
        assertEquals(1, currentCueIndex(cues, 2500))
        assertEquals(2, currentCueIndex(cues, 99_999))
    }

    @Test
    fun `findActiveSubtitleCueIndex 处理边界与重叠字幕并返回正确索引`() {
        assertEquals(-1, findActiveSubtitleCueIndex(emptyList(), 500))
        val cues = listOf(
            TimedTextCue(1_000, 10_000, "背景字幕"),
            TimedTextCue(2_000, 4_000, "前景对白1"),
            TimedTextCue(6_000, 8_000, "前景对白2"),
        )
        assertEquals(-1, findActiveSubtitleCueIndex(cues, 999))
        assertEquals(0, findActiveSubtitleCueIndex(cues, 1_000))
        assertEquals(1, findActiveSubtitleCueIndex(cues, 2_000))
        // 前景对白1 结束后，回退到仍在持续的背景字幕；背景字幕结束后返回 -1。
        assertEquals(0, findActiveSubtitleCueIndex(cues, 4_000))
        assertEquals(2, findActiveSubtitleCueIndex(cues, 7_500))
        assertEquals(0, findActiveSubtitleCueIndex(cues, 8_000))
        assertEquals(-1, findActiveSubtitleCueIndex(cues, 10_000))
    }

    @Test
    fun `nextSubtitleWakeupDelayMs 计算精确唤醒间隔并适配倍速`() {
        assertEquals(Long.MAX_VALUE, nextSubtitleWakeupDelayMs(emptyList(), -1, 0, 1f))
        val cues = listOf(
            TimedTextCue(1_000, 3_000, "第一句"),
            TimedTextCue(2_500, 5_000, "重叠句"),
        )
        assertEquals(1_000L, nextSubtitleWakeupDelayMs(cues, -1, 0L, 1f))
        // 第一句播放到 1500ms 时，重叠句在 2500ms 先到达，应于 1000ms 后唤醒而非等到 3000ms。
        assertEquals(1_000L, nextSubtitleWakeupDelayMs(cues, 0, 1_500L, 1f))
        assertEquals(500L, nextSubtitleWakeupDelayMs(cues, 0, 1_500L, 2f))
        assertEquals(1_500L, nextSubtitleWakeupDelayMs(cues, 1, 3_500L, 1f))
        assertEquals(Long.MAX_VALUE, nextSubtitleWakeupDelayMs(cues, -1, 6_000L, 1f))
    }

    @Test
    fun `formatVideoTime 输出与两位分秒及超小时长完全一致`() {
        assertEquals("00:00", formatVideoTime(0L))
        assertEquals("00:00", formatVideoTime(-500L))
        assertEquals("00:10", formatVideoTime(10_500L))
        assertEquals("65:00", formatVideoTime(3_900_000L))
        assertEquals("125:09", formatVideoTime(7_509_000L))
    }
}
