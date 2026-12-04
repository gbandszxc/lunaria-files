package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.gbandszxc.lunariafiles.data.persistence.AppDatabase
import com.github.gbandszxc.lunariafiles.data.persistence.DanmakuAccount
import com.github.gbandszxc.lunariafiles.data.persistence.DanmakuAccountRepository
import com.github.gbandszxc.lunariafiles.data.persistence.PluginRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DandanRelayTest {
    @Test fun publicCommentsCanLoadWithoutCreatingAnAccount() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val accounts = DanmakuAccountRepository(db)
            val relay = DandanRelay(accounts) { path, _, token ->
                assertEquals("/comments/23", path)
                assertNull(token)
                "guest reply".byteInputStream()
            }
            val reply = relay.request("/comments/23", null).bufferedReader().use { it.readText() }
            assertEquals("guest reply", reply)
            assertNull(accounts.access())
        } finally { db.close() }
    }

    @Test fun loginShowsTheGatewayReasonEvenWhenTheProxySometimesReturnsHtml() {
        val unavailable = """{"code":503,"message":"弹弹play 暂未授权此应用使用该服务"}"""
        assertEquals("弹弹play 暂未授权此应用使用该服务", relayHttpError(503, null, unavailable.byteInputStream()).message)
        val html = "<html>Bad Gateway</html>".byteInputStream()
        assertEquals("弹幕服务暂时不可用，请稍后重试", relayHttpError(502, null, html).message)
        assertTrue(relayHttpError(429, 19, null).message.orEmpty().contains("19 秒"))
    }

    @Test fun staleResponsesAndLogoutCannotEraseAReplacementSession() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val accounts = DanmakuAccountRepository(db)
            val account = DanmakuAccount(91, "viewer", System.currentTimeMillis() + 60_000)
            accounts.save(account, "first-private-token")
            val old = accounts.account.first()!!
            val relay = DandanRelay(accounts) { _, _, token ->
                assertEquals("first-private-token", token)
                runBlocking { accounts.save(account, "replacement-private-token") }
                throw RelayHttpError(401, null)
            }
            assertTrue(runCatching { relay.request("/search", null) }.exceptionOrNull() is DanmakuLoginRequired)
            relay.logout(old)
            assertEquals("replacement-private-token", accounts.access()!!.token)
            val stored = db.danmakuSessionDao().current(PluginRepository.DANMAKU_ID)!!
            assertTrue(stored.encryptedToken.startsWith("v1:"))
            assertFalse(stored.encryptedToken.contains("private-token"))

            val throttled = DandanRelay(accounts) { _, _, _ -> throw RelayHttpError(429, 19) }
            val limit = runCatching { throttled.request("/match", null) }.exceptionOrNull()
            assertTrue(limit is RelayHttpError && limit.message.orEmpty().contains("19 秒"))
            assertNotNull(accounts.access())
            PluginRepository(db).remove(PluginRepository.DANMAKU_ID)
            assertNull(accounts.account.first())
            assertFalse(runCatching { accounts.save(account, "late-token") }.isSuccess)
            assertNull(accounts.access())
        } finally { db.close() }
    }
}
