package com.github.gbandszxc.lunariafiles.domain.reader

import com.github.gbandszxc.lunariafiles.data.CodeLanguage

internal enum class TokenKind { Keyword, Type, Function, StringLiteral, Number, Property, Comment }
internal data class SyntaxSpan(val start: Int, val end: Int, val kind: TokenKind)

/** 索引只保存跨段词法状态。可见片段再生成颜色范围，避免为整份日志或 JSON 建样式树。 */
internal data class SyntaxState(
    val delimiter: String = "",
    val kind: TokenKind = TokenKind.Comment,
    val markupTag: Boolean = false,
    val oversizedLine: Boolean = false,
)

private val languageKeywords = mapOf(
    CodeLanguage.Kotlin to "as as? by class companion const data enum expect external fun get in inline internal is lateinit object open operator out override private protected public reified sealed set suspend this super val var when where typealias import package",
    CodeLanguage.Java to "abstract class extends final implements import instanceof interface native new package private protected public static super synchronized this throws transient volatile",
    CodeLanguage.Cpp to "alignas auto class constexpr delete enum explicit extern friend inline mutable namespace new operator private protected public register signed sizeof static struct template this typedef typename union unsigned using virtual volatile",
    CodeLanguage.CSharp to "abstract as async await class const delegate event interface internal is namespace new override private protected public readonly static struct this using var virtual yield",
    CodeLanguage.Python to "and as assert async await class def del elif except False from global import in is lambda None nonlocal not or pass raise True with yield match",
    CodeLanguage.JavaScript to "async await class const debugger delete export extends from function import in instanceof let new of super this typeof var void yield",
    CodeLanguage.TypeScript to "abstract as async await class const declare delete enum export extends from function implements import in infer instanceof interface is keyof let module namespace new of private protected public readonly super this type typeof var void yield",
    CodeLanguage.Go to "chan const defer fallthrough func go import interface map package range select struct type var",
    CodeLanguage.Rust to "as async await const crate dyn enum extern fn impl in let loop match mod move mut pub ref self Self static struct super trait type unsafe use where",
    CodeLanguage.Shell to "alias case do done elif esac export fi function in local readonly then until",
    CodeLanguage.PowerShell to "begin class end filter foreach function in param process trap until",
    CodeLanguage.Sql to "add all alter and as asc by count create database delete desc distinct drop exists from full group having in index inner insert into is join key left like limit not on or order outer primary references right select set table union unique update values view where with",
).mapValues { it.value.split(" ").toSet() }
private val commonKeywords = "break case catch continue default do else finally for if return switch throw try while".split(" ").toSet()
private val literals = setOf("true", "false", "null", "undefined", "nil", "none", "nan", "inf")
private val builtInTypes = "int uint float double long short char string bool boolean byte void any number object".split(" ").toSet()
private val hashComment = setOf(
    CodeLanguage.Python, CodeLanguage.Shell, CodeLanguage.PowerShell, CodeLanguage.Yaml, CodeLanguage.Ini,
    CodeLanguage.Toml,
)
private val noSlashComment = hashComment + setOf(CodeLanguage.Sql, CodeLanguage.Css)
private val backtickLanguages = setOf(CodeLanguage.JavaScript, CodeLanguage.TypeScript, CodeLanguage.Go, CodeLanguage.Shell)
private val multilineQuotes = setOf(CodeLanguage.Python, CodeLanguage.Kotlin, CodeLanguage.Java, CodeLanguage.Toml)
private val keyedLanguages = setOf(CodeLanguage.Json, CodeLanguage.Yaml, CodeLanguage.Toml, CodeLanguage.Ini, CodeLanguage.Css)
private const val MaxHighlightLine = 8_192
private const val MaxSpans = 4_096

internal fun scanSyntax(
    text: String,
    language: CodeLanguage,
    initial: SyntaxState = SyntaxState(),
    spans: MutableList<SyntaxSpan>? = null,
): SyntaxState {
    if (language == CodeLanguage.Auto) return SyntaxState()
    val markup = language == CodeLanguage.Html || language == CodeLanguage.Xml
    val keywords = languageKeywords[language].orEmpty()
    var delimiter = initial.delimiter
    var kind = initial.kind
    var inTag = initial.markupTag
    var oversized = initial.oversizedLine
    var start = 0
    var highlight = false

    fun emit(from: Int, end: Int, category: TokenKind) {
        if (spans != null && highlight && spans.size < MaxSpans && end > from) {
            spans.add(SyntaxSpan(from, end, category))
        }
    }

    while (start < text.length) {
        val newline = text.indexOf('\n', start)
        val end = if (newline < 0) text.length else newline
        oversized = oversized || end - start > MaxHighlightLine
        highlight = spans != null && !oversized
        var i = start
        while (i < end) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            val from = i
            if (delimiter.isEmpty()) {
                if (c.isWhitespace()) {
                    i++
                    continue
                }
                if (markup && c == '<' && text.startsWith("<!--", i)) {
                    kind = TokenKind.Comment
                    delimiter = "-->"
                    i += 4
                } else if (markup && c == '<') {
                    inTag = true
                    i++
                    if (next == '/' || next == '?' || next == '!') i++
                    while (i < end && text[i].isWord(markup = true)) i++
                    emit(from, i, TokenKind.Keyword)
                    continue
                } else if (markup && c == '>') {
                    inTag = false
                    emit(i, i + 1, TokenKind.Keyword)
                    i++
                    continue
                } else if (markup && !inTag) {
                    i++
                    continue
                } else if (!markup && (
                        (c == '#' && language in hashComment) ||
                            (c == ';' && language == CodeLanguage.Ini) ||
                            (c == '/' && next == '/' && language !in noSlashComment) ||
                            (c == '-' && next == '-' && language == CodeLanguage.Sql)
                        )
                ) {
                    emit(i, end, TokenKind.Comment)
                    break
                } else if (!markup && c == '/' && next == '*' && language !in hashComment) {
                    kind = TokenKind.Comment
                    delimiter = "*/"
                    i += 2
                } else if (language == CodeLanguage.PowerShell && c == '<' && next == '#') {
                    kind = TokenKind.Comment
                    delimiter = "#>"
                    i += 2
                } else if (c == '"' || c == '\'' || c == '\u0060' && language in backtickLanguages) {
                    kind = TokenKind.StringLiteral
                    delimiter = if (next == c && text.getOrNull(i + 2) == c && language in multilineQuotes) {
                        c.toString().repeat(3)
                    } else c.toString()
                    i += delimiter.length
                } else if (!highlight) {
                    i++
                    continue
                } else if (c.isDigit()) {
                    i++
                    while (i < end && (text[i].isLetterOrDigit() || text[i] in "._")) i++
                    emit(from, i, TokenKind.Number)
                    continue
                } else if (c.isWord(markup)) {
                    i++
                    while (i < end && text[i].isWord(markup)) i++
                    if (i - from > 128) continue
                    val word = text.substring(from, i)
                    val lower = word.lowercase()
                    val key = if (language == CodeLanguage.Sql || language == CodeLanguage.PowerShell) lower else word
                    val separator = text.nextNonSpace(i, end)
                    val category = when {
                        markup || language in keyedLanguages && (separator == ':' || separator == '=') -> TokenKind.Property
                        lower in literals -> TokenKind.Number
                        key in keywords || (language !in keyedLanguages && key in commonKeywords) -> TokenKind.Keyword
                        separator == '(' -> TokenKind.Function
                        language !in keyedLanguages && (c.isUpperCase() || lower in builtInTypes) -> TokenKind.Type
                        else -> null
                    }
                    if (category != null) emit(from, i, category)
                    continue
                } else {
                    i++
                    continue
                }
            }
            while (i < end) {
                if (kind == TokenKind.StringLiteral && text[i] == '\\') {
                    i = (i + 2).coerceAtMost(end)
                } else if (text.startsWith(delimiter, i)) {
                    i += delimiter.length
                    delimiter = ""
                    break
                } else i++
            }
            val property = kind == TokenKind.StringLiteral && language in keyedLanguages && text.nextNonSpace(i, end) == ':'
            emit(from, i, if (property) TokenKind.Property else kind)
        }
        if (newline >= 0) {
            oversized = false
            if (delimiter.length == 1 && delimiter != "\u0060" && language != CodeLanguage.Sql) delimiter = ""
        }
        start = end + 1
    }
    return SyntaxState(delimiter, kind, inTag, oversized)
}

private fun Char.isWord(markup: Boolean): Boolean =
    isLetterOrDigit() || this == '_' || this == '$' || markup && (this == ':' || this == '-')

private fun String.nextNonSpace(start: Int, end: Int): Char? {
    var position = start
    while (position < end && this[position].isWhitespace()) position++
    return getOrNull(position)
}
