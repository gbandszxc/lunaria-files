package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoSubtitleMatchingTest {
    @Test
    fun sameStemAndLanguageVariantsMatchWithoutTakingSubtitlesFromAnotherVideo() {
        val video = file("a.mkv", FileKind.Video)
        val alternateVideo = file("a.01.mkv", FileKind.Video)
        val entries = listOf(
            file("a.chs&eng.srt"), file("A.ZH-hant.forced.SSA"), file("a.big5.ass"), file("a.cht.ass"),
            file("a2.cht.ass"), alternateVideo, file("a.01.cht.ass"), file("a.comment.ass"), file("a.srt"),
            file("a.eng.vtt"), file("a.jpn.srt", directory = "other"), file("a.ass", sourceKey = "elsewhere"),
            file("a.eng.srt", kind = FileKind.Directory),
        )

        assertEquals(
            listOf(
                "a.srt" to null,
                "a.big5.ass" to "繁体中文",
                "a.cht.ass" to "繁体中文",
                "a.comment.ass" to null,
                "A.ZH-hant.forced.SSA" to "繁体中文",
                "a.chs&eng.srt" to "简体中文 / 英语",
            ),
            matchVideoSubtitles(video, entries).map { it.file.name to it.language },
        )
        assertEquals("a.01.cht.ass", matchVideoSubtitles(alternateVideo, entries).single().file.name)
    }

    private fun file(
        name: String,
        kind: FileKind = FileKind.Other,
        directory: String = "movies",
        sourceKey: String = "share",
    ) = FileItem(name, FileHandle(sourceKey, SourceKind.Smb, "$directory/$name"), kind, null, null)
}
