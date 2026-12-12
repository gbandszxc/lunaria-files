package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.TextEncoding
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal enum class BookFormat {
    Epub, FictionBook, Html, Mobipocket;

    companion object {
        fun of(name: String): BookFormat? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "epub" -> Epub
            "fb2" -> FictionBook
            "html", "htm", "xhtml" -> Html
            "mobi", "azw", "azw3", "prc" -> Mobipocket
            else -> null
        }
    }
}

internal fun FileItem.canOpenAsText(): Boolean =
    kind == FileKind.Other || kind == FileKind.Image && name.endsWith(".svg", true) ||
        kind == FileKind.Video && name.endsWith(".ts", true)

internal class ReaderError(message: String) : Exception(message)

internal fun requireDocument(condition: Boolean, message: String) {
    if (!condition) throw ReaderError(message)
}

internal val TextEncoding.charset: Charset
    get() = if (this == TextEncoding.Auto) Charsets.UTF_8 else Charset.forName(label)

internal data class TextSample(val encoding: TextEncoding, val skip: Int, val text: String)

/** 仅在真正打开 TS 时探测，绝不把目录枚举变成每个文件一次的网络请求。 */
internal suspend fun FileSource.isTypeScript(item: FileItem): Boolean {
    if (!item.name.endsWith(".ts", ignoreCase = true)) return false
    return try {
        looksLikeTypeScript(readPrefix(item.handle.path, 4096))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

internal fun looksLikeTypeScript(bytes: ByteArray): Boolean {
    // TS、M2TS、带 FEC 的传输流。允许文件头有对齐填充。
    if (intArrayOf(188, 192, 204).any { size ->
            (0 until minOf(size, bytes.size - 2 * size)).any { first ->
                (0..2).all { bytes[first + size * it] == 0x47.toByte() }
            }
        }
    ) return false
    val text = runCatching { sampleText(bytes).text.trimStart() }.getOrNull() ?: return false
    return typeScriptKeywords.containsMatchIn(text) || text.startsWith("//") || text.startsWith("/*")
}

private val typeScriptKeywords = Regex(
    """(?m)^\s*(?:(?:export|import|declare|interface|type|enum|abstract|class|const|let|var|namespace|function|async|return)\s+\S|(?:console|window|document)\.\w+)""",
)

internal fun sampleText(bytes: ByteArray, forced: TextEncoding = TextEncoding.Auto): TextSample {
    val marker = when {
        bytes.hasMagic(0xef, 0xbb, 0xbf) -> TextEncoding.Utf8
        bytes.hasMagic(0xff, 0xfe) -> TextEncoding.Utf16Le
        bytes.hasMagic(0xfe, 0xff) -> TextEncoding.Utf16Be
        else -> null
    }
    requireDocument(!isKnownBinary(bytes), "这是二进制文件，无法作为文本阅读")
    val charset = when {
        forced != TextEncoding.Auto -> forced
        marker != null -> marker
        else -> encodingWithoutBom(bytes)
    }
    val skip = when (marker) {
        TextEncoding.Utf8 -> 3
        null -> 0
        else -> 2
    }
    val text = charset.charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
        .decode(ByteBuffer.wrap(bytes, skip, bytes.size - skip))
        .toString()
    val disallowed = text.count { it < ' ' && it != '\t' && it != '\n' && it != '\r' && it != '\u000C' }
    requireDocument('\u0000' !in text && disallowed <= text.length / 32, "文件包含二进制内容，无法作为文本阅读")
    return TextSample(charset, skip, text)
}

private fun isKnownBinary(data: ByteArray): Boolean =
    data.hasMagic(0x50, 0x4b, 3, 4) || data.hasMagic(0x1f, 0x8b) || data.hasMagic(0x37, 0x7a, 0xbc, 0xaf) ||
        data.hasMagic(0x25, 0x50, 0x44, 0x46, 0x2d) || data.hasMagic(0x7f, 0x45, 0x4c, 0x46) ||
        data.hasMagic(0x89, 0x50, 0x4e, 0x47) || data.hasMagic(0xff, 0xd8, 0xff)

private fun ByteArray.hasMagic(vararg magic: Int): Boolean =
    size >= magic.size && magic.indices.all { (get(it).toInt() and 255) == magic[it] }

private fun encodingWithoutBom(data: ByteArray): TextEncoding {
    // 无 BOM 但含大量 ASCII 的 UTF-16 在奇数位或偶数位密集出现 NUL。
    val pairs = minOf(data.size / 2, 512)
    if (pairs >= 2) {
        val even = (0 until pairs).count { data[2 * it].toInt() == 0 }
        val odd = (0 until pairs).count { data[2 * it + 1].toInt() == 0 }
        if (even == 0 && odd > pairs / 3) return TextEncoding.Utf16Le
        if (odd == 0 && even > pairs / 3) return TextEncoding.Utf16Be
    }
    // endOfInput=false，样本末尾的不完整字符不能使整本书被误判为旧编码。
    val result = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data), CharBuffer.allocate(data.size), false)
    return if (result.isError) TextEncoding.Gb18030 else TextEncoding.Utf8
}

internal fun detectLanguage(name: String, content: String): CodeLanguage {
    val known = CodeLanguage.forFile(name)
    if (known != CodeLanguage.Auto) return known
    val sample = content.take(4096).trimStart()
    val shebang = sample.substringBefore('\n').takeIf { it.startsWith("#!") }.orEmpty()
    return when {
        "python" in shebang -> CodeLanguage.Python
        "node" in shebang -> CodeLanguage.JavaScript
        "pwsh" in shebang -> CodeLanguage.PowerShell
        "sh" in shebang -> CodeLanguage.Shell
        sample.startsWith("<?xml") || sample.startsWith("<svg") -> CodeLanguage.Xml
        sample.startsWith("<!DOCTYPE html", true) -> CodeLanguage.Html
        (sample.startsWith("{") || sample.startsWith("[")) && jsonProperty.containsMatchIn(sample) -> CodeLanguage.Json
        pythonFunctions.containsMatchIn(sample) -> CodeLanguage.Python
        sample.contains("#include <") -> CodeLanguage.Cpp
        codeDeclaration.findAll(sample).take(2).count() >= 2 -> when {
            sample.contains("fun ") || sample.contains("val ") -> CodeLanguage.Kotlin
            sample.contains("public class ") -> CodeLanguage.Java
            sample.contains("interface ") -> CodeLanguage.TypeScript
            else -> CodeLanguage.JavaScript
        }
        else -> CodeLanguage.Auto
    }
}

private val jsonProperty = Regex(""""(?:[^"\\\r\n]|\\.){1,200}"\s*:\s*[\["{0-9tfn-]""")
private val pythonFunctions = Regex("""(?m)^\s*def\s+\w+\([^)\r\n]{0,240}\)\s*:""")
private val codeDeclaration = Regex("""(?m)^\s*(?:(?:public|export|private|async)\s+)?(?:val|var|fun|let|const|class|interface|function)\s+\w+\s*[:={;(]""")

internal fun detectMode(name: String, language: CodeLanguage, sample: String): ReadingMode {
    if (BookFormat.of(name) != null) return ReadingMode.Novel
    val extension = name.substringAfterLast('.').lowercase()
    if (extension in setOf("log", "md", "markdown", "lrc", "srt", "ass", "ssa", "vtt")) return ReadingMode.Plain
    if (language != CodeLanguage.Auto) return ReadingMode.Code
    return if (hasChapterSequence(sample)) ReadingMode.Novel else ReadingMode.Plain
}
