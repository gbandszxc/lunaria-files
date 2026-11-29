package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FileProperty(
    val label: String,
    val value: String,
)

data class FileInfoModel(
    val title: String,
    val basicProperties: List<FileProperty>,
    val mediaProperties: List<FileProperty> = emptyList(),
)

object FileInfoBuilder {
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    fun build(
        item: FileItem,
        sourceName: String? = null,
        previewMetadata: PreviewMetadata? = null,
        extraMediaProperties: List<FileProperty> = emptyList(),
    ): FileInfoModel {
        val basic = mutableListOf<FileProperty>()
        basic.add(FileProperty("名称", item.name))

        val kindDesc = when (item.kind) {
            FileKind.Directory -> "文件夹"
            FileKind.Image -> "图片文件"
            FileKind.Video -> "视频文件"
            FileKind.Audio -> "音频文件"
            FileKind.Text -> "文本文件"
            FileKind.Other -> "普通文件"
        }
        val ext = item.name.substringAfterLast('.', "").uppercase(Locale.ROOT)
        val typeText = if (item.kind == FileKind.Directory) kindDesc else if (ext.isNotBlank()) "$kindDesc ($ext)" else kindDesc
        basic.add(FileProperty("类型", typeText))

        item.size?.let { bytes ->
            val formatted = Formatters.size(bytes)
            val bytesStr = String.format(Locale.getDefault(), "%,d 字节", bytes)
            basic.add(FileProperty("大小", "$formatted ($bytesStr)"))
        }

        basic.add(FileProperty("路径", item.handle.path.ifBlank { "/" }))

        val srcDesc = sourceName ?: when {
            item.handle.sourceKey == "local" -> "本机存储"
            item.handle.sourceKey.startsWith("smb:") -> "网络共享 (${item.handle.sourceKey.removePrefix("smb:")})"
            else -> item.handle.sourceKey
        }
        basic.add(FileProperty("位置", srcDesc))

        item.modifiedAtMillis?.takeIf { it > 0 }?.let { time ->
            basic.add(FileProperty("修改时间", dateFormat.format(Date(time))))
        }

        val media = mutableListOf<FileProperty>()
        // 优先使用外部传入的精确元信息（如播放器实时提取的格式/分辨率/声道等）
        media.addAll(extraMediaProperties)

        // 结合 PreviewMetadata 中的元信息
        previewMetadata?.entries?.forEach { entry ->
            if (media.none { it.label == entry.label }) {
                media.add(FileProperty(entry.label, entry.value))
            }
        }

        return FileInfoModel(
            title = item.name,
            basicProperties = basic,
            mediaProperties = media,
        )
    }
}
