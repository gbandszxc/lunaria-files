package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.CodeLanguage
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.domain.reader.BookFormat

object FileTypeDetector {
    private val image = setOf("jpg", "jpeg", "png", "webp", "gif")
    private val text = setOf(
        "txt", "text", "log", "md", "markdown", "rst", "csv", "tsv", "nfo",
        "lrc", "srt", "ass", "ssa", "vtt", "gitignore", "editorconfig",
    )
    private val textNames = setOf("readme", "license", "changelog", "dockerfile", "makefile")
    private val audio = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg")
    private val video = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "rmvb")

    fun detect(name: String, isDirectory: Boolean): FileKind {
        if (isDirectory) return FileKind.Directory
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            in image -> FileKind.Image
            in text -> FileKind.Text
            in audio -> FileKind.Audio
            in video -> FileKind.Video
            else -> when {
                BookFormat.of(name) != null || name.lowercase() in textNames -> FileKind.Text
                ext != "svg" && CodeLanguage.forFile(name) != CodeLanguage.Auto -> FileKind.Text
                else -> FileKind.Other
            }
        }
    }
}
