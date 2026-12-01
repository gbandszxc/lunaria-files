package com.github.gbandszxc.lunariafiles.plugins.danmaku

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeMatchingTest {
    @Test fun recognizesSceneNamesStandaloneNumbersAndChineseEpisodes() {
        assertEquals(EpisodeQuery("Frieren", "2", "3"), guessEpisode("[Group] Frieren.S02E03.1080p.mkv", "x/a.mkv"))
        assertEquals(EpisodeQuery("葬送的芙莉莲", "2", "3"), guessEpisode("03.mkv", "葬送的芙莉莲/Season 02/03.mkv"))
        assertEquals("5", guessEpisode("[字幕组] 作品名 第05话 1080p.mkv", "").episode)
        assertEquals(EpisodeQuery("作品名", "", "3"), guessEpisode("[字幕组][作品名][03][1080p].mkv", "bangumi/video.mkv"))
        assertEquals(EpisodeQuery("One Piece", "", "1100"), guessEpisode("One Piece Episode 1100.mkv", "video.mkv"))
        assertEquals(2, seasonNumber("葬送的芙莉莲 第二季"))
        assertEquals(12, seasonNumber("作品 第十二季"))
        assertEquals(3, seasonNumber("Anime 3rd Season"))
    }
}
