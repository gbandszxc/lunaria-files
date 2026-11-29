package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import java.util.Locale

data class VideoSubtitleMatch(val file: FileItem, val language: String?)

data class LoadedVideoSubtitle(val file: FileItem, val content: ExternalVideoSubtitle)

internal fun matchVideoSubtitles(video: FileItem, entries: List<FileItem>): List<VideoSubtitleMatch> {
    val directory = video.handle.path.substringBeforeLast('/', "")
    val stem = video.name.substringBeforeLast('.').lowercase(Locale.ROOT)
    val siblings = entries.filter {
        it.handle.sourceKey == video.handle.sourceKey && it.handle.path.substringBeforeLast('/', "") == directory
    }
    val longerVideoStems = siblings.asSequence()
        .filter { it.kind == FileKind.Video }
        .map { it.name.substringBeforeLast('.').lowercase(Locale.ROOT) }
        .filter { it.startsWith("$stem.") }
        .toSet()

    return siblings.asSequence()
        .filter { it.kind != FileKind.Directory && VideoSubtitleFormat.fromName(it.name) != null }
        .filter { file ->
            val subtitleStem = file.name.substringBeforeLast('.').lowercase(Locale.ROOT)
            subtitleStem == stem || (subtitleStem.startsWith("$stem.") && subtitleStem.length > stem.length + 1 &&
                longerVideoStems.none { subtitleStem == it || subtitleStem.startsWith("$it.") })
        }
        .sortedWith(compareBy<FileItem> { !it.name.substringBeforeLast('.').equals(stem, ignoreCase = true) }
            .thenBy { VideoSubtitleFormat.fromName(it.name)?.ordinal }
            .thenBy { it.name.lowercase(Locale.ROOT) }
            .thenBy { it.name })
        .map { file ->
            val suffix = file.name.substringBeforeLast('.').lowercase(Locale.ROOT).drop(stem.length)
            VideoSubtitleMatch(file, subtitleLanguage(suffix))
        }
        .toList()
}

private val subtitleTagSeparator = Regex("[^\\p{L}\\p{N}]+")

internal fun subtitleTags(suffix: String): List<String> = suffix.lowercase(Locale.ROOT)
    .split(subtitleTagSeparator).filter(String::isNotEmpty)

private val subtitleLanguages = buildMap {
    fun aliases(label: String, vararg tags: String) = tags.forEach { put(it, label) }
    aliases("简体中文", "chs", "sc", "hans", "zh-hans", "zh-cn", "zh-sg", "gb", "gbk", "gb2312", "gb18030", "简体", "简中", "简体中文")
    aliases("繁体中文", "cht", "tc", "hant", "zh-hant", "zh-tw", "zh-hk", "zh-mo", "big5", "big5hkscs", "繁体", "繁體", "繁中", "繁体中文", "繁體中文")
    aliases("中文", "zh", "chi", "zho", "cmn", "中文")
    aliases("英语", "en", "eng", "english", "英文", "英语")
    aliases("日语", "ja", "jpn", "jap", "japanese", "日文", "日语")
    aliases("韩语", "ko", "kor", "korean", "韩文", "韩语")
    aliases("法语", "fr", "fra", "fre", "french")
    aliases("德语", "de", "deu", "ger", "german")
    aliases("西班牙语", "es", "spa", "spanish")
    aliases("葡萄牙语", "pt", "por", "portuguese")
    aliases("俄语", "ru", "rus", "russian")
    aliases("意大利语", "it", "ita", "italian")
    aliases("泰语", "th", "tha", "thai")
    aliases("越南语", "vi", "vie", "vietnamese")
    aliases("简体中文 / 英语", "简英", "简英双语")
    aliases("繁体中文 / 英语", "繁英", "繁英双语")
}

internal fun subtitleLanguage(suffix: String): String? {
    val tags = subtitleTags(suffix)
    val languages = buildSet {
        var index = 0
        while (index < tags.size) {
            val token = tags[index++]
            val paired = tags.getOrNull(index)?.let { subtitleLanguages["$token-$it"] }
            if (paired != null) index++
            (paired ?: subtitleLanguages[token])?.let(::add)
        }
    }
    val specific = if ("简体中文" in languages || "繁体中文" in languages) languages - "中文" else languages
    return specific.takeIf { it.isNotEmpty() }?.joinToString(" / ")
}
