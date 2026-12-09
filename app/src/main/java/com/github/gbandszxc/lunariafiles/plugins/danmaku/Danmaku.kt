package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.util.JsonReader
import android.util.JsonToken
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.util.ArrayDeque

internal data class Comment(val time: Long, val mode: Int, val rgb: Int, val text: String)

internal val DanmakuOpacityRange = 20..100
internal val DanmakuSizeRange = 50..200
internal val DanmakuSpeedRange = 50..200
internal val DanmakuAreaRange = 25..100
internal const val DanmakuScreenshotKey = "includeInScreenshot"

internal class DanmakuOptions(values: Map<String, String> = emptyMap()) {
    val opacity = values["opacity"]?.toIntOrNull()?.coerceIn(DanmakuOpacityRange) ?: 100
    val size = values["size"]?.toIntOrNull()?.coerceIn(DanmakuSizeRange) ?: 100
    val speed = values["speed"]?.toIntOrNull()?.coerceIn(DanmakuSpeedRange) ?: 100
    val area = values["area"]?.toIntOrNull()?.coerceIn(DanmakuAreaRange) ?: 25
    val includeInScreenshot = values[DanmakuScreenshotKey].toBoolean()
    val blockScroll = values["blockScroll"].toBoolean()
    val blockTop = values["blockTop"].toBoolean()
    val blockBottom = values["blockBottom"].toBoolean()
    val blockColor = values["blockColor"].toBoolean()
    val deduplicate = values["deduplicate"] != "false"
    val keywords = values["keywords"].orEmpty()
}

internal fun filterComments(comments: List<Comment>, options: DanmakuOptions): List<Comment> {
    val terms = options.keywords.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty)
    val hasTerms = terms.isNotEmpty()
    val recent = if (options.deduplicate) HashSet<String>() else null
    val window = if (options.deduplicate) ArrayDeque<Comment>() else null
    val result = ArrayList<Comment>(comments.size)
    for (i in 0 until comments.size) {
        val cue = comments[i]
        if ((options.blockScroll && cue.mode == 1) ||
            (options.blockBottom && cue.mode == 4) ||
            (options.blockTop && cue.mode == 5) ||
            (options.blockColor && cue.rgb != 0xffffff)
        ) continue
        if (hasTerms) {
            var blocked = false
            for (t in 0 until terms.size) {
                if (cue.text.contains(terms[t], ignoreCase = true)) {
                    blocked = true
                    break
                }
            }
            if (blocked) continue
        }
        if (recent != null && window != null) {
            val cutoff = cue.time - 10_000
            while (!window.isEmpty() && window.first.time <= cutoff) {
                recent.remove(window.removeFirst().text)
            }
            if (!recent.add(cue.text)) continue
            window.addLast(cue)
        }
        result.add(cue)
    }
    return result
}

internal fun parseDanmaku(input: InputStream, xml: Boolean, relayEnvelope: Boolean = false): List<Comment> {
    val result = ArrayList<Comment>()
    fun append(params: String, message: String) {
        val p = params.split(',', limit = 5)
        val seconds = p.firstOrNull()?.toDoubleOrNull() ?: return
        val mode = when (p.getOrNull(1)?.toIntOrNull()) { 1, 2, 3 -> 1; 4 -> 4; 5 -> 5; else -> return }
        val color = p.getOrNull(if (xml) 3 else 2)?.toIntOrNull() ?: return
        val text = message.trim()
        if (seconds !in 0.0..604800.0 || color !in 0..0xffffff || text.isEmpty()) return
        require(result.size < 100_000) { "单个弹幕文件最多支持 10 万条" }
        result.add(Comment((seconds * 1000).toLong(), mode, color, text.take(256)))
    }
    if (xml) {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(input, null)
        var rootSeen = false
        var event = parser.nextToken()
        while (event != XmlPullParser.END_DOCUMENT) {
            require(event != XmlPullParser.DOCDECL) { "弹幕 XML 不支持文档类型声明" }
            if (event == XmlPullParser.START_TAG) {
                if (!rootSeen) {
                    require(parser.name == "i") { "请选择哔哩哔哩 XML 弹幕文件" }
                    rootSeen = true
                } else if (parser.name == "d") {
                    val p = parser.getAttributeValue(null, "p").orEmpty()
                    append(p, parser.nextText())
                }
            }
            event = parser.nextToken()
        }
        require(rootSeen) { "弹幕 XML 为空" }
    } else JsonReader(input.reader(Charsets.UTF_8).buffered()).use { reader ->
        if (relayEnvelope) {
            var ok = false
            var hasData = false
            reader.beginObject()
            while (reader.hasNext()) when (reader.nextName()) {
                "code" -> ok = reader.nextInt() == 200
                "data" -> if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                    readCommentBody(reader, ::append)
                    hasData = true
                } else reader.skipValue()
                else -> reader.skipValue()
            }
            reader.endObject()
            check(ok && hasData) { "弹幕服务暂时无法处理此请求" }
        } else readCommentBody(reader, ::append)
    }
    result.sortBy { it.time }
    return result
}

private fun readCommentBody(reader: JsonReader, append: (String, String) -> Unit) {
    var found = false
    reader.beginObject()
    while (reader.hasNext()) when (reader.nextName()) {
        "success" -> check(reader.nextBoolean()) { "弹弹play 暂时无法处理此请求" }
        "errorCode" -> check(reader.nextInt() == 0) { "弹弹play 暂时无法处理此请求" }
        "comments" -> {
            found = true
            reader.beginArray()
            while (reader.hasNext()) {
                if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue }
                var p = ""
                var text = ""
                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    if (reader.peek() != JsonToken.STRING) reader.skipValue()
                    else when (name) {
                        "p" -> p = reader.nextString()
                        "m" -> text = reader.nextString()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                append(p, text)
            }
            reader.endArray()
        }
        else -> reader.skipValue()
    }
    reader.endObject()
    require(found) { "文件缺少弹弹play JSON 弹幕列表" }
}
