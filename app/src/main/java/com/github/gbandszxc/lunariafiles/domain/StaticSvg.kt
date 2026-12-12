package com.github.gbandszxc.lunariafiles.domain

import android.util.Xml
import kotlin.math.roundToInt
import org.xmlpull.v1.XmlPullParser

/** SVG 只按静态文档展示。允许同一文档内的渐变、路径、蒙版引用，不加载外部数据。 */
internal object StaticSvg {
    private val numbers = Regex("[\\s,]+")
    private val url = Regex("""url\s*\(\s*['"]?\s*([^)'"]+)""", RegexOption.IGNORE_CASE)
    private val forbiddenTags = setOf("script", "foreignobject", "iframe", "object", "embed")

    fun header(prefix: ByteArray): ImageHeader? = try {
        parse(prefix, probeOnly = true)
    } catch (_: Exception) {
        null
    }

    fun validate(bytes: ByteArray): ImageHeader? = parse(bytes, probeOnly = false)

    private fun parse(bytes: ByteArray, probeOnly: Boolean): ImageHeader? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(bytes.inputStream(), null)
        var header: ImageHeader? = null
        var elements = 0
        var inStyle = false
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.DOCDECL, XmlPullParser.PROCESSING_INSTRUCTION -> reject()
                XmlPullParser.START_TAG -> {
                    if (++elements > 100_000 || parser.depth > 128) throw ImageFormatException("SVG 结构过于复杂")
                    val tag = parser.name.lowercase()
                    if (elements == 1) {
                        if (tag != "svg") throw ImageFormatException("无法识别 SVG 根节点")
                        header = dimensions(parser)
                        if (probeOnly) return header
                    }
                    if (tag in forbiddenTags) reject()
                    inStyle = tag == "style"
                    for (i in 0 until parser.attributeCount) {
                        val key = parser.getAttributeName(i).lowercase()
                        val value = parser.getAttributeValue(i).trim()
                        if (key.startsWith("on") || ((key == "href" || key == "src") && !value.startsWith('#'))) reject()
                        checkStyle(value)
                    }
                }
                XmlPullParser.END_TAG -> inStyle = false
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (inStyle) checkStyle(parser.text)
                XmlPullParser.END_DOCUMENT -> return header
            }
        }
    }

    private fun checkStyle(value: String) {
        if (value.contains("@import", ignoreCase = true)) reject()
        if (value.contains("url", ignoreCase = true) &&
            url.findAll(value).any { !it.groupValues[1].trim().startsWith('#') }
        ) reject()
    }

    private fun reject(): Nothing = throw ImageFormatException("SVG 含脚本、外部资源或文档声明")

    private fun dimensions(parser: XmlPullParser): ImageHeader? {
        val viewBox = parser.getAttributeValue(null, "viewBox")?.trim()?.split(numbers, limit = 5)
        fun dimension(name: String, index: Int): Int? {
            val raw = if (viewBox?.size == 4) viewBox[index] else parser.getAttributeValue(null, name)?.removeSuffix("px")
            return raw?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0 }?.roundToInt()?.coerceAtLeast(1)
        }
        val width = dimension("width", 2) ?: return null
        val height = dimension("height", 3) ?: return null
        return ImageHeader(width, height, ImageFormat.SVG.mime)
    }
}
