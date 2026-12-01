package com.github.gbandszxc.lunariafiles.plugins.danmaku

internal data class EpisodeQuery(val title: String, val season: String = "", val episode: String = "")

private val seasonEpisode = Regex("""(?i)(?<![a-z])S(\d{1,2})[\s._-]*E(\d{1,3})(?!\d)""")
private val episodeNumber = Regex("""(?i)(?:第\s*(\d{1,4})\s*[話话集]|(?:^|[\s._\[\]-])(?:E(?:P(?:ISODE)?)?|#)[\s._-]*(\d{1,4})(?!\d)|\[(\d{1,4})(?:v\d)?]|(?:^|[\s_-])(\d{1,3})(?:v\d)?(?=$|[\s._\[\]-]))""")
private val seasonFolder = Regex("""(?i)^(?:season\s*|s)(\d{1,2})$""")
private val seasonInTitle = Regex("""(?i)(?:\bseason\s*|\bs)(\d{1,2})\b|\b(\d{1,2})(?:st|nd|rd|th)\s+season|第\s*([一二三四五六七八九十\d]+)\s*[季期]""")
private val bracket = Regex("""\[[^]]+]""")
private val chineseTitle = Regex("""[\p{IsHan}][\p{IsHan}\p{IsHiragana}\p{IsKatakana}0-9 ·：:！!？?]{1,}""")

internal fun guessEpisode(name: String, path: String): EpisodeQuery {
    val stem = name.substringBeforeLast('.').replace('【', '[').replace('】', ']')
    val part = seasonEpisode.find(stem)
    val numbered = if (part == null) episodeNumber.find(stem) else null
    val episode = part?.groupValues?.get(2) ?: numbered?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty).orEmpty()
    val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
    val season = part?.groupValues?.get(1) ?: seasonFolder.matchEntire(parent)?.groupValues?.get(1)
    val prefix = stem.substring(0, part?.range?.first ?: numbered?.range?.first ?: stem.length)
    val plain = prefix.replace(bracket, "").trim(' ', '_', '-', '.')
    val bracketedTitle = bracket.findAll(prefix).drop(1).firstOrNull()?.value?.removeSurrounding("[", "]")
    val series = when {
        plain.isNotBlank() -> plain
        !bracketedTitle.isNullOrBlank() -> bracketedTitle
        seasonFolder.matches(parent) -> path.substringBeforeLast('/').substringBeforeLast('/', "").substringAfterLast('/')
        parent.isNotBlank() -> parent
        else -> chineseTitle.findAll(prefix).lastOrNull()?.value.orEmpty()
    }
    return EpisodeQuery(series.replace('.', ' ').replace('_', ' ').trim(), season?.toIntOrNull()?.toString().orEmpty(),
        episode.toIntOrNull()?.toString().orEmpty())
}

internal fun seasonNumber(title: String): Int? {
    val number = seasonInTitle.find(title)
        ?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty) ?: return null
    number.toIntOrNull()?.let { return it }
    val digits = "零一二三四五六七八九"
    if (number.length == 1 && number[0] in digits) return digits.indexOf(number[0])
    if ('十' !in number) return null
    val tens = number.substringBefore('十').firstOrNull()?.let(digits::indexOf) ?: 1
    val units = number.substringAfter('十').firstOrNull()?.let(digits::indexOf) ?: 0
    return tens * 10 + units
}
