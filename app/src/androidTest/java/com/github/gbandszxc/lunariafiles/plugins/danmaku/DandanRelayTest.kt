package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.gbandszxc.lunariafiles.data.persistence.AppDatabase
import com.github.gbandszxc.lunariafiles.data.persistence.GitHubAccount
import com.github.gbandszxc.lunariafiles.data.persistence.GitHubSessionRepository
import com.github.gbandszxc.lunariafiles.data.persistence.PluginRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DandanRelayTest {
    @Test fun guestCanLoadPublicCommentsAndOnlyTheOfficialDeviceUrlIsAccepted() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val accounts = GitHubSessionRepository(db)
            val relay = DandanRelay(accounts) { path, _, token ->
                assertNull(token)
                when (path) {
                    "/comments/23" -> "guest reply"
                    "/auth/github/device" -> """{"code":200,"data":{"loginId":"id","userCode":"ABCD-1234","verificationUri":"https://github.com.example.org/login/device","interval":5,"expiresAt":"${System.currentTimeMillis() + 60_000}"}}"""
                    else -> error("意外请求 $path")
                }.byteInputStream()
            }
            val reply = relay.request("/comments/23", null).bufferedReader().use { it.readText() }
            assertEquals("guest reply", reply)
            assertTrue(runCatching { relay.beginAuthorization() }.exceptionOrNull()?.message.orEmpty().contains("验证地址无效"))
            assertNull(accounts.access())
        } finally { db.close() }
    }

    @Test fun requestsShowGatewayDiagnosticsAndRetryAfter() {
        val unavailable = """{"code":503,"message":"弹弹play 暂未授权此应用使用该服务"}"""
        assertEquals("弹弹play 暂未授权此应用使用该服务", relayHttpError(503, null, unavailable.byteInputStream()).message)
        val html = "<html>Bad Gateway</html>".byteInputStream()
        assertEquals("弹幕服务暂时不可用，请稍后重试", relayHttpError(502, null, html).message)
        val legacyUnauthorized = """{"code":401,"message":"请先登录"}"""
        assertEquals("GitHub 登录已失效", relayHttpError(401, null, legacyUnauthorized.byteInputStream()).message)
        assertTrue(relayHttpError(429, 19, null).message.orEmpty().contains("19 秒"))
    }

    @Test fun aStoredSessionSurvivesItsOriginalDeadlineUntilTheRelayRejectsIt() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val accounts = GitHubSessionRepository(db)
            accounts.save(GitHubAccount(91, "viewer", System.currentTimeMillis() - 60_000), "active-fixture-token")
            val relay = DandanRelay(GitHubSessionRepository(db)) { path, _, token ->
                assertEquals("active-fixture-token", token)
                when (path) {
                    "/comments/23" -> "renewed reply".byteInputStream()
                    "/comments/24" -> throw relayHttpError(401, null, "<html>Unauthorized</html>".byteInputStream())
                    "/comments/25" -> throw relayHttpError(401, null, """{"code":401,"message":"请登录 GitHub 后使用在线弹幕"}""".byteInputStream())
                    else -> error("意外请求 $path")
                }
            }
            assertEquals("viewer", relay.account.first()?.userName)
            assertEquals("renewed reply", relay.request("/comments/23", null).bufferedReader().use { it.readText() })
            assertTrue(runCatching { relay.request("/comments/24", null) }.exceptionOrNull() is RelayHttpError)
            assertEquals("active-fixture-token", accounts.access()?.token)
            assertTrue(runCatching { relay.request("/comments/25", null) }.exceptionOrNull() is GitHubLoginRequired)
            assertNull(relay.account.first())
        } finally { db.close() }
    }

    @Test fun staleResponsesAndLogoutCannotEraseAReplacementGitHubSession() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val accounts = GitHubSessionRepository(db)
            val account = GitHubAccount(91, "viewer", System.currentTimeMillis() + 60_000)
            accounts.save(account, "first-fixture-token")
            val old = accounts.account.first()!!
            val relay = DandanRelay(accounts) { path, _, token ->
                when (path) {
                    "/search" -> {
                        assertEquals("first-fixture-token", token)
                        runBlocking { accounts.save(account, "replacement-fixture-token") }
                        throw RelayHttpError(401, null, "请登录 GitHub 后使用在线弹幕")
                    }
                    "/auth/github/logout" -> {
                        assertEquals("replacement-fixture-token", token)
                        runBlocking { accounts.save(account, "newest-fixture-token") }
                        throw RelayHttpError(503, null)
                    }
                    else -> error("意外请求 $path")
                }
            }
            assertTrue(runCatching { relay.request("/search", null) }.exceptionOrNull() is GitHubLoginRequired)
            relay.logout(old)
            assertEquals("replacement-fixture-token", accounts.access()?.token)
            assertTrue(runCatching { relay.logout(accounts.account.first()!!) }.exceptionOrNull() is RelayHttpError)
            assertEquals("newest-fixture-token", accounts.access()?.token)
            val stored = db.gitHubSessionDao().current(PluginRepository.DANMAKU_ID)!!
            assertTrue(stored.encryptedToken.startsWith("v1:"))
            assertFalse(stored.encryptedToken.contains("fixture-token"))
            val removed = PluginRepository(db)
            removed.remove(PluginRepository.DANMAKU_ID)
            assertNull(accounts.account.first())
            assertFalse(runCatching { accounts.save(account, "late-fixture-token") }.isSuccess)
            assertNull(accounts.access())
        } finally { db.close() }
    }
}
