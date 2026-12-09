package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.room.Room
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.persistence.AppDatabase
import com.github.gbandszxc.lunariafiles.data.persistence.GitHubSessionRepository
import com.github.gbandszxc.lunariafiles.domain.CacheRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.preview.ScreenshotToastContent
import com.github.gbandszxc.lunariafiles.ui.preview.VideoScreenshotToastState
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DanmakuDialogTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun deviceAuthorizationResumesMatchingAndManualSearchLoadsTheChosenEpisode() {
        val folder = File(ui.activity.cacheDir, "danmaku-dialog-" + UUID.randomUUID()).apply { mkdirs() }
        val db = Room.inMemoryDatabaseBuilder(ui.activity, AppDatabase::class.java).build()
        try {
            File(folder, "样片.S02E03.mkv").writeBytes(byteArrayOf(1, 2, 3))
            val source = LocalFileSource(folder)
            val media = runBlocking { StreamingMedia(source, source.list("").single()) }
            val isolated = object : ContextWrapper(ui.activity) { override fun getCacheDir() = folder }
            val matchCalls = AtomicInteger()
            val authorized = AtomicBoolean(false)
            val relay = DandanRelay(GitHubSessionRepository(db)) { path, body, token ->
                val uri = Uri.parse(path)
                val expiresAt = System.currentTimeMillis() + 60_000
                when (uri.path) {
                    "/auth/github/device" -> {
                        assertNull(token)
                        """{"loginId":"challenge-id","userCode":"ABCD-1234","verificationUri":"$GITHUB_DEVICE_URL","interval":1,"expiresAt":"$expiresAt"}"""
                    }
                    "/auth/github/poll" -> {
                        assertNull(token)
                        assertEquals("challenge-id", body!!.getString("loginId"))
                        if (authorized.get()) """{"status":"authorized","userId":"97","userName":"viewer","sessionToken":"fixture-token","expiresAt":"$expiresAt"}"""
                        else """{"status":"pending","interval":1}"""
                    }
                    "/match" -> {
                        val attempt = matchCalls.incrementAndGet()
                        if (token == null) throw RelayHttpError(401, null, "请登录 GitHub 后使用在线弹幕")
                        assertEquals("fixture-token", token)
                        if (attempt == 2) throw RelayHttpError(429, 19)
                        """{"success":true,"isMatched":false,"matches":[{"episodeId":1,"animeTitle":"相似作品","episodeTitle":"第一集"}]}"""
                    }
                    "/search" -> {
                        assertEquals("fixture-token", token)
                        assertEquals("目标动画", uri.getQueryParameter("anime"))
                        assertEquals("3", uri.getQueryParameter("episode"))
                        """{"success":true,"animes":[{"animeTitle":"目标动画 第二季","episodes":[{"episodeId":23,"episodeTitle":"第三集"}]}]}"""
                    }
                    "/comments/23" -> """{"comments":[{"p":"1,1,16777215,a","m":"已匹配"}]}"""
                    else -> error("意外请求 $path")
                }.let { """{"code":200,"data":$it}""".byteInputStream() }
            }
            val client = DandanClient(CacheRepository(isolated), relay::request)
            val toast = VideoScreenshotToastState()
            var selected: LoadedDanmaku? = null
            ui.setContent {
                TvTheme {
                    DanmakuDialog(client, relay, media, 60_000L, null, toast, onLoaded = { selected = it }, onClose = {})
                }
            }
            fun waitFor(text: String) = ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            val smartMatch = ui.onNodeWithContentDescription("智能匹配")
            smartMatch.assertIsFocused()
            ui.onNodeWithContentDescription("从文件导入").performClick()
            ui.onNodeWithText("选择弹幕").assertIsDisplayed()
            ui.onNodeWithContentDescription("取消").performClick()
            assertEquals(0, matchCalls.get())
            smartMatch.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            waitFor("登录 GitHub 后可继续联网获取弹幕，也可从文件导入。")
            ui.onNodeWithContentDescription("从文件导入").assertIsDisplayed()
            ui.onNodeWithContentDescription("登录并匹配").performClick()
            waitFor("ABCD-1234")
            ui.onNodeWithContentDescription("GitHub 设备授权二维码").assertIsDisplayed()
            ui.onNodeWithText(GITHUB_DEVICE_URL).assertIsDisplayed()
            authorized.set(true)
            waitFor("请求次数已达上限，请在 19 秒后重试")
            assertEquals(2, matchCalls.get())
            ui.onNodeWithContentDescription("智能匹配").performClick()
            waitFor("相似作品 · 第一集")
            ui.runOnIdle { assertNull(selected) }
            ui.onNodeWithContentDescription("按名称搜索").performClick()
            ui.onAllNodes(hasSetTextAction())[0].performTextReplacement("目标动画")
            ui.onNodeWithContentDescription("搜索").performClick()
            waitFor("目标动画 第二季 · 第三集")
            ui.onNodeWithText("目标动画 第二季 · 第三集").performClick()
            ui.waitUntil(5_000) { ui.runOnUiThread { selected != null } }
            ui.runOnIdle {
                assertEquals("目标动画 第二季 · 第三集", selected?.name)
                assertEquals(listOf(Comment(1000, 1, 0xffffff, "已匹配")), selected?.comments)
                // 加载成功后必须通过右下角通知反馈结果与条数。
                val notice = toast.current as? ScreenshotToastContent.Info
                assertEquals("弹幕已加载", notice?.title)
                assertEquals("目标动画 第二季 · 第三集 · 1 条", notice?.detail)
            }
        } finally { db.close(); folder.deleteRecursively() }
    }
}
