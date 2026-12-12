package com.github.gbandszxc.lunariafiles.ui.preview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Precision
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.enabledPlugins
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import kotlinx.coroutines.flow.distinctUntilChanged

private val FilmstripHeight = 96.dp
private val FilmstripItemWidth = 112.dp
private val FilmstripFallbackIconSize = 32.dp

@Composable
private fun ImageLoadingIndicator(modifier: Modifier = Modifier) {
    Box(
        modifier
            .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
            .padding(TvSpacing.md),
    ) {
        TvSpinner(size = PreviewSpinnerSize)
    }
}

@Composable
fun ImageViewer(
    name: String,
    selectedPath: String,
    state: PreviewState,
    images: List<FileItem>,
    thumbnails: Map<String, java.io.File>,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (FileItem) -> Unit,
    onThumbnailVisible: (FileItem) -> Unit,
    onThumbnailHidden: (FileItem) -> Unit,
    onBack: () -> Unit,
) {
    var retryAttempt by remember(state.image) { mutableIntStateOf(0) }
    var loaded by remember(state.image, retryAttempt) { mutableStateOf(false) }
    var loadFailed by remember(state.image, retryAttempt) { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val imageRequest = remember(context, state.image, retryAttempt) {
        state.image?.let {
            ImageRequest.Builder(context)
                .data(it)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .allowHardware(false)
                .build()
        }
    }
    val viewerFocusRequester = remember { FocusRequester() }
    val selectedFilmFocusRequester = remember(selectedPath) { FocusRequester() }
    val imageBackFocus = remember { FocusRequester() }
    val imageInfoFocus = remember { FocusRequester() }
    val plugins = enabledPlugins(PluginSurface.Image)
    val pluginFocus = remember { FocusRequester() }
    val filmstripState = rememberLazyListState()
    val selectedFilmIndex = remember(images, selectedPath) { images.indexOfFirst { it.handle.path == selectedPath } }
    val filmstripFocus = if (selectedFilmIndex >= 0) selectedFilmFocusRequester else FocusRequester.Cancel
    val placeholder = images.getOrNull(selectedFilmIndex)?.let { thumbnails[MainViewModel.thumbKey(it)] }

    LaunchedEffect(controlsVisible, loadFailed) {
        if (!controlsVisible && !loadFailed) viewerFocusRequester.requestFocus()
    }
    LaunchedEffect(controlsVisible, selectedFilmIndex) {
        if (!controlsVisible) return@LaunchedEffect
        if (selectedFilmIndex < 0) {
            imageBackFocus.requestFocus()
        } else if (filmstripState.layoutInfo.visibleItemsInfo.none { it.index == selectedFilmIndex }) {
            filmstripState.scrollToItem(selectedFilmIndex)
        }
    }
    DisposableEffect(selectedFilmIndex, images) {
        val adjacent = listOfNotNull(
            images.getOrNull(selectedFilmIndex - 1),
            images.getOrNull(selectedFilmIndex + 1),
        )
        adjacent.forEach(onThumbnailVisible)
        onDispose { adjacent.forEach(onThumbnailHidden) }
    }
    LaunchedEffect(controlsVisible, filmstripState, images) {
        if (!controlsVisible) return@LaunchedEffect
        val heldItems = mutableMapOf<String, FileItem>()
        try {
            snapshotFlow { filmstripState.layoutInfo.visibleItemsInfo.map { it.index }.toSet() }
                .distinctUntilChanged()
                .collect { visibleIndices ->
                    val visibleItems = visibleIndices.mapNotNull(images::getOrNull)
                    val visibleKeys = visibleItems.mapTo(mutableSetOf()) { MainViewModel.thumbKey(it) }
                    (heldItems.keys - visibleKeys).forEach { key ->
                        heldItems.remove(key)?.let(onThumbnailHidden)
                    }
                    visibleItems.forEach { item ->
                        val key = MainViewModel.thumbKey(item)
                        heldItems.getOrPut(key) {
                            onThumbnailVisible(item)
                            item
                        }
                    }
                }
        } finally {
            heldItems.values.forEach(onThumbnailHidden)
        }
    }
    BackHandler(enabled = showInfoDialog || controlsVisible) {
        if (showInfoDialog) showInfoDialog = false else controlsVisible = false
    }
    val shortcuts = LocalAppShortcuts.current
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.ImageInfo)) { if (state.image != null) showInfoDialog = true }
            .focusRequester(viewerFocusRequester)
            .onPreviewKeyEvent { event ->
                val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                val keyCode = event.nativeKeyEvent.keyCode
                when {
                    event.type == KeyEventType.KeyUp && isOk && !controlsVisible && !loadFailed -> { controlsVisible = true; true }
                    event.type == KeyEventType.KeyDown && isOk && !controlsVisible && !loadFailed -> true
                    event.type == KeyEventType.KeyDown && !controlsVisible && shortcuts.matches(ShortcutAction.ImagePrevious, keyCode) -> {
                        onPrevious()
                        true
                    }
                    event.type == KeyEventType.KeyDown && !controlsVisible && shortcuts.matches(ShortcutAction.ImageNext, keyCode) -> {
                        onNext()
                        true
                    }
                    event.type == KeyEventType.KeyDown && controlsVisible && event.key == Key.Back -> {
                        controlsVisible = false
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        if (!loaded && placeholder != null) {
            AsyncImage(model = placeholder, contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        if (!loaded && placeholder == null && !loadFailed) ImageLoadingIndicator(Modifier.align(Alignment.Center))
        if (imageRequest != null) {
            key(state.image, retryAttempt) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = name,
                    modifier = Modifier.fillMaxSize().alpha(if (loaded) 1f else 0f),
                    contentScale = ContentScale.Fit,
                    onSuccess = { loaded = true },
                    onError = { loadFailed = true },
                )
            }
        }
        Box(
            Modifier.matchParentSize()
                .horizontalSwipe(onPrevious, onNext)
                .pointerInput(Unit) { detectTapGestures { controlsVisible = !controlsVisible } }
                .semantics {
                    contentDescription = "图片预览，点击显示控制栏，左右滑动切换图片"
                    onClick {
                        controlsVisible = !controlsVisible
                        true
                    }
                },
        )
        if (loadFailed) {
            PreviewErrorPanel("图片加载失败", Modifier.align(Alignment.Center), onInfo = { showInfoDialog = true }) {
                retryAttempt++
            }
        }
        PreviewControlsVisibility(visible = controlsVisible) {
            Column(Modifier.fillMaxSize()) {
                // 电影级顶部渐隐暗幕，彻底取消长条框套按钮
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.78f),
                                1f to Color.Transparent,
                            ),
                        )
                        .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvActionButton(
                        icon = TvIcons.ArrowLeft,
                        label = "返回",
                        onClick = onBack,
                        contentDescription = "返回",
                        modifier = Modifier.focusRequester(imageBackFocus).focusProperties {
                            left = FocusRequester.Cancel
                            right = imageInfoFocus
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                        },
                    )
                    Spacer(Modifier.width(TvSpacing.lg))
                    Text(
                        text = name,
                        modifier = Modifier.weight(1f),
                        color = TvColors.TextPrimary,
                        style = TvType.sectionTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(TvSpacing.md))
                    TvChip("${selectedFilmIndex + 1} / ${images.size}")
                    Spacer(Modifier.width(TvSpacing.md))
                    TvActionButton(
                        icon = TvIcons.Info,
                        label = "信息",
                        onClick = { showInfoDialog = true },
                        modifier = Modifier.focusRequester(imageInfoFocus).focusProperties {
                            left = imageBackFocus
                            right = if (plugins.isEmpty()) FocusRequester.Cancel else pluginFocus
                            up = FocusRequester.Cancel
                            down = filmstripFocus
                        },
                    )
                    PluginActions(plugins, PluginSurface.Image, name, selectedPath,
                        Modifier.padding(start = TvSpacing.sm).focusRequester(pluginFocus).focusProperties { left = imageInfoFocus; down = filmstripFocus },
                        media = state.image?.let { StreamingMedia(it.source, it.item) })
                }
                Spacer(Modifier.weight(1f))
                // 底部渐隐暗幕直接托举圆角缩略图胶卷，无多余外层边框
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.86f),
                            ),
                        )
                        .padding(top = TvSpacing.md, bottom = TvSpacing.md),
                ) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().height(FilmstripHeight),
                        state = filmstripState,
                        contentPadding = PaddingValues(horizontal = TvSpacing.xl, vertical = TvSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        items(images, key = { it.handle.sourceKey + it.handle.path }) { item ->
                            ImageFilmstripItem(
                                item = item,
                                thumbnail = thumbnails[MainViewModel.thumbKey(item)],
                                selected = item.handle.path == selectedPath,
                                focusRequester = if (item.handle.path == selectedPath) selectedFilmFocusRequester else null,
                                infoFocus = imageInfoFocus,
                                onSelect = { onSelect(item) },
                            )
                        }
                    }
                }
            }
        }
    }
    if (showInfoDialog) {
        val currentItem = images.firstOrNull { it.handle.path == selectedPath }
        if (currentItem != null) {
            FileInfoDialog(
                visible = true,
                info = FileInfoBuilder.build(item = currentItem),
                onDismissRequest = { showInfoDialog = false },
            )
        }
    }
}

@Composable
private fun ImageFilmstripItem(
    item: FileItem,
    thumbnail: java.io.File?,
    selected: Boolean,
    focusRequester: FocusRequester?,
    infoFocus: FocusRequester,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focusRequester) { focusRequester?.requestFocus() }
    Box(
        Modifier
            .width(FilmstripItemWidth)
            .fillMaxHeight()
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.Surface,
                idleRimColor = if (selected) TvColors.Accent else TvColors.OutlineVariant,
                idleRimWidth = if (selected) 1.5.dp else 0.75.dp,
                scaleOnFocus = 1.07f,
                focusFrameWidth = 2.dp,
                elevationShadow = true,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties { up = infoFocus }
            .focusable()
            .tvClickable(onClick = onSelect)
            .semantics { contentDescription = item.name },
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnail != null) {
            val context = LocalContext.current
            val request = remember(context, thumbnail) {
                ImageRequest.Builder(context)
                    .data(thumbnail)
                    .precision(Precision.INEXACT)
                    .allowHardware(false)
                    .transformations(FilmstripThumbnailCrop)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = TvIcons.Image,
                contentDescription = null,
                tint = if (focused) Color.White else TvColors.TextSecondary,
                modifier = Modifier.size(FilmstripFallbackIconSize),
            )
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(Color.Black.copy(alpha = 0.65f), TvPillShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "当前",
                    color = TvColors.Accent,
                    fontSize = 12.sp,
                )
            }
        }
    }
}
