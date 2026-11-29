package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.github.gbandszxc.lunariafiles.domain.mediaTrackLanguage
import java.util.Locale

internal data class EmbeddedVideoTrack(val id: String, val title: String, val language: String?)

@UnstableApi
internal data class Media3VideoTrack(val group: Tracks.Group, val index: Int, private val merged: Boolean) {
    val format: Format get() = group.getTrackFormat(index)
    val isSidecar: Boolean get() = merged && group.mediaTrackGroup.id.startsWith("1:")
    val sourceFormatId: String? get() = format.id
        ?.let { if (merged) it.removePrefix(if (isSidecar) "1:" else "0:") else it }
        ?.takeIf(String::isNotEmpty)
    val id: String get() {
        val groupId = group.mediaTrackGroup.id
        return "media3:${if (merged) groupId.removePrefix("0:") else groupId}:$index"
    }
    val selected: Boolean get() = group.isTrackSelected(index)

    fun choice(number: Int, label: String): EmbeddedVideoTrack {
        val title = format.label.orEmpty()
        return EmbeddedVideoTrack(id, title.ifBlank { "$label $number" }, embeddedTrackLanguage(title, format.language))
    }
}

@UnstableApi
internal fun Tracks.videoTracks(type: Int, merged: Boolean): List<Media3VideoTrack> = groups.flatMap { group ->
    if (group.type != type) emptyList()
    else (0 until group.length).filter { group.isTrackSupported(it) }.map { Media3VideoTrack(group, it, merged) }
}

@UnstableApi
internal fun Player.selectVideoTrack(type: Int, track: Media3VideoTrack?) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .clearOverridesOfType(type)
        .apply { if (track != null) setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index)) }
        .build()
}

internal fun embeddedTrackLanguage(title: String, language: String?): String? =
    mediaTrackLanguage(title) ?: language?.takeUnless { it.isBlank() || it.equals("und", ignoreCase = true) }?.let {
        mediaTrackLanguage(it) ?: Locale.forLanguageTag(it).getDisplayLanguage(Locale.SIMPLIFIED_CHINESE).ifBlank { it }
    }
