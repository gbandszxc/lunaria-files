package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.lunariafiles.data.persistence.ImageReadingOptions
import com.github.gbandszxc.lunariafiles.domain.ImageModel
import com.github.gbandszxc.lunariafiles.domain.ImageSpread
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.externalEnabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType

@Composable
internal fun ImageToolbar(
    image: ImageModel,
    spread: ImageSpread,
    count: Int,
    options: ImageReadingOptions,
    pairFromIndex: Int,
    modeFocus: FocusRequester,
    filmstripFocus: FocusRequester,
    onFocus: (Boolean) -> Unit,
    onReadingOptionsChange: (ImageReadingOptions) -> Unit,
    onInfo: () -> Unit,
    onBack: () -> Unit,
) {
    val back = remember { FocusRequester() }
    val direction = remember { FocusRequester() }
    val pairing = remember { FocusRequester() }
    val info = remember { FocusRequester() }
    val pluginFocus = remember { FocusRequester() }
    val plugins = externalEnabledPlugins(PluginSurface.Image)
    var showPairing by remember { mutableStateOf(false) }
    val beforePlugin = if (options.doublePage) pairing else modeFocus
    val afterTool = if (plugins.isNotEmpty()) pluginFocus else info
    val beforeInfo = if (plugins.isNotEmpty()) pluginFocus else beforePlugin
    fun button(focus: FocusRequester, previous: FocusRequester, next: FocusRequester) =
        Modifier.focusRequester(focus).focusProperties {
            left = previous
            right = next
            up = FocusRequester.Cancel
            down = filmstripFocus
        }
    Row(
        Modifier.fillMaxWidth()
            .onFocusChanged { onFocus(it.hasFocus) }
            .focusGroup()
            .background(Brush.verticalGradient(listOf(TvColors.ScrimFallback, TvColors.Scrim, Color.Transparent)))
            .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        TvActionButton(
            icon = TvIcons.ArrowLeft,
            label = "返回",
            onClick = onBack,
            modifier = button(back, FocusRequester.Cancel, modeFocus),
        )
        Text(
            text = image.item.name,
            modifier = Modifier.weight(1f),
            color = TvColors.TextPrimary,
            style = TvType.sectionTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val pages = if (spread.isPair) "${spread.first + 1}–${spread.last + 1}" else "${spread.first + 1}"
        TvChip("$pages / $count", modifier = Modifier.background(TvColors.GlassOverlay, TvPillShape))
        TvActionButton(
            icon = if (options.doublePage) TvIcons.DoublePage else TvIcons.SinglePage,
            label = if (options.doublePage) "双页" else "单页",
            labelMode = TvLabelMode.OnFocus,
            contentDescription = if (options.doublePage) "双页，切换到单页" else "单页，切换到双页",
            selected = options.doublePage,
            onClick = { onReadingOptionsChange(options.copy(doublePage = !options.doublePage)) },
            modifier = button(modeFocus, back, if (options.doublePage) direction else afterTool),
        )
        if (options.doublePage) {
            TvActionButton(
                icon = if (options.rightToLeft) TvIcons.ReadFromRight else TvIcons.ReadFromLeft,
                label = if (options.rightToLeft) "右起" else "左起",
                labelMode = TvLabelMode.OnFocus,
                contentDescription = if (options.rightToLeft) "从右向左，切换到左起" else "从左向右，切换到右起",
                onClick = { onReadingOptionsChange(options.copy(rightToLeft = !options.rightToLeft)) },
                modifier = button(direction, modeFocus, pairing),
            )
            TvActionButton(
                icon = TvIcons.PagePair,
                label = "配对",
                labelMode = TvLabelMode.OnFocus,
                onClick = { showPairing = true },
                modifier = button(pairing, direction, afterTool),
            )
        }
        PluginActions(
            plugins, PluginSurface.Image, image.item.name, image.item.handle.path,
            button(pluginFocus, beforePlugin, info),
            media = StreamingMedia(image.source, image.item),
        )
        TvActionButton(
            icon = TvIcons.Info,
            label = "信息",
            onClick = onInfo,
            modifier = button(info, beforeInfo, FocusRequester.Cancel),
        )
    }
    if (showPairing) {
        ImagePairingDialog(
            options = options,
            currentPath = image.item.handle.path,
            pairFromIndex = pairFromIndex,
            onChange = onReadingOptionsChange,
            onDismiss = { showPairing = false },
        )
    }
}

@Composable
private fun ImagePairingDialog(
    options: ImageReadingOptions,
    currentPath: String,
    pairFromIndex: Int,
    onChange: (ImageReadingOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentFocus = remember { FocusRequester() }
    fun select(next: ImageReadingOptions) {
        onChange(next)
        onDismiss()
    }
    TvDialog(
        visible = true,
        title = "双页配对",
        titleTrailing = { Text("当前目录", color = TvColors.TextSecondary, style = TvType.meta) },
        width = 360.dp,
        onDismissRequest = onDismiss,
        content = {
            val cover = pairFromIndex < 0 && options.firstPageAlone
            val first = pairFromIndex < 0 && !options.firstPageAlone
            TvMenuItem(
                icon = if (cover) TvIcons.Check else TvIcons.SinglePage,
                label = "首图独立",
                selected = cover,
                modifier = Modifier.fillMaxWidth(),
                focusRequester = if (cover) currentFocus else null,
                onClick = { select(options.copy(firstPageAlone = true, pairFromPath = null)) },
            )
            TvMenuItem(
                icon = if (first) TvIcons.Check else TvIcons.DoublePage,
                label = "从首图配对",
                selected = first,
                modifier = Modifier.fillMaxWidth(),
                focusRequester = if (first) currentFocus else null,
                onClick = { select(options.copy(firstPageAlone = false, pairFromPath = null)) },
            )
            TvMenuItem(
                icon = if (pairFromIndex >= 0) TvIcons.Check else TvIcons.PagePair,
                label = "从当前页重新配对",
                trailing = if (pairFromIndex >= 0) "第 ${pairFromIndex + 1} 页起" else null,
                selected = pairFromIndex >= 0,
                modifier = Modifier.fillMaxWidth(),
                focusRequester = if (pairFromIndex >= 0) currentFocus else null,
                onClick = { select(options.copy(pairFromPath = currentPath)) },
            )
            LaunchedEffect(Unit) { currentFocus.requestFocus() }
        },
        actions = { TvActionButton(null, "取消", onDismiss, labelMode = TvLabelMode.Always) },
    )
}
