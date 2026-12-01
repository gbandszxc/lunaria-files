package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.net.Uri
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.cacheKey
import com.github.gbandszxc.lunariafiles.domain.CacheRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.MessageDigest

internal data class Episode(val id: Long, val anime: String, val title: String, val shiftMs: Long = 0) {
    val label get() = listOf(anime, title).filter(String::isNotBlank).joinToString(" · ")
}
internal data class MatchResult(val exact: Boolean, val episodes: List<Episode>)

internal class DandanClient(
    private val cache: CacheRepository,
    private val request: suspend (String, JSONObject?) -> InputStream,
) {
    suspend fun match(media: StreamingMedia, durationMs: Long): MatchResult = withContext(Dispatchers.IO) {
        val item = media.item
        cache.readDanmaku("relay-match:" + item.cacheKey(), open = {
            val md5 = MessageDigest.getInstance("MD5")
            var remaining = minOf(item.size ?: Long.MAX_VALUE, 16L * 1024 * 1024).toInt()
            val buffer = ByteArray(64 * 1024)
            media.source.openStream(item.handle.path, remaining.toLong()).use { input ->
                while (remaining > 0) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (n < 0) { check(item.size == null) { "读取视频指纹时文件长度发生变化" }; break }
                    md5.update(buffer, 0, n)
                    remaining -= n
                }
            }
            val body = JSONObject().put("fileName", item.name.substringBeforeLast('.'))
                .put("fileHash", md5.digest().joinToString("") { "%02x".format(it) })
                .put("fileSize", item.size ?: 0L).put("videoDuration", (durationMs / 1000).coerceAtLeast(0))
                .put("matchMode", "hashAndFileName")
            request("/match", body)
        }) { input ->
            val data = response(input)
            val episodes = data.optJSONArray("matches").objects().mapNotNull {
                it.episode(it.optString("animeTitle"), (it.optDouble("shift", 0.0) * 1000).toLong())
            }
            MatchResult(data.optBoolean("isMatched") && episodes.size == 1, episodes)
        }
    }

    suspend fun search(query: EpisodeQuery): List<Episode> {
        val anime = query.title.trim()
        require(anime.length >= 2) { "动画名至少需要两个字符" }
        val season = query.season.takeIf(String::isNotBlank)?.toIntOrNull()
        require(query.season.isBlank() || season in 1..99) { "季数请输入 1 至 99" }
        val input = query.episode.trim().uppercase()
        val prefix = input.take(1).takeIf { it in listOf("C", "S", "O") }.orEmpty()
        val digits = input.removePrefix(prefix)
        val episode = digits.toIntOrNull()
        require(input.isEmpty() || digits.all(Char::isDigit) && episode in 1..9999) { "集数请输入正整数或 S1 等特别篇编号" }
        val number = if (episode == null) "" else prefix + episode

        suspend fun searchTitle(title: String): List<Episode> {
            val path = Uri.Builder().path("/search").appendQueryParameter("anime", title)
                .apply { if (number.isNotEmpty()) appendQueryParameter("episode", number) }
                .build().toString()
            return cache.readDanmaku("search:$path", { request(path, null) }) { input ->
                response(input).optJSONArray("animes").objects().flatMap { series ->
                    series.optJSONArray("episodes").objects().mapNotNull { it.episode(series.optString("animeTitle")) }
                }
            }
        }
        val results = searchTitle(anime)
        if (season == null) return results
        val matches = results.filter { seasonNumber(it.anime) == season }
        if (matches.isNotEmpty()) return matches
        if (season == 1) return results.sortedBy { seasonNumber(it.anime) != null }
        // 部分续作使用独立副标题。保留宽搜候选，让观众按作品与集名确认。
        return (searchTitle("$anime 第" + season + "季") + results).distinctBy { it.id }
    }

    suspend fun comments(episode: Episode): List<Comment> = cache.readDanmaku("relay-episode:" + episode.id,
        { request("/comments/" + episode.id, null) }) { parseDanmaku(it, xml = false, relayEnvelope = true) }

    suspend fun import(media: StreamingMedia, file: FileItem): List<Comment> {
        require(file.handle.sourceKey == media.source.key && isDanmakuFile(file)) { "请选择同一来源的 XML 或 JSON 弹幕" }
        require((file.size ?: 0) <= 16 * 1024 * 1024) { "弹幕文件超过 16 MiB" }
        return cache.readDanmaku("import:" + file.cacheKey(), { media.source.openStream(file.handle.path, file.size) },
            maxAgeMs = 7 * 86_400_000L) { parseDanmaku(it, file.name.endsWith(".xml", true)) }
    }
}

internal fun isDanmakuFile(file: FileItem) = file.name.endsWith(".xml", true) || file.name.endsWith(".json", true)

private fun JSONObject.episode(anime: String, shift: Long = 0): Episode? {
    val id = optLong("episodeId")
    return if (id > 0) Episode(id, anime, optString("episodeTitle"), shift) else null
}

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList()
    else (0 until length()).mapNotNull(::optJSONObject)

private fun response(input: InputStream): JSONObject {
    return relayData(input).also {
        check(it.optBoolean("success", true) && it.optInt("errorCode") == 0) { "弹弹play 暂时无法处理此请求" }
    }
}
