package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.domain.CacheRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

class DanmakuTest {
    @Test fun interruptedDownloadsAreReclaimedAndClearingDuringDownloadPreservesPlayback() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val sandbox = File(context.cacheDir, "danmaku-test-" + UUID.randomUUID())
        val directory = File(sandbox, "danmaku").apply { mkdirs() }
        val orphan = File(directory, "download-previous.part").apply { writeText("incomplete") }
        val cache = CacheRepository(object : ContextWrapper(context) { override fun getCacheDir() = sandbox })
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        try {
            val download = async {
                cache.readDanmaku("first", {
                    started.complete(Unit)
                    resume.await()
                    "first".byteInputStream()
                }) { it.bufferedReader().readText() }
            }
            started.await()
            assertFalse(orphan.exists())
            val second = cache.readDanmaku("second", { "second".byteInputStream() }) { it.bufferedReader().readText() }
            assertEquals("second", second)
            assertEquals(1, directory.listFiles { file -> file.extension == "part" }.orEmpty().size)
            cache.clearDanmaku()
            resume.complete(Unit)
            assertEquals("first", download.await())
            assertEquals(0L, cache.danmakuSize())
        } finally {
            resume.complete(Unit)
            sandbox.deleteRecursively()
        }
    }

    @Test fun fingerprintUsesOnlyFirst16MiBAndCachedCommentsSurviveOfflineUntilCleared() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val sandbox = File(context.cacheDir, "danmaku-test-" + UUID.randomUUID()).apply { mkdirs() }
        try {
            val isolated = object : ContextWrapper(context) { override fun getCacheDir() = sandbox }
            val cache = CacheRepository(isolated)
            val file = File(sandbox, "Test.S02E03.mkv")
            RandomAccessFile(file, "rw").use { it.seek(16L * 1024 * 1024); it.write(123) }
            val source = LocalFileSource(sandbox)
            val media = StreamingMedia(source, source.list("").single())
            val client = DandanClient(cache) { path, body ->
                when (path) {
                    "/match" -> {
                        assertEquals("2c7ab85a893283e98c931e9511add182", body!!.getString("fileHash"))
                        assertEquals(16L * 1024 * 1024 + 1, body.getLong("fileSize"))
                        assertEquals("Test.S02E03", body.getString("fileName"))
                        assertEquals(1420, body.getInt("videoDuration"))
                        """{"success":true,"isMatched":true,"matches":[{"animeTitle":"样片 第二季","episodeTitle":"第三集","episodeId":42,"shift":-1.25}]}"""
                    }
                    "/comments/42" ->
                        """{"comments":[{"m":"顶部","p":"3.20,5,255,abc"},{"p":"1.00,1,16777215,x","m":"普通"}]}"""
                    else -> error("unexpected path: $path")
                }.let { """{"code":200,"data":$it}""".byteInputStream() }
            }
            val match = client.match(media, 1_420_500)
            assertTrue(match.exact)
            val episode = match.episodes.single()
            assertEquals(-1250L, episode.shiftMs)
            assertEquals(listOf(1000L, 3200L), client.comments(episode).map { it.time })
            val search = DandanClient(cache) { path, _ ->
                val uri = android.net.Uri.parse(path)
                assertEquals("/search", uri.path)
                assertEquals("3", uri.getQueryParameter("episode"))
                assertEquals("样片", uri.getQueryParameter("anime"))
                """{"code":200,"data":{"success":true,"animes":[{"animeTitle":"样片","episodes":[{"episodeId":12,"episodeTitle":"第三集"}]},
                    {"animeTitle":"样片 第二季","episodes":[{"episodeId":42,"episodeTitle":"第三集"}]}]}}""".byteInputStream()
            }
            assertEquals(listOf(42L), search.search(EpisodeQuery("样片", "2", "03")).map { it.id })
            assertEquals(listOf(12L, 42L), search.search(EpisodeQuery("样片", "1", "3")).map { it.id })
            val offline = DandanClient(cache) { _, _ -> error("offline") }
            assertEquals(match, offline.match(media, 0))
            assertEquals("普通", offline.comments(episode).first().text)
            assertTrue(cache.danmakuSize() > 0L)
            cache.clearDanmaku()
            assertEquals(0L, cache.danmakuSize())
            assertTrue(file.exists())
            assertTrue(runCatching { offline.comments(episode) }.isFailure)
        } finally { sandbox.deleteRecursively() }
    }

    @Test fun xmlAndJsonRespectDifferentColorPositionsFilterWindowAndBoundedLanes() {
        val xml = """<i><d p="0,1,25,16777215,x">重复</d><d p="1,1,25,16777215,x">重复</d>
            <d p="10,1,25,16777215,x">重复</d><d p="2,5,25,255,x">蓝色</d><d p="1,4,25,16777215,x">含剧透</d>
            <d p="NaN,1,25,10,x">无效</d><d p="0,7,25,10,x">代码</d></i>"""
        val source = parseDanmaku(xml.byteInputStream(), true)
        assertEquals(255, source.single { it.mode == 5 }.rgb)
        val options = DanmakuOptions(mapOf("blockColor" to "true", "keywords" to "剧透"))
        assertEquals(listOf(0L, 10_000L), filterComments(source, options).map { it.time })
        val dense = List(1000) { Comment(2000, (if (it % 2 == 0) 4 else 1), 0xffffff, "文字$it") }
        val layout = layoutComments(dense, DanmakuOptions(), IntSize(1920, 1080), null)
        assertTrue(layout.cues.size in 2..16)
        assertEquals(layout.cues.size, layout.cues.distinctBy { it.baseline }.size)
        assertTrue(layout.cues.all { it.baseline <= 270 && it.end > it.cue.time })
        val short = List(4000) { Comment(it.toLong(), 1, 0xffffff, "哈") }
        val shortLayout = layoutComments(short, DanmakuOptions(mapOf("deduplicate" to "false")), IntSize(1920, 1080), null)
        assertTrue(shortLayout.cues.groupBy { it.baseline }.values.all { lane -> lane.size <= 4 })
        val invalid = """<!DOCTYPE i [<!ENTITY foo "text">]><i><d p="0,1,25,1">&foo;</d></i>"""
        assertTrue(runCatching { parseDanmaku(invalid.byteInputStream(), true) }.isFailure)
    }
}
