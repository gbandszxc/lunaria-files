package com.github.gbandszxc.lunariafiles.domain

import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.SourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileInfoTest {
    @Test
    fun `basic properties contain name, kind, size, path and location`() {
        val item = FileItem(
            name = "test_video.mp4",
            handle = FileHandle("local", SourceKind.Local, "/storage/emulated/0/Movies/test_video.mp4"),
            kind = FileKind.Video,
            size = 1024L * 1024L * 15L, // 15 MB
            modifiedAtMillis = 1700000000000L,
        )

        val info = FileInfoBuilder.build(item)

        assertEquals("test_video.mp4", info.title)
        assertTrue(info.basicProperties.any { it.label == "名称" && it.value == "test_video.mp4" })
        assertTrue(info.basicProperties.any { it.label == "类型" && it.value == "视频文件 (MP4)" })
        assertTrue(info.basicProperties.any { it.label == "大小" && it.value.contains("15.0 MB") })
        assertTrue(info.basicProperties.any { it.label == "路径" && it.value == "/storage/emulated/0/Movies/test_video.mp4" })
        assertTrue(info.basicProperties.any { it.label == "位置" && it.value == "本机存储" })
    }

    @Test
    fun `media properties merge extra and preview metadata`() {
        val item = FileItem(
            name = "song.flac",
            handle = FileHandle("smb:nas", SourceKind.Smb, "music/song.flac"),
            kind = FileKind.Audio,
            size = 30 * 1024 * 1024L,
            modifiedAtMillis = 1700000000000L,
        )
        val preview = PreviewMetadata(
            entries = listOf(
                PreviewMetadataEntry("时长", "03:45"),
                PreviewMetadataEntry("码率", "920 kbps"),
            )
        )
        val extra = listOf(
            FileProperty("采样率", "44.1 kHz"),
        )

        val info = FileInfoBuilder.build(
            item = item,
            sourceName = "客厅 NAS",
            previewMetadata = preview,
            extraMediaProperties = extra,
        )

        assertTrue(info.basicProperties.any { it.label == "位置" && it.value == "客厅 NAS" })
        assertTrue(info.mediaProperties.any { it.label == "采样率" && it.value == "44.1 kHz" })
        assertTrue(info.mediaProperties.any { it.label == "时长" && it.value == "03:45" })
        assertTrue(info.mediaProperties.any { it.label == "码率" && it.value == "920 kbps" })
    }
}
