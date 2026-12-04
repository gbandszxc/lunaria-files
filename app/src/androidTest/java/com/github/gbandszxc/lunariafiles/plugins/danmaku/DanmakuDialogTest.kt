package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.persistence.AppDatabase
import com.github.gbandszxc.lunariafiles.data.persistence.DanmakuAccountRepository
import com.github.gbandszxc.lunariafiles.domain.CacheRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class DanmakuDialogTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun signInResumesTheMatchAndManualSeasonSearchLoadsTheChosenEpisode() {
        val folder = File(ui.activity.cacheDir, "danmaku-dialog-" + UUID.randomUUID()).apply { mkdirs() }
        val db = Room.inMemoryDatabaseBuilder(ui.activity, AppDatabase::class.java).build()
        try {
            File(folder, "样片.S02E03.mkv").writeBytes(byteArrayOf(1, 2, 3))
            val source = LocalFileSource(folder)
            val media = runBlocking { StreamingMedia(source, source.list("").single()) }
            val isolated = object : ContextWrapper(ui.activity) { override fun getCacheDir() = folder }
            val calls = AtomicInteger()
            val relay = DandanRelay(DanmakuAccountRepository(db)) { path, body, token ->
                calls.incrementAndGet()
                val uri = Uri.parse(path)
                if (path == "/match" && token == null) throw RelayHttpError(401, null)
                if (path != "/login") assertEquals("fixture-token", token)
                when (uri.path) {
                    "/login" -> {
                        assertNull(token)
                        assertEquals("viewer", body!!.getString("userName"))
                        assertEquals("test-password", body.getString("password"))
                        """{"userId":"97","userName":"viewer","sessionToken":"fixture-token","expiresAt":"${System.currentTimeMillis() + 60_000}"}"""
                    }
                    "/match" -> """{"success":true,"isMatched":false,"matches":[{"episodeId":1,"animeTitle":"相似作品","episodeTitle":"第一集"}]}"""
                    "/search" -> {
                        assertEquals("样片", uri.getQueryParameter("anime"))
                        assertEquals("3", uri.getQueryParameter("episode"))
                        """{"success":true,"animes":[{"animeTitle":"样片 第二季","episodes":[{"episodeId":23,"episodeTitle":"第三集"}]}]}"""
                    }
                    "/comments/23" -> """{"comments":[{"p":"1,1,16777215,a","m":"已匹配"}]}"""
                    else -> error("意外请求 $path")
                }.let { """{"code":200,"data":$it}""".byteInputStream() }
            }
            val client = DandanClient(CacheRepository(isolated), relay::request)
            var selected: LoadedDanmaku? = null
            ui.setContent {
                TvTheme { DanmakuDialog(client, relay, media, 60_000L, null, onLoaded = { selected = it }, onClose = {}) }
            }
            fun waitFor(text: String) = ui.waitUntil(5_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            ui.waitUntil(5_000) { ui.onAllNodesWithContentDescription("登录并匹配").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, calls.get())
            ui.onNodeWithContentDescription("从文件导入").assertIsDisplayed()
            ui.onNodeWithContentDescription("登录并匹配").performClick()
            val fields = ui.onAllNodes(hasSetTextAction())
            fields[0].performTextReplacement("viewer")
            fields[1].performTextReplacement("test-password")
            ui.onNodeWithContentDescription("登录").performClick()
            waitFor("相似作品 · 第一集")
            ui.runOnIdle { assertNull(selected) }
            ui.onNodeWithContentDescription("按名称搜索").performClick()
            ui.onNodeWithContentDescription("搜索").performClick()
            waitFor("样片 第二季 · 第三集")
            ui.onNodeWithText("样片 第二季 · 第三集").performClick()
            ui.waitUntil(5_000) { ui.runOnUiThread { selected != null } }
            ui.runOnIdle {
                assertEquals("样片 第二季 · 第三集", selected?.name)
                assertEquals(listOf(Comment(1000, 1, 0xffffff, "已匹配")), selected?.comments)
            }
        } finally { db.close(); folder.deleteRecursively() }
    }
}
