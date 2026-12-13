package com.github.gbandszxc.lunariafiles.data

internal enum class ReadingMode(val label: String) {
    Auto("自动"), Plain("纯文本"), Novel("小说"), Code("代码"),
}

internal enum class NovelPaper(val label: String) {
    Green("豆绿"), Cream("米白"), Night("夜间"),
}

internal enum class TextEncoding(val label: String) {
    Auto("自动"), Utf8("UTF-8"), Utf16Le("UTF-16LE"), Utf16Be("UTF-16BE"),
    Gb18030("GB18030"), Big5("Big5"), ShiftJis("Shift_JIS"), Windows1251("windows-1251"),
    Windows1252("windows-1252"),
}

internal enum class CodeLanguage(val label: String, vararg val extensions: String) {
    Auto("自动"),
    Kotlin("Kotlin", "kt", "kts"),
    Java("Java", "java"),
    Cpp("C / C++", "c", "h", "cpp", "hpp", "cxx", "cc", "hh"),
    CSharp("C#", "cs"),
    Python("Python", "py", "pyi", "pyw"),
    JavaScript("JavaScript", "js", "jsx", "mjs", "cjs"),
    TypeScript("TypeScript", "ts", "tsx", "mts", "cts"),
    Go("Go", "go"),
    Rust("Rust", "rs"),
    Shell("Shell", "sh", "bash", "zsh"),
    PowerShell("PowerShell", "ps1", "psm1", "psd1"),
    Sql("SQL", "sql"),
    Json("JSON", "json", "jsonl", "jsonc", "json5", "geojson"),
    Xml("XML", "xml", "svg", "xsl", "xslt", "xsd", "plist"),
    Html("HTML", "html", "htm", "xhtml"),
    Css("CSS", "css", "scss", "less"),
    Yaml("YAML", "yaml", "yml"),
    Toml("TOML", "toml"),
    Ini("INI / 配置", "ini", "cfg", "conf", "properties", "env"),
    ;

    companion object {
        private val byExtension = entries.flatMap { language ->
            language.extensions.map { it to language }
        }.toMap()

        fun forFile(name: String): CodeLanguage =
            byExtension[name.substringAfterLast('.', "").lowercase()] ?: Auto
    }
}

/** 文本按字节块、电子书按资源定位，offset 是块内 UTF-16 偏移，重排后仍落在原文。 */
internal data class ReadingLocation(val resource: String = "", val offset: Int = 0)

internal data class ReadingOptions(
    val mode: ReadingMode = ReadingMode.Auto,
    val encoding: TextEncoding = TextEncoding.Auto,
    val language: CodeLanguage = CodeLanguage.Auto,
)

internal data class NovelReadingSettings(
    val fontSp: Int = DEFAULT_FONT_SP,
    val lineHeightPercent: Int = DEFAULT_LINE_HEIGHT_PERCENT,
    val paragraphGapDp: Int = DEFAULT_PARAGRAPH_GAP_DP,
    val widthPercent: Int = DEFAULT_WIDTH_PERCENT,
    val doublePage: Boolean = true,
    val paper: NovelPaper = NovelPaper.Green,
) {
    fun normalized() = copy(
        fontSp = fontSp.coerceIn(FONT_RANGE),
        lineHeightPercent = lineHeightPercent.coerceIn(LINE_HEIGHT_RANGE),
        paragraphGapDp = paragraphGapDp.coerceIn(PARAGRAPH_GAP_RANGE),
        widthPercent = widthPercent.coerceIn(WIDTH_PERCENT_RANGE),
    )

    companion object {
        const val DEFAULT_FONT_SP = 20
        const val DEFAULT_LINE_HEIGHT_PERCENT = 155
        const val DEFAULT_PARAGRAPH_GAP_DP = 8
        const val DEFAULT_WIDTH_PERCENT = 90
        val FONT_RANGE = 12..39
        val LINE_HEIGHT_RANGE = 120..220
        val PARAGRAPH_GAP_RANGE = 0..24
        val WIDTH_PERCENT_RANGE = 50..100
        val Default = NovelReadingSettings()
    }
}

internal data class CodeReadingSettings(
    val fontSp: Int = DEFAULT_FONT_SP,
    val wrapLines: Boolean = true,
) {
    fun normalized() = copy(fontSp = fontSp.coerceIn(FONT_RANGE))

    companion object {
        const val DEFAULT_FONT_SP = 17
        val FONT_RANGE = 12..39
        val Default = CodeReadingSettings()
    }
}

internal data class PlainReadingSettings(
    val fontSp: Int = DEFAULT_FONT_SP,
    val showLineNumbers: Boolean = false,
) {
    fun normalized() = copy(fontSp = fontSp.coerceIn(FONT_RANGE))

    companion object {
        const val DEFAULT_FONT_SP = 17
        val FONT_RANGE = 12..39
        val Default = PlainReadingSettings()
    }
}

internal data class TextReadingSettings(
    val novel: NovelReadingSettings = NovelReadingSettings(),
    val code: CodeReadingSettings = CodeReadingSettings(),
    val plain: PlainReadingSettings = PlainReadingSettings(),
) {
    val isNovelDefault: Boolean get() = normalized().novel == NovelReadingSettings.Default
    val isCodeDefault: Boolean get() = normalized().code == CodeReadingSettings.Default
    val isPlainDefault: Boolean get() = normalized().plain == PlainReadingSettings.Default
    val isDefault: Boolean get() = isNovelDefault && isCodeDefault && isPlainDefault

    fun normalized() = copy(
        novel = novel.normalized(),
        code = code.normalized(),
        plain = plain.normalized(),
    )

    companion object {
        val Default = TextReadingSettings()
    }
}

internal data class ReadingState(
    val options: ReadingOptions = ReadingOptions(),
    val location: ReadingLocation = ReadingLocation(),
)
