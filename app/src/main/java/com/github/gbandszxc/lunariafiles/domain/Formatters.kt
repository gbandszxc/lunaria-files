package com.github.gbandszxc.lunariafiles.domain

import java.text.DateFormat
import java.util.Date
import java.util.Locale

object Formatters {
    private val SIZE_UNITS = arrayOf("KB", "MB", "GB", "TB")
    private val dateFormats = ThreadLocal<Pair<Locale, DateFormat>>()

    fun size(bytes: Long?): String {
        if (bytes == null) return ""
        if (bytes < 1024) return "$bytes B"
        var value = bytes / 1024.0
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < SIZE_UNITS.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return "%.1f %s".format(value, SIZE_UNITS[unitIndex])
    }

    fun time(millis: Long?): String {
        if (millis == null || millis <= 0) return ""
        val locale = Locale.getDefault()
        val cached = dateFormats.get()
        val format = if (cached != null && cached.first == locale) {
            cached.second
        } else {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).also {
                dateFormats.set(locale to it)
            }
        }
        return format.format(Date(millis))
    }
}
