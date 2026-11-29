package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.github.gbandszxc.lunariafiles.domain.subtitleLanguage
import java.util.Locale

internal data class EmbeddedVideoSubtitle(val id: String, val title: String, val language: String?)

@UnstableApi
internal data class Media3SubtitleTrack(val group: Tracks.Group, val index: Int) {
    val format: Format get() = group.getTrackFormat(index)
    val id: String get() = "media3:${group.mediaTrackGroup.id}:$index"
    val selected: Boolean get() = group.isTrackSelected(index)

    fun choice(number: Int): EmbeddedVideoSubtitle {
        val title = format.label.orEmpty()
        return EmbeddedVideoSubtitle(id, title.ifBlank { "字幕轨 $number" }, embeddedSubtitleLanguage(title, format.language))
    }
}

@UnstableApi
internal fun Tracks.subtitleTracks(): List<Media3SubtitleTrack> = groups.flatMap { group ->
    if (group.type != C.TRACK_TYPE_TEXT) emptyList()
    else (0 until group.length).filter { group.isTrackSupported(it) }.map { Media3SubtitleTrack(group, it) }
}

@UnstableApi
internal fun Player.selectSubtitleTrack(track: Media3SubtitleTrack?) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .apply { if (track != null) setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index)) }
        .build()
}

internal fun embeddedSubtitleLanguage(title: String, language: String?): String? =
    subtitleLanguage(title) ?: language?.takeUnless { it.isBlank() || it.equals("und", ignoreCase = true) }?.let {
        subtitleLanguage(it) ?: Locale.forLanguageTag(it).getDisplayLanguage(Locale.SIMPLIFIED_CHINESE).ifBlank { it }
    }
