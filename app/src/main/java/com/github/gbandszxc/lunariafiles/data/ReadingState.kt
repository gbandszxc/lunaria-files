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
    val novelFontSp: Int = 16,
    val lineHeightPercent: Int = 155,
    val paragraphGapDp: Int = 8,
    val widthPercent: Int = 90,
    val wrapCode: Boolean = true,
    val showLineNumbers: Boolean = false,
    val novelDoublePage: Boolean = true,
    val novelPaper: NovelPaper = NovelPaper.Green,
) {
    fun normalized() = copy(
        novelFontSp = novelFontSp.coerceIn(12, 39),
        lineHeightPercent = lineHeightPercent.coerceIn(120, 220),
        paragraphGapDp = paragraphGapDp.coerceIn(0, 24),
        widthPercent = widthPercent.coerceIn(50, 100),
    )
}

internal data class ReadingState(
    val options: ReadingOptions = ReadingOptions(),
    val location: ReadingLocation = ReadingLocation(),
)
