package com.github.gbandszxc.lunariafiles.ui.preview

import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.enabledPlugins
import com.github.gbandszxc.lunariafiles.plugins.VideoPluginSession

import android.Manifest
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Precision
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.isExitConfirmed
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.data.VideoPlayMode
import com.github.gbandszxc.lunariafiles.data.persistence.PlaybackSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.VideoScreenshotSettings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.canManageLocalFiles
import com.github.gbandszxc.lunariafiles.domain.ExternalVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.FileProperty
import com.github.gbandszxc.lunariafiles.domain.LoadedVideoSubtitle
import com.github.gbandszxc.lunariafiles.domain.SavedVideoScreenshot
import com.github.gbandszxc.lunariafiles.domain.SharedMediaReader
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.domain.TimedTextCue
import com.github.gbandszxc.lunariafiles.domain.VideoSidecarMatch
import com.github.gbandszxc.lunariafiles.domain.mediaTrackLanguage
import com.github.gbandszxc.lunariafiles.domain.saveVideoScreenshot
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvChip
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.TvHintState
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvMenu
import com.github.gbandszxc.lunariafiles.ui.components.TvMenuItem
import com.github.gbandszxc.lunariafiles.ui.components.TvSeekBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.components.onShortcutKey
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvModalBlurController
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import io.github.peerless2012.ass.AssTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.roundToInt

private const val PreviewControlsFadeMs = 200
private val FilmstripHeight = 96.dp
private val FilmstripItemWidth = 112.dp
private val PreviewErrorFontSize = 27.sp
private val PreviewSpinnerSize = 36.dp
private val FilmstripFallbackIconSize = 32.dp
private const val DefaultTextLinesPerPage = 14

internal fun swipeStep(distance: Float, threshold: Float): Int = when {
    distance > threshold -> -1
    distance < -threshold -> 1
    else -> 0
}

internal fun Modifier.horizontalSwipe(onPrevious: () -> Unit, onNext: () -> Unit): Modifier = pointerInput(Unit) {
    var distance = 0f
    val threshold = 72.dp.toPx()
    detectHorizontalDragGestures(
        onDragStart = { distance = 0f },
        onDragCancel = { distance = 0f },
        onDragEnd = {
            when (swipeStep(distance, threshold)) {
                -1 -> onPrevious()
                1 -> onNext()
            }
            distance = 0f
        },
    ) { change, dragAmount ->
        change.consume()
        distance += dragAmount
    }
}

@Composable
private fun PreviewControlsVisibility(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    val durationMs = if (motionEnabled) PreviewControlsFadeMs else 0
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = durationMs, easing = TvMotion.expandEasing)),
        exit = fadeOut(animationSpec = tween(durationMillis = durationMs, easing = TvMotion.expandEasing)),
    ) {
        content()
    }
}

@Composable
private fun PreviewErrorPanel(
    message: String,
    modifier: Modifier = Modifier,
    onInfo: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
            .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Icon(
            imageVector = TvIcons.AlertTriangle,
            contentDescription = null,
            tint = TvColors.Error,
            modifier = Modifier.size(36.dp),
        )
        Text(
            text = message,
            color = TvColors.Error,
            style = TvType.body.copy(fontSize = PreviewErrorFontSize),
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            val retryFocus = remember { FocusRequester() }
            val infoFocus = remember { FocusRequester() }
            LaunchedEffect(retryFocus) { retryFocus.requestFocus() }
            Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
                TvActionButton(
                    icon = TvIcons.RefreshCw,
                    label = "重试",
                    onClick = onRetry,
                    labelMode = TvLabelMode.Always,
                    tone = TvActionTone.Primary,
                    contentDescription = "重试",
                    modifier = Modifier.focusRequester(retryFocus).focusProperties {
                        if (onInfo != null) right = infoFocus
                    },
                )
                if (onInfo != null) {
                    TvActionButton(
                        icon = TvIcons.Info,
                        label = "信息",
                        onClick = onInfo,
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier.focusRequester(infoFocus).focusProperties { left = retryFocus },
                    )
                }
            }
        }
    }
}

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

@Composable
fun TextPreview(name: String, state: PreviewState, onBack: () -> Unit) {
    val plugins = enabledPlugins(PluginSurface.Text)
    val pluginFocus = remember { FocusRequester() }
    var page by remember(state.text) { mutableIntStateOf(0) }
    var linesPerPage by remember(state.text) { mutableIntStateOf(DefaultTextLinesPerPage) }
    val pages = remember(state.text, linesPerPage) { textPages(state.text, linesPerPage) }
    val currentPage = page.coerceIn(0, pages.lastIndex)
    LaunchedEffect(pages.size) { page = page.coerceIn(0, pages.lastIndex) }
    val latestPage by rememberUpdatedState(currentPage)
    val latestPages by rememberUpdatedState(pages)
    val pageFocus = remember { FocusRequester() }
    val textBackFocus = remember { FocusRequester() }
    val prevPageFocus = remember { FocusRequester() }
    val nextPageFocus = remember { FocusRequester() }
    var bodyFocused by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    val textInfoFocus = remember { FocusRequester() }
    val shortcuts = LocalAppShortcuts.current
    BackHandler(enabled = showInfoDialog) { showInfoDialog = false }
    LaunchedEffect(state.loading, state.error) {
        if (state.loading) return@LaunchedEffect
        if (state.error != null) textBackFocus.requestFocus() else pageFocus.requestFocus()
    }
    Column(
        Modifier
            .fillMaxSize()
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.TextInfo)) { showInfoDialog = true }
            .tvBackdrop()
            .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.md),
    ) {
        // 无外框悬浮顶栏
        Row(
            Modifier.fillMaxWidth().height(TvSizes.toolbar),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvActionButton(
                icon = TvIcons.ArrowLeft,
                label = "返回",
                onClick = onBack,
                contentDescription = "返回",
                modifier = Modifier.focusRequester(textBackFocus).focusProperties {
                    right = textInfoFocus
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
            AutoWrapHint()
            Spacer(Modifier.width(TvSpacing.md))
            TvActionButton(
                icon = TvIcons.Info,
                label = "信息",
                onClick = { showInfoDialog = true },
                modifier = Modifier.focusRequester(textInfoFocus).focusProperties {
                    left = textBackFocus
                    right = if (plugins.isEmpty()) FocusRequester.Cancel else pluginFocus
                },
            )
            PluginActions(plugins, PluginSurface.Text, name, state.media?.item?.handle?.path.orEmpty(),
                Modifier.padding(start = TvSpacing.sm).focusRequester(pluginFocus).focusProperties { left = textInfoFocus; down = pageFocus }, media = state.media)
        }
        when {
            state.loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                TvSpinner(size = PreviewSpinnerSize)
            }
            state.error != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                PreviewErrorPanel(state.error)
            }
            else -> Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = TvSpacing.md)
                    .focusRequester(pageFocus)
                    .onFocusChanged { bodyFocused = it.isFocused }
                    .focusProperties { up = textBackFocus; down = prevPageFocus }
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        if (!bodyFocused) return@onPreviewKeyEvent false
                        val keyCode = event.nativeKeyEvent.keyCode
                        when {
                            shortcuts.matches(ShortcutAction.TextPageUp, keyCode) -> { page = (currentPage - 1).coerceAtLeast(0); true }
                            shortcuts.matches(ShortcutAction.TextPageDown, keyCode) -> { page = (currentPage + 1).coerceAtMost(pages.lastIndex); true }
                            else -> false
                        }
                    }
                    .horizontalSwipe(
                        onPrevious = { page = (latestPage - 1).coerceAtLeast(0) },
                        onNext = { page = (latestPage + 1).coerceAtMost(latestPages.lastIndex) },
                    ),
            ) {
                if (state.truncated) {
                    Text(
                        text = "仅显示前 1MB",
                        color = TvColors.Accent,
                        style = TvType.meta,
                    )
                    Spacer(Modifier.height(TvSpacing.sm))
                }
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .tvLuminousFocus(
                            shape = TvPanelShape,
                            focused = bodyFocused,
                            style = TvFocusStyle.OpticalFrame,
                            idleTint = TvColors.GlassPanel,
                            idleRimColor = TvColors.OutlineVariant,
                            idleRimWidth = 0.75.dp,
                            scaleOnFocus = 1f,
                            focusFrameWidth = 1.25.dp,
                            focusRingAlpha = 0.45f,
                            glowAlphaMultiplier = 0.25f,
                            elevationShadow = true,
                        )
                        .clip(TvPanelShape)
                        .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
                ) {
                    val lineHeightDp = with(LocalDensity.current) { TvType.body.lineHeight.toDp() }
                    val computedLinesPerPage = (maxHeight / lineHeightDp).toInt().coerceIn(6, 30)
                    SideEffect {
                        if (computedLinesPerPage != linesPerPage) linesPerPage = computedLinesPerPage
                    }
                    Column(Modifier.fillMaxSize()) {
                        pages[currentPage].forEach { line ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(
                                    text = "${line.number}",
                                    modifier = Modifier.width(48.dp),
                                    color = TvColors.TextMuted,
                                    style = TvType.body,
                                )
                                Text(
                                    text = line.text.ifEmpty { " " },
                                    modifier = Modifier.weight(1f),
                                    color = TvColors.TextPrimary,
                                    style = TvType.body,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(TvSpacing.md))
                // 右下角精致悬浮翻页胶囊，取代整行空旷带框长条
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Row(
                        Modifier
                            .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                            .padding(horizontal = TvSpacing.sm, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
                    ) {
                        TvActionButton(
                            icon = TvIcons.ChevronLeft,
                            label = "上一页",
                            onClick = { page = (currentPage - 1).coerceAtLeast(0) },
                            enabled = currentPage > 0,
                            compact = true,
                            modifier = Modifier.focusRequester(prevPageFocus).focusProperties {
                                up = textBackFocus
                                down = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = nextPageFocus
                            },
                        )
                        Text(
                            text = "${currentPage + 1} / ${pages.size}",
                            color = TvColors.TextSecondary,
                            style = TvType.meta,
                            modifier = Modifier.padding(horizontal = TvSpacing.xs),
                        )
                        TvActionButton(
                            icon = TvIcons.ChevronRight,
                            label = "下一页",
                            onClick = { page = (currentPage + 1).coerceAtMost(pages.lastIndex) },
                            enabled = currentPage < pages.lastIndex,
                            compact = true,
                            modifier = Modifier.focusRequester(nextPageFocus).focusProperties {
                                up = textBackFocus
                                down = FocusRequester.Cancel
                                left = prevPageFocus
                                right = FocusRequester.Cancel
                            },
                        )
                    }
                }
            }
        }
    }
    if (showInfoDialog) {
        val bytes = state.text.toByteArray(Charsets.UTF_8).size.toLong()
        val textItem = FileItem(
            name = name,
            handle = FileHandle("", SourceKind.Local, name),
            kind = FileKind.Text,
            size = bytes,
            modifiedAtMillis = null,
        )
        val textLines = state.text.lines().size
        val textChars = state.text.length
        val extraProps = listOf(
            FileProperty("行数", "$textLines 行"),
            FileProperty("字数", "$textChars 字"),
            FileProperty("编码", "UTF-8"),
        )
        FileInfoDialog(
            visible = true,
            info = FileInfoBuilder.build(
                item = textItem,
                extraMediaProperties = extraProps,
            ),
            onDismissRequest = { showInfoDialog = false },
        )
    }
}

@Composable
private fun AutoWrapHint() {
    Row(
        modifier = Modifier
            .tvLiquidGlass(TvPillShape, TvColors.GlassItem, drawRim = false)
            .padding(horizontal = TvSpacing.md, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.xs),
    ) {
        Icon(
            imageVector = TvIcons.WrapText,
            contentDescription = null,
            tint = TvColors.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "自动换行",
            color = TvColors.TextSecondary,
            style = TvType.caption,
            maxLines = 1,
        )
    }
}

internal data class NumberedLine(val number: Int, val text: String)

internal fun textPages(text: String, linesPerPage: Int = 14): List<List<NumberedLine>> =
    text.split('\n').mapIndexed { index, line -> NumberedLine(index + 1, line.trimEnd('\r')) }
        .chunked(linesPerPage).ifEmpty { listOf(listOf(NumberedLine(1, ""))) }

@Composable
fun VideoPreview(
    name: String,
    selectedPath: String,
    state: PreviewState,
    videos: List<FileItem>,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (FileItem) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    seekStepSeconds: Int = 10,
    decoderPreference: VideoDecoderPreference = VideoDecoderPreference.Smart,
    onSavePosition: ((FileItem, Long, Long?) -> Unit)? = null,
    playMode: VideoPlayMode = VideoPlayMode.Off,
    onPlayModeChange: (VideoPlayMode) -> Unit = {},
) {
    VideoPreviewHost(
        name = name,
        selectedPath = selectedPath,
        state = state,
        videos = videos,
        onPrevious = onPrevious,
        onNext = onNext,
        onSelect = onSelect,
        onBack = onBack,
        onRetry = onRetry,
        seekStepSeconds = seekStepSeconds,
        decoderPreference = decoderPreference,
        onSavePosition = onSavePosition,
        playMode = playMode,
        onPlayModeChange = onPlayModeChange,
    )
}

@Composable
internal fun VideoPreviewHost(
    name: String,
    selectedPath: String,
    state: PreviewState,
    videos: List<FileItem>,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (FileItem) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    seekStepSeconds: Int = 10,
    decoderPreference: VideoDecoderPreference = VideoDecoderPreference.Smart,
    onSavePosition: ((FileItem, Long, Long?) -> Unit)? = null,
    playMode: VideoPlayMode = VideoPlayMode.Off,
    onPlayModeChange: (VideoPlayMode) -> Unit = {},
    saveScreenshot: (suspend (android.content.Context, android.graphics.Bitmap, VideoScreenshotSettings) -> SavedVideoScreenshot)? = null,
) {
    var lastBackAt by remember(selectedPath) { mutableLongStateOf(0L) }
    var showEpisodes by remember(selectedPath) { mutableStateOf(false) }
    val hint = key(selectedPath) { rememberTvHintState() }
    val loadingFocus = remember { FocusRequester() }
    val fallbackEpisodeFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val showFallbackEpisodeButton = videos.isNotEmpty() && (state.loading || state.error != null || state.media == null)

    fun confirmExit() {
        val now = SystemClock.elapsedRealtime()
        if (isExitConfirmed(lastBackAt, now)) {
            lastBackAt = 0L
            onBack()
        } else {
            lastBackAt = now
            hint.show("再按一次返回退出播放")
        }
    }

    fun openEpisodes() {
        if (videos.isEmpty()) return
        lastBackAt = 0L
        hint.clear()
        showEpisodes = true
    }

    fun playNextEpisode(): Boolean {
        val current = videos.indexOfFirst { it.handle.path == selectedPath }
        if (current < 0) return false
        val next = videos.getOrNull(current + 1) ?: return false
        onSelect(next)
        return true
    }

    val shortcuts = LocalAppShortcuts.current
    BackHandler(onBack = ::confirmExit)
    Box(Modifier.fillMaxSize().onShortcutKey(shortcuts.keyCode(ShortcutAction.VideoEpisodes), ::openEpisodes)) {
        when {
            state.loading -> Box(
                Modifier.fillMaxSize().background(Color.Black).focusRequester(loadingFocus).focusable(),
                contentAlignment = Alignment.Center,
            ) {
                TvSpinner(size = PreviewSpinnerSize)
            }
            state.error != null -> VideoErrorPanel(
                message = state.error,
                retryFocus = retryFocus,
                episodesFocus = if (showFallbackEpisodeButton) fallbackEpisodeFocus else FocusRequester.Cancel,
                onBack = ::confirmExit,
                onRetry = onRetry,
            )
            state.media != null -> VideoPlayer(
                name = name,
                media = state.media,
                automaticSubtitle = state.videoSubtitle,
                subtitleMatches = state.videoSubtitleMatches,
                audioMatches = state.videoAudioMatches,
                onPrevious = onPrevious,
                onNext = onNext,
                onBack = ::confirmExit,
                onOpenEpisodes = ::openEpisodes,
                playMode = playMode,
                onPlayModeChange = onPlayModeChange,
                onPlayNextEpisode = ::playNextEpisode,
                isCurrentVideo = state.media.item.handle.path == selectedPath,
                seekStepSeconds = seekStepSeconds,
                decoderPreference = decoderPreference,
                startPositionMs = state.videoPositionMs,
                onSavePosition = onSavePosition,
                hint = hint,
                saveScreenshot = saveScreenshot,
            )
            else -> Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                PreviewErrorPanel("没有可用的视频")
            }
        }
        if (showFallbackEpisodeButton) {
            TvActionButton(
                icon = TvIcons.List,
                label = "选集",
                onClick = ::openEpisodes,
                labelMode = TvLabelMode.Always,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md)
                    .focusRequester(fallbackEpisodeFocus)
                    .focusProperties {
                        down = if (!state.loading && state.error != null) retryFocus else FocusRequester.Cancel
                    },
            )
        }
        LaunchedEffect(state.loading, state.error, showFallbackEpisodeButton) {
            when {
                !state.loading && state.error != null -> retryFocus.requestFocus()
                showFallbackEpisodeButton -> fallbackEpisodeFocus.requestFocus()
                state.loading -> loadingFocus.requestFocus()
                else -> Unit
            }
        }
        TvHintHost(hint, Modifier.align(Alignment.BottomCenter).padding(bottom = TvSpacing.xxl))
    }
    if (showEpisodes) {
        MediaQueueMenu(
            title = "选集",
            entries = videos,
            selectedPath = selectedPath,
            itemIcon = TvIcons.Film,
            onDismiss = { showEpisodes = false },
            toggleKeyCode = shortcuts.keyCode(ShortcutAction.VideoEpisodes),
        ) { item ->
            showEpisodes = false
            if (item.handle.path != selectedPath) onSelect(item)
        }
    }
}

@Composable
internal fun MediaQueueMenu(
    title: String,
    entries: List<FileItem>,
    selectedPath: String,
    itemIcon: ImageVector,
    onDismiss: () -> Unit,
    toggleKeyCode: Int? = android.view.KeyEvent.KEYCODE_MENU,
    onSelect: (FileItem) -> Unit,
) {
    val currentIndex = entries.indexOfFirst { it.handle.path == selectedPath }
    val initialFocusIndex = currentIndex.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialFocusIndex)
    val initialFocus = remember { FocusRequester() }
    TvMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        width = 340.dp,
        slideFromStart = true,
        toggleKeyCode = toggleKeyCode,
    ) {
        Text(
            text = title,
            modifier = Modifier.padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
            color = TvColors.TextPrimary,
            style = TvType.sectionTitle,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(TvSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(TvSpacing.xs),
        ) {
            itemsIndexed(entries, key = { _, item -> item.handle.path }) { index, item ->
                TvMenuItem(
                    icon = if (index == currentIndex) TvIcons.Check else itemIcon,
                    label = item.name,
                    selected = index == currentIndex,
                    trailing = "当前".takeIf { index == currentIndex },
                    onClick = { onSelect(item) },
                    modifier = Modifier.fillMaxWidth().focusProperties {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        if (index == 0) up = FocusRequester.Cancel
                        if (index == entries.lastIndex) down = FocusRequester.Cancel
                    },
                    focusRequester = initialFocus.takeIf { index == initialFocusIndex },
                    labelOverflow = TextOverflow.Ellipsis,
                )
            }
        }
        LaunchedEffect(Unit) {
            repeat(5) {
                withFrameNanos {}
                if (initialFocus.requestFocus()) return@LaunchedEffect
            }
        }
    }
}

@Composable
private fun VideoErrorPanel(
    message: String,
    retryFocus: FocusRequester,
    episodesFocus: FocusRequester,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    val backFocus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .tvLiquidGlass(TvPanelShape, TvColors.GlassOverlay, elevationShadow = true)
                .padding(horizontal = TvSpacing.huge, vertical = TvSpacing.xxxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(TvSpacing.xl),
        ) {
            Icon(
                imageVector = TvIcons.AlertTriangle,
                contentDescription = null,
                tint = TvColors.Error,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = message,
                color = TvColors.Error,
                style = TvType.body,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
                TvActionButton(
                    icon = TvIcons.RefreshCw,
                    label = "重试",
                    onClick = onRetry,
                    labelMode = TvLabelMode.Always,
                    tone = TvActionTone.Primary,
                    contentDescription = "重试",
                    modifier = Modifier.focusRequester(retryFocus).focusProperties {
                        left = FocusRequester.Cancel
                        right = backFocus
                        up = episodesFocus
                        down = FocusRequester.Cancel
                    },
                )
                TvActionButton(
                    icon = TvIcons.ArrowLeft,
                    label = "返回",
                    onClick = onBack,
                    labelMode = TvLabelMode.Always,
                    contentDescription = "返回",
                    modifier = Modifier.focusRequester(backFocus).focusProperties {
                        left = retryFocus
                        right = FocusRequester.Cancel
                        up = episodesFocus
                        down = FocusRequester.Cancel
                    },
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
internal enum class VideoScaleMode(
    val label: String,
    val resizeMode: Int,
    val targetRatio: Float? = null,
) {
    Fit("适应屏幕", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    Fill("铺满屏幕", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    Stretch("拉伸全屏", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    Original("原始比例", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    Ratio16x9("16:9", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 16f / 9f),
    Ratio4x3("4:3", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, 4f / 3f),
    ;

    fun next(): VideoScaleMode = entries[(ordinal + 1) % entries.size]
}

internal fun effectiveVideoScaleMode(mode: VideoScaleMode, size: VideoSize): VideoScaleMode =
    if (mode == VideoScaleMode.Original && (size.width <= 0 || size.height <= 0)) VideoScaleMode.Fit else mode

private data class VideoAttempt(
    val route: DecoderRoute = DecoderRoute(),
    val positionMs: Long = 0,
    val playWhenReady: Boolean = true,
    val audioFile: FileItem? = null,
    val originalRoute: DecoderRoute = route,
    val previousAudioFile: FileItem? = null,
    val rememberRoute: Boolean = false,
)

@OptIn(UnstableApi::class)
private class VideoExoPlayerPool(private val context: Context) {
    var stats = VideoPlaybackStats()
        private set
    private var key: Triple<Boolean, VideoDecoder, Boolean>? = null
    private var player: ExoPlayer? = null
    private val pendingResources = mutableListOf<AutoCloseable>()

    fun acquire(isLocal: Boolean, decoder: VideoDecoder, preferFfmpegAudio: Boolean): ExoPlayer {
        val targetKey = Triple(isLocal, decoder, preferFfmpegAudio)
        player?.takeIf { key == targetKey }?.let { return it }
        stats = VideoPlaybackStats()
        val created = createVideoExoPlayer(context, isLocal, decoder, preferFfmpegAudio, stats)
        key = targetKey
        player = created
        return created
    }

    fun detach() {
        key = null
        player = null
    }

    fun current(): ExoPlayer? = player

    fun deferRelease(resources: List<AutoCloseable>) {
        if (resources.isNotEmpty()) pendingResources += resources
    }

    fun flushPendingResources(activePlayer: ExoPlayer) {
        if (pendingResources.isEmpty()) return
        val toClose = pendingResources.toList()
        pendingResources.clear()
        activePlayer.createMessage { _, _ ->
            toClose.forEach { runCatching { it.close() } }
        }.setLooper(activePlayer.playbackLooper).send()
    }

    fun drainPendingResourcesNow() {
        if (pendingResources.isEmpty()) return
        val toClose = pendingResources.toList()
        pendingResources.clear()
        toClose.forEach { runCatching { it.close() } }
    }

    fun release() {
        val existing = player
        key = null
        player = null
        existing?.release()
        drainPendingResourcesNow()
    }
}

private fun Player.replayVideo(seekCoordinator: VideoSeekCoordinator) {
    seekCoordinator.reset()
    seekTo(0L)
    play()
}

@Composable
@OptIn(UnstableApi::class)
private fun VideoPlayer(
    name: String,
    media: StreamingMedia,
    automaticSubtitle: LoadedVideoSubtitle?,
    subtitleMatches: List<VideoSidecarMatch>,
    audioMatches: List<VideoSidecarMatch>,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onOpenEpisodes: () -> Unit,
    playMode: VideoPlayMode,
    onPlayModeChange: (VideoPlayMode) -> Unit,
    onPlayNextEpisode: () -> Boolean,
    isCurrentVideo: Boolean,
    seekStepSeconds: Int,
    decoderPreference: VideoDecoderPreference,
    startPositionMs: Long,
    onSavePosition: ((FileItem, Long, Long?) -> Unit)?,
    hint: TvHintState,
    saveScreenshot: (suspend (android.content.Context, android.graphics.Bitmap, VideoScreenshotSettings) -> SavedVideoScreenshot)? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val blurController = LocalTvModalBlurController.current
    val shortcuts = LocalAppShortcuts.current
    // 防止视频播放页弹出文件信息窗时 SurfaceView 与根 RenderEffect.blur 合成闪黑
    DisposableEffect(blurController) {
        blurController?.suspendBlur = true
        onDispose { blurController?.suspendBlur = false }
    }

    val sharedMediaReader = remember(media) {
        if (media.source is LocalFileSource) null else SharedMediaReader(media)
    }
    DisposableEffect(sharedMediaReader) {
        onDispose { sharedMediaReader?.closeAsync() }
    }

    val mayUseAss = remember(media, subtitleMatches) {
        media.item.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("mkv", "webm") ||
            subtitleMatches.any {
                val ext = it.file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                ext == "ass" || ext == "ssa"
            }
    }
    LaunchedEffect(mayUseAss) {
        if (mayUseAss) withContext(Dispatchers.IO) { AssFontCache.warmUp(context.resources) }
    }

    var selectedSubtitle by remember(media) { mutableStateOf<LoadedVideoSubtitle?>(null) }
    var requestedEmbeddedId by remember(media) { mutableStateOf<String?>(null) }
    var trackPicker by remember(media) { mutableStateOf<VideoTrackKind?>(null) }
    var requestedAudioId by remember(media) { mutableStateOf<String?>(null) }
    var requestedAudioIndex by remember(media) { mutableStateOf<Int?>(null) }
    var manualAudioMatches by remember(media) { mutableStateOf(emptyList<VideoSidecarMatch>()) }
    val availableAudioFiles = audioMatches + manualAudioMatches
    var audioSwitchFailed by remember(media) { mutableStateOf(false) }
    val activeSubtitle = selectedSubtitle ?: automaticSubtitle.takeIf { requestedEmbeddedId == null }
    val subtitle = activeSubtitle?.content
    val plainCues = (subtitle as? ExternalVideoSubtitle.Plain)?.cues.orEmpty()
    val styledScript = (subtitle as? ExternalVideoSubtitle.Styled)?.script
    val assSubtitles = remember(media) { AssSubtitles(context.resources) }
    val sidecarLoadMutex = remember(assSubtitles) { Mutex() }
    DisposableEffect(assSubtitles) { onDispose { assSubtitles.release() } }
    val sidecarTrack = key(assSubtitles, styledScript) {
        val loaded by produceState<AssTrack?>(null) {
            if (styledScript != null) value = sidecarLoadMutex.withLock {
                withContext(Dispatchers.IO) { assSubtitles.sidecar(styledScript) }
            }
        }
        loaded
    }
    val decoders = remember(media, decoderPreference) { decoderPreference.decoderOrder(media) }
    val initialPositionMs = remember(media) { startPositionMs }
    val playbackHint = remember(media, decoderPreference) { SmartPlaybackHints.initial(media.item, decoders) }
    var currentAttempt by remember(media, decoderPreference) {
        mutableStateOf(VideoAttempt(route = playbackHint.route, positionMs = initialPositionMs))
    }
    val attempt = currentAttempt
    val decoder = decoders[attempt.route.index]
    val externalAudio = remember(media, attempt.audioFile) { attempt.audioFile?.let { StreamingMedia(media.source, it) } }
    val trackBitrates = remember(media, decoderPreference, attempt) { VideoTrackBitrates() }
    val readMpvSubtitles = decoder == VideoDecoder.Mpv &&
        media.item.name.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("mkv", "webm")
    val isLocal = media.source is LocalFileSource
    val exoPool = remember(context) { VideoExoPlayerPool(context) }
    DisposableEffect(exoPool) {
        onDispose { exoPool.release() }
    }
    val playerResources = remember(media, decoderPreference, attempt) { mutableListOf<AutoCloseable>() }
    val player: Player = remember(media, decoderPreference, attempt) {
        when (decoder) {
            VideoDecoder.Mpv -> {
                exoPool.detach()
                MpvVideoPlayer(
                    context = context,
                    stream = media,
                    useExternalSubtitles = subtitle != null || readMpvSubtitles,
                    externalAudio = externalAudio,
                    sharedReader = sharedMediaReader,
                    tryHardware = attempt.route.mpvHardware,
                    knownEightBit = attempt.route.knownEightBit,
                )
            }
            else -> exoPool.acquire(isLocal, decoder, attempt.route.preferFfmpegAudio)
        }
    }
    val stats = if (player is ExoPlayer) exoPool.stats else null
    var playing by remember(player, media, attempt) { mutableStateOf(false) }
    var keepScreenOn by remember(player, media, attempt) { mutableStateOf(false) }
    var duration by remember(player, media, attempt) { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var error by remember(media, decoderPreference) { mutableStateOf<String?>(null) }
    var ready by remember(player, media, attempt) { mutableStateOf(false) }
    var renderedFrame by remember(player, media, attempt) { mutableStateOf(false) }
    val savePositionCallback by rememberUpdatedState(onSavePosition)
    var lastSavedPositionMs by remember(media) { mutableLongStateOf(initialPositionMs) }
    var resumePromptDismissed by remember(media) { mutableStateOf(false) }
    val subtitleResources = remember(player, media, attempt) { mutableListOf<AutoCloseable>() }
    val subtitleReader = remember(player, media, attempt) {
        if (readMpvSubtitles) {
            createVideoSubtitleReader(context, media, assSubtitles, subtitleResources, sharedMediaReader)
        } else null
    }
    val textPlayer = subtitleReader ?: player as? ExoPlayer
    var textTracks by remember(textPlayer, media, attempt) { mutableStateOf(Tracks.EMPTY) }
    var embeddedCues by remember(textPlayer, media, attempt) { mutableStateOf(CueGroup.EMPTY_TIME_ZERO) }
    var readerFailed by remember(subtitleReader) { mutableStateOf(false) }
    var readerReady by remember(subtitleReader) { mutableStateOf(false) }
    var mediaTracks by remember(player, media, attempt) { mutableStateOf(Tracks.EMPTY) }
    // 单视频轨即使超出平台能力，回退 libmpv 时也能保留容器报告的色彩信息。
    var sourceVideo by remember(media) { mutableStateOf(playbackHint.video) }
    var mpvTracks by remember(player) { mutableStateOf(emptyList<EmbeddedVideoTrack>()) }
    var mpvSelectedId by remember(player) { mutableStateOf<String?>(null) }
    var mpvAudioTracks by remember(player) { mutableStateOf(emptyList<EmbeddedVideoTrack>()) }
    var mpvSelectedAudioId by remember(player) { mutableStateOf<String?>(null) }
    var mpvExternalAudioSelected by remember(player) { mutableStateOf(false) }
    var videoSize by remember(player, media, attempt) { mutableStateOf(VideoSize.UNKNOWN) }
    var controlsVisible by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showPlayModeDialog by remember { mutableStateOf(false) }
    var isEnded by remember(player, media, attempt) { mutableStateOf(false) }
    val seekScope = rememberCoroutineScope()
    val seekCoordinator = remember(player, seekScope) {
        VideoSeekCoordinator(
            backend = object : SeekBackend {
                override val currentPositionMs: Long
                    get() = player.currentPosition.coerceAtLeast(0L)
                override val durationMs: Long
                    get() = player.duration.takeIf { it > 0L } ?: 0L
                override val isSeekable: Boolean
                    get() = player.isCurrentMediaItemSeekable

                override fun seekTo(positionMs: Long) {
                    player.seekTo(positionMs)
                }

                override fun scrubTo(positionMs: Long) {
                    if (player is MpvVideoPlayer) player.seekScrub(positionMs) else player.seekTo(positionMs)
                }

                override fun setScrubbing(enabled: Boolean) {
                    if (player is ExoPlayer && player.isScrubbingModeEnabled != enabled) {
                        player.isScrubbingModeEnabled = enabled
                    }
                }
            },
            scope = seekScope,
        )
    }
    DisposableEffect(seekCoordinator, media, attempt) {
        onDispose { seekCoordinator.reset() }
    }
    var scaleMode by remember { mutableStateOf(VideoScaleMode.Fit) }
    val playerFocus = remember { FocusRequester() }
    val restartFocus = remember { FocusRequester() }
    val prevFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val rewind10Focus = remember { FocusRequester() }
    val forward10Focus = remember { FocusRequester() }
    val nextFocus = remember { FocusRequester() }
    val playModeFocus = remember { FocusRequester() }
    val speedFocus = remember { FocusRequester() }
    val modeFocus = remember { FocusRequester() }
    val seekFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val episodesFocus = remember { FocusRequester() }
    val audioFocus = remember { FocusRequester() }
    val subtitleFocus = remember { FocusRequester() }
    val screenshotFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val lastControlsButton = remember { mutableStateOf(playFocus) }
    val videoPlugins = enabledPlugins(PluginSurface.Video)
    val externalPlugins = videoPlugins.filter { it.openVideo == null }
    val sessions = videoPlugins.mapNotNull { plugin ->
        plugin.openVideo?.let { create -> key(plugin.id) { remember(media) { create(media) } } }
    }
    val pluginFocus = remember(sessions) { sessions.map { FocusRequester() } }
    var openPlugin by remember(sessions) { mutableStateOf<VideoPluginSession?>(null) }
    val extensionFocus = remember { FocusRequester() }

    fun reportPosition(positionMs: Long) {
        val save = savePositionCallback ?: return
        if (lastSavedPositionMs != positionMs) {
            save(media.item, positionMs, player.duration.takeIf { it > 0L })
            lastSavedPositionMs = positionMs
        }
    }

    fun savePosition() {
        if (currentAttempt != attempt || error != null) return
        if (player.playbackState == Player.STATE_ENDED) {
            reportPosition(0L)
        } else if (renderedFrame && player.isCurrentMediaItemSeekable) {
            reportPosition(player.currentPosition.takeIf { it >= 1_000 } ?: 0L)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { savePosition() }
    LaunchedEffect(player, media, attempt, onSavePosition != null) {
        if (onSavePosition == null) return@LaunchedEffect
        while (true) {
            delay(5_000)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) onPlayerMainThread { savePosition() }
        }
    }

    fun retryOrShowError(message: String, failure: PlaybackFailure, failedFormat: Format? = null) {
        if (currentAttempt != attempt) return
        val exo = player as? ExoPlayer
        val video = exo?.videoFormat ?: mediaTracks.videoTracks(C.TRACK_TYPE_VIDEO, externalAudio != null)
            .firstOrNull { it.selected }?.format
        val next = attempt.route.next(
            decoders, failure,
            allowMpvHardware = video?.isHighBitDepthOrHdr() != true,
            knownEightBit = video?.colorInfo?.lumaBitdepth == 8,
            canRetryAudio = failure == PlaybackFailure.Audio && stats?.usingFfmpeg != true &&
                (failedFormat ?: exo?.audioFormat)?.sampleMimeType?.let(FfmpegLibrary::supportsFormat) == true,
            videoAlreadySoftware = stats?.lastVideoHardware == false,
        )
        playbackDebug("failure=$failure current=$decoder next=$next")
        val resumePlaying = player.playWhenReady
        val resumePosition = if (!resumePlaying && externalAudio != null && player is MpvVideoPlayer && !player.externalAudioSelected) {
            attempt.positionMs
        } else player.currentPosition
        if (next != null) {
            val rememberRoute = decoder == VideoDecoder.Smart && externalAudio == null &&
                (failure == PlaybackFailure.NoVideoDecoder || failure == PlaybackFailure.Container)
            currentAttempt = attempt.copy(
                route = next, positionMs = resumePosition, playWhenReady = resumePlaying, rememberRoute = rememberRoute,
            )
            player.pause()
        } else if (attempt.audioFile != null) {
            currentAttempt = VideoAttempt(
                route = attempt.originalRoute,
                positionMs = resumePosition,
                playWhenReady = resumePlaying,
                audioFile = attempt.previousAudioFile,
            )
            audioSwitchFailed = true
            player.pause()
        } else {
            if (decoderPreference == VideoDecoderPreference.Smart) SmartPlaybackHints.forget(media.item)
            error = message
            player.stop()
        }
    }

    fun switchExternalAudio(file: FileItem?, previousFile: FileItem? = null) {
        val original = if (attempt.audioFile == null) attempt.route else attempt.originalRoute
        currentAttempt = VideoAttempt(attempt.route, player.currentPosition, player.playWhenReady, file, original, previousFile)
        audioSwitchFailed = false
        player.pause()
    }

    LaunchedEffect(audioSwitchFailed) {
        if (audioSwitchFailed) {
            delay(3_500)
            audioSwitchFailed = false
        }
    }

    // 切换连播方式不重建播放器。手动切集读取进度期间，旧视频的结束事件不能再切一次。
    val continuePlayback by rememberUpdatedState {
        when {
            !isCurrentVideo || currentAttempt != attempt || error != null -> false
            playMode == VideoPlayMode.Sequential -> onPlayNextEpisode()
            playMode == VideoPlayMode.RepeatOne -> {
                player.replayVideo(seekCoordinator)
                true
            }
            else -> false
        }
    }

    DisposableEffect(player, media, attempt) {
        val startedAt = SystemClock.elapsedRealtime()
        playbackDebug("start local=$isLocal decoder=$decoder route=${attempt.route}")
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(newVideoSize: VideoSize) {
                videoSize = newVideoSize
            }

            override fun onTracksChanged(tracks: Tracks) {
                mediaTracks = tracks
                if (player !is ExoPlayer || currentAttempt != attempt) return
                tracks.groups.singleOrNull { it.type == C.TRACK_TYPE_VIDEO }?.takeIf { it.length == 1 }
                    ?.let { sourceVideo = it.getTrackFormat(0) }
                if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                    retryOrShowError("当前设备无法解码此视频", PlaybackFailure.NoVideoDecoder)
                } else if (externalAudio != null && tracks.containsType(C.TRACK_TYPE_VIDEO) &&
                    tracks.videoTracks(C.TRACK_TYPE_AUDIO, merged = true).none { it.isSidecar }
                ) {
                    retryOrShowError("外挂音轨无法播放", PlaybackFailure.NoAudioDecoder)
                } else if (externalAudio == null && tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) &&
                    tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO) &&
                    !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
                ) {
                    retryOrShowError("当前设备无法解码音轨", PlaybackFailure.NoAudioDecoder)
                }
            }

            override fun onRenderedFirstFrame() {
                if (currentAttempt != attempt) return
                if (!renderedFrame && attempt.rememberRoute && player is MpvVideoPlayer) {
                    SmartPlaybackHints.remember(media.item, attempt.route, sourceVideo)
                }
                if (!renderedFrame) playbackDebug("firstFrameMs=${SystemClock.elapsedRealtime() - startedAt} decoder=$decoder")
                renderedFrame = true
            }

            override fun onPlayerError(playbackError: PlaybackException) {
                if (currentAttempt != attempt) return
                val failure = if (player is ExoPlayer) player.classifyFailure(playbackError) else PlaybackFailure.Engine
                val message = when {
                    externalAudio != null -> "外挂音轨无法播放"
                    player is MpvVideoPlayer -> "无法播放此视频，请检查文件或网络连接"
                    else -> playbackErrorMessage(playbackError)
                }
                retryOrShowError(message, failure, (playbackError as? ExoPlaybackException)?.rendererFormat)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                val totalDur = player.duration.takeIf { it > 0 } ?: 0L
                if (totalDur != duration) duration = totalDur
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                ready = playbackState == Player.STATE_READY
                val totalDur = player.duration.takeIf { it > 0 } ?: 0L
                if (totalDur != duration) duration = totalDur
                if (playbackState == Player.STATE_ENDED) {
                    resumePromptDismissed = true
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        savePosition()
                        if (continuePlayback()) return
                    }
                    controlsVisible = true
                }
                isEnded = playbackState == Player.STATE_ENDED
            }

            override fun onEvents(player: Player, events: Player.Events) {
                keepScreenOn = player.isPlaying ||
                    (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                playing = player.isPlaying
            }
        }
        videoSize = VideoSize.UNKNOWN
        ready = false
        renderedFrame = false
        isEnded = false
        playing = false
        duration = 0L
        keepScreenOn = false
        mediaTracks = Tracks.EMPTY
        player.addListener(listener)
        if (player is MpvVideoPlayer) {
            player.onMediaTracksChanged = {
                mpvTracks = player.subtitleTracks
                mpvSelectedId = player.selectedSubtitleId
                mpvAudioTracks = player.embeddedAudioTracks
                mpvSelectedAudioId = player.selectedAudioId
                mpvExternalAudioSelected = player.externalAudioSelected
            }
            player.selectAudioTrack(requestedAudioId)
            player.playWhenReady = attempt.playWhenReady
            player.setPlaybackSpeed(speed)
            if (attempt.positionMs > 0) player.seekTo(attempt.positionMs)
            player.prepare()
        } else if (player is ExoPlayer) {
            player.isScrubbingModeEnabled = false
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            player.volume = if (externalAudio != null) 0f else 1f
            val mediaSource = createVideoMediaSource(
                media = media,
                assSubtitles = assSubtitles,
                externalAudio = externalAudio,
                trackBitrates = trackBitrates,
                sharedReader = sharedMediaReader,
                resources = playerResources,
            )
            player.setMediaSource(mediaSource, attempt.positionMs.coerceAtLeast(0L))
            exoPool.flushPendingResources(player)
            player.playWhenReady = attempt.playWhenReady
            player.setPlaybackSpeed(speed)
            player.prepare()
        }
        onDispose {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) savePosition()
            player.removeListener(listener)
            if (player is MpvVideoPlayer) {
                player.release()
                playerResources.forEach { runCatching { it.close() } }
            } else if (player is ExoPlayer) {
                if (exoPool.current() === player) {
                    exoPool.deferRelease(playerResources)
                } else {
                    player.release()
                    exoPool.drainPendingResourcesNow()
                    playerResources.forEach { runCatching { it.close() } }
                }
            } else {
                player.release()
                playerResources.forEach { runCatching { it.close() } }
            }
        }
    }

    val mergedAudio = player is ExoPlayer && externalAudio != null
    val systemAudioTracks = remember(mediaTracks, mergedAudio) { mediaTracks.videoTracks(C.TRACK_TYPE_AUDIO, mergedAudio) }
    val playbackAudioTrack = systemAudioTracks.firstOrNull { it.selected }
    val requestedSystemAudio = if (mergedAudio) systemAudioTracks.firstOrNull { it.isSidecar }
        else systemAudioTracks.firstOrNull { it.id == requestedAudioId }
    val externalAudioSelected = if (player is MpvVideoPlayer) mpvExternalAudioSelected else playbackAudioTrack?.isSidecar == true
    val audioChoices = remember(systemAudioTracks, mpvAudioTracks) {
        if (player is MpvVideoPlayer) mpvAudioTracks else systemAudioTracks.filterNot { it.isSidecar }
            .mapIndexed { index, track -> track.choice(index + 1, "音轨") }
    }
    val actualAudioId = if (externalAudio != null) null else if (player is MpvVideoPlayer) mpvSelectedAudioId else playbackAudioTrack?.id
    // FFmpeg 遇到无效音频包可能只跳过数据而不抛异常。确认有足够输入且持续零输出，不能用缓冲时长推断。
    LaunchedEffect(player, attempt, actualAudioId, renderedFrame, ready, stats?.usingFfmpeg) {
        if (player !is ExoPlayer || stats?.usingFfmpeg != true || !renderedFrame || ready) return@LaunchedEffect
        var noOutput = false
        while (true) {
            delay(800)
            val done = onPlayerMainThread {
                val counters = player.audioDecoderCounters ?: return@onPlayerMainThread true
                counters.ensureUpdated()
                if (counters.renderedOutputBufferCount > 0 || currentAttempt != attempt ||
                    player.playbackState != Player.STATE_BUFFERING
                ) return@onPlayerMainThread true
                val stalled = player.playWhenReady && !player.isScrubbingModeEnabled &&
                    counters.queuedInputBufferCount >= 32
                if (stalled && noOutput) {
                    retryOrShowError("音轨解码没有输出", PlaybackFailure.NoAudioDecoder)
                    return@onPlayerMainThread true
                }
                noOutput = stalled
                false
            }
            if (done) break
        }
    }
    val mpvAudioId = requestedAudioIndex?.let { mpvAudioTracks.getOrNull(it)?.id } ?: requestedAudioId
    LaunchedEffect(player, requestedSystemAudio, requestedAudioId, mpvAudioId) {
        onPlayerMainThread {
            when (player) {
                is MpvVideoPlayer -> player.selectAudioTrack(mpvAudioId)
                is ExoPlayer -> player.selectVideoTrack(C.TRACK_TYPE_AUDIO, requestedSystemAudio)
            }
        }
    }
    LaunchedEffect(player, externalAudioSelected) {
        if (externalAudio == null) return@LaunchedEffect
        if (externalAudioSelected) {
            onPlayerMainThread {
                if (player is ExoPlayer) player.volume = 1f
            }
        } else {
            delay(12_000)
            onPlayerMainThread { retryOrShowError("外挂音轨无法播放", PlaybackFailure.NoAudioDecoder) }
        }
    }
    val hasExternalSubtitle = plainCues.isNotEmpty() || (styledScript != null && sidecarTrack != null)
    DisposableEffect(textPlayer, media, attempt) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                textTracks = tracks
            }

            override fun onCues(cueGroup: CueGroup) {
                embeddedCues = cueGroup
            }

            override fun onPlayerError(error: PlaybackException) {
                if (subtitleReader != null) readerFailed = true
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) readerReady = true
            }
        }
        if (textPlayer != null) {
            textTracks = if (subtitleReader == null && textPlayer === player) Tracks.EMPTY else textPlayer.currentTracks
            embeddedCues = if (subtitleReader == null && textPlayer === player) CueGroup.EMPTY_TIME_ZERO else textPlayer.currentCues
            textPlayer.addListener(listener)
        }
        subtitleReader?.seekTo(attempt.positionMs)
        subtitleReader?.prepare()
        onDispose {
            textPlayer?.removeListener(listener)
            subtitleReader?.release()
            subtitleResources.forEach { runCatching { it.close() } }
        }
    }
    val mergedText = mergedAudio && subtitleReader == null
    val availableTextTracks = remember(textTracks, readerFailed, mergedText) {
        if (readerFailed) emptyList() else textTracks.videoTracks(C.TRACK_TYPE_TEXT, mergedText)
    }
    val readerPending = subtitleReader != null && textTracks == Tracks.EMPTY && !readerReady && !readerFailed
    val useMpvSubtitles = player is MpvVideoPlayer && !readerPending && availableTextTracks.isEmpty()
    val embeddedChoices = remember(availableTextTracks, mpvTracks, useMpvSubtitles) {
        if (useMpvSubtitles) mpvTracks else availableTextTracks.mapIndexed { index, track -> track.choice(index + 1, "字幕轨") }
    }
    val requestedTextTrack = availableTextTracks.firstOrNull { it.id == requestedEmbeddedId }
    val currentTextTrack = availableTextTracks.firstOrNull { it.selected }
    val actualEmbeddedId = if (hasExternalSubtitle) null else if (useMpvSubtitles) mpvSelectedId else currentTextTrack?.id
    LaunchedEffect(textPlayer, requestedTextTrack) {
        if (textPlayer == null) return@LaunchedEffect
        onPlayerMainThread {
            val switchingTrack = requestedTextTrack != null && !requestedTextTrack.selected
            if (switchingTrack) embeddedCues = CueGroup.EMPTY_TIME_ZERO
            textPlayer.selectVideoTrack(C.TRACK_TYPE_TEXT, requestedTextTrack)
            // Re-render the current cue even when the playback clock is paused.
            if (subtitleReader == null && switchingTrack && requestedTextTrack.format.codecs != MimeTypes.TEXT_SSA &&
                !player.playWhenReady && textPlayer.isCurrentMediaItemSeekable
            ) {
                textPlayer.seekTo(player.currentPosition)
            }
        }
    }
    if (player is MpvVideoPlayer) {
        LaunchedEffect(player, useMpvSubtitles, hasExternalSubtitle, requestedEmbeddedId) {
            onPlayerMainThread {
                player.selectSubtitleTrack(requestedEmbeddedId, enabled = useMpvSubtitles && !hasExternalSubtitle)
            }
        }
    }
    val subtitleReaderWakeups = rememberPlayerWakeupChannel(
        player = player.takeIf { subtitleReader != null && !readerFailed },
        key1 = subtitleReader,
        key2 = readerFailed,
    )
    LaunchedEffect(player, subtitleReader, readerFailed, readerReady, subtitleReaderWakeups) {
        if (subtitleReader == null || readerFailed) return@LaunchedEffect
        var lastSpeed = Float.NaN
        var lastPlaying: Boolean? = null
        while (true) {
            val isPlaying = onPlayerMainThread {
                val clock = player.currentPosition
                if (subtitleReader.isCurrentMediaItemSeekable &&
                    kotlin.math.abs(subtitleReader.currentPosition - clock) > 500
                ) {
                    subtitleReader.seekTo(clock)
                }
                val currentSpeed = player.playbackParameters.speed
                if (currentSpeed != lastSpeed) {
                    subtitleReader.setPlaybackSpeed(currentSpeed)
                    lastSpeed = currentSpeed
                }
                val playing = player.isPlaying
                if (playing != lastPlaying) {
                    subtitleReader.playWhenReady = playing
                    lastPlaying = playing
                }
                playing
            }
            if (isPlaying) {
                withTimeoutOrNull(250L) { subtitleReaderWakeups.receive() }
            } else {
                subtitleReaderWakeups.receive()
            }
        }
    }
    LaunchedEffect(player, ready, renderedFrame, error) {
        if (ready && !renderedFrame && error == null) {
            delay(8_000)
            onPlayerMainThread {
                if (!renderedFrame && player.playbackState == Player.STATE_READY) {
                    retryOrShowError("未能显示视频画面", PlaybackFailure.Video)
                }
            }
        }
    }
    val showResumePrompt = initialPositionMs > 0 && renderedFrame && player.isCurrentMediaItemSeekable &&
        !resumePromptDismissed && !controlsVisible && !isEnded && error == null
    LaunchedEffect(showResumePrompt) {
        if (showResumePrompt) {
            delay(5_000)
            resumePromptDismissed = true
        }
    }
    LaunchedEffect(player, media, attempt, controlsVisible, isEnded, showResumePrompt) {
        if (isEnded) {
            controlsVisible = true
            playFocus.requestFocus()
        } else if (controlsVisible) {
            playFocus.requestFocus()
        } else if (showResumePrompt) {
            restartFocus.requestFocus()
        } else {
            playerFocus.requestFocus()
        }
    }
    val embeddedTrackIsCurrent = currentTextTrack != null &&
        (requestedTextTrack == null || requestedTextTrack.id == currentTextTrack.id)
    val assTrack = if (hasExternalSubtitle) sidecarTrack else if (embeddedTrackIsCurrent) {
        assSubtitles.selectEmbedded(currentTextTrack.format, mergedText)
    } else null
    var plainSubtitleVisible by remember(media) { mutableStateOf(false) }
    val effectiveScaleMode = effectiveVideoScaleMode(scaleMode, videoSize)
    val screenshotSettings by remember(context) { PlaybackSettingsRepository(context).videoScreenshot }
        .collectAsStateWithLifecycle(initialValue = null)
    val screenshotScope = rememberCoroutineScope()
    val screenshotToast = remember(media) { VideoScreenshotToastState() }
    val legacyScreenshotAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) hint.show("已授权，请再次截图") else screenshotToast.showFailure("未授权保存截图")
    }
    val subtitleLayer = rememberGraphicsLayer()
    var subtitlePosition by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(Rect()) }
    var screenshotSurface by remember(player) { mutableStateOf<View?>(null) }
    var assView by remember { mutableStateOf<View?>(null) }
    var capturing by remember { mutableStateOf(false) }

    fun takeScreenshot() {
        if (capturing) return
        val surface = screenshotSurface
        if (!renderedFrame || error != null || surface == null) {
            screenshotToast.showFailure("视频画面尚未就绪")
            return
        }
        val settings = screenshotSettings
        if (settings == null) {
            screenshotToast.showFailure("截图设置尚未就绪，请重试")
            return
        }
        val needsLegacyPermission = Build.VERSION.SDK_INT < 29 && settings.directory == null ||
            Build.VERSION.SDK_INT < 30 && settings.directory?.sourceKey == "local"
        if (saveScreenshot == null && needsLegacyPermission && !canManageLocalFiles(context)) {
            legacyScreenshotAccess.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val overlays = sessions.mapNotNull(VideoPluginSession::screenshotOverlay) +
            listOfNotNull(assView.takeIf { settings.includeExternalSubtitles && hasExternalSubtitle && assTrack != null })
        val textLayer = subtitleLayer.takeIf { settings.includeExternalSubtitles && plainSubtitleVisible }
        val captureSubtitlePosition = if (controlsVisible && textLayer != null) {
            val offsetPx = with(density) { (148.dp - TvSpacing.xxl).toPx() }
            subtitlePosition.copy(y = subtitlePosition.y + offsetPx)
        } else {
            subtitlePosition
        }
        capturing = true
        screenshotScope.launch {
            var captured = false
            try {
                val bitmap = captureVideoScreenshot(surface, viewport, overlays, textLayer, captureSubtitlePosition)
                val (saved, preview) = try {
                    captured = true
                    coroutineScope {
                        val saveDeferred = async(Dispatchers.IO) {
                            saveScreenshot?.invoke(context, bitmap, settings)
                                ?: saveVideoScreenshot(
                                    context = context,
                                    bitmap = bitmap,
                                    directory = settings.directory,
                                    format = settings.format,
                                    activeSource = media.source,
                                )
                        }
                        val thumbDeferred = async(Dispatchers.Default) {
                            createScreenshotPreview(bitmap)
                        }
                        saveDeferred.await() to thumbDeferred.await()
                    }
                } finally {
                    bitmap.recycle()
                }
                screenshotToast.showSuccess(
                    preview = preview,
                    detail = "${settings.format.extension.uppercase(Locale.ROOT)} · ${saved.locationLabel}",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                screenshotToast.showFailure(if (captured) "无法保存截图，请检查保存位置" else "无法截取视频画面，请重试")
            } finally {
                capturing = false
            }
        }
    }

    fun leavePlayback() {
        resumePromptDismissed = true
        controlsVisible = false
        onBack()
    }
    BackHandler(enabled = controlsVisible, onBack = ::leavePlayback)
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .then(if (keepScreenOn && error == null) Modifier.keepScreenOn() else Modifier)
            .onGloballyPositioned {
                val position = it.positionInWindow()
                val x = position.x.roundToInt()
                val y = position.y.roundToInt()
                viewport = Rect(x, y, x + it.size.width, y + it.size.height)
            }
            .focusRequester(playerFocus)
            .onPreviewKeyEvent { event ->
                val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                val keyCode = event.nativeKeyEvent.keyCode
                when {
                    event.key == Key.Back -> {
                        // 系统返回回调可能晚于紧接着按下的方向键。
                        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) leavePlayback()
                        true
                    }
                    !controlsVisible && shortcuts.matches(ShortcutAction.VideoScreenshot, keyCode) -> {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            resumePromptDismissed = true
                            takeScreenshot()
                        }
                        true
                    }
                    !controlsVisible && shortcuts.matches(ShortcutAction.VideoPlayPause, keyCode) -> {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            resumePromptDismissed = true
                            if (player.playWhenReady) player.pause() else player.play()
                        }
                        true
                    }
                    isOk && showResumePrompt -> false
                    event.type == KeyEventType.KeyUp && isOk && !controlsVisible -> {
                        if (isEnded) {
                            player.replayVideo(seekCoordinator)
                        } else {
                            controlsVisible = true
                        }
                        true
                    }
                    event.type == KeyEventType.KeyDown && isOk && !controlsVisible -> true
                    !controlsVisible -> seekCoordinator.handleSeekKey(event, seekStepSeconds, shortcuts).also {
                        if (it) resumePromptDismissed = true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        key(if (player is MpvVideoPlayer) player else "exo") {
            VideoSurface(player, effectiveScaleMode, videoSize, density.density) { screenshotSurface = it }
        }
        sessions.forEach { it.Overlay(player) }
        if (assTrack != null && renderedFrame) {
            AssSubtitleLayer(assSubtitles, assTrack, player, videoSize, effectiveScaleMode) { assView = it }
        }
        if (!hasExternalSubtitle && embeddedTrackIsCurrent && assTrack == null && embeddedCues.cues.isNotEmpty()) {
            AndroidView(
                factory = { viewContext ->
                    SubtitleView(viewContext).apply {
                        val style = CaptionStyleCompat.DEFAULT
                        setStyle(CaptionStyleCompat(
                            style.foregroundColor, style.backgroundColor, style.windowColor, style.edgeType,
                            style.edgeColor, ResourcesCompat.getFont(viewContext, R.font.misans_regular),
                        ))
                    }
                },
                update = { it.setCues(embeddedCues.cues) },
                modifier = Modifier.matchParentSize().padding(bottom = if (controlsVisible) 128.dp else 0.dp),
            )
        }
        Box(
            Modifier.matchParentSize()
                .horizontalSwipe(onPrevious, onNext)
                .pointerInput(media) {
                    detectTapGestures {
                        resumePromptDismissed = true
                        controlsVisible = !controlsVisible
                    }
                }
                .semantics {
                    contentDescription = "视频预览，点击显示控制栏，左右滑动切换视频"
                    onClick {
                        resumePromptDismissed = true
                        controlsVisible = !controlsVisible
                        true
                    }
                },
        )
        if (showResumePrompt) {
            Row(
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = TvSpacing.xxl, bottom = TvSpacing.xxl)
                    .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                    .padding(start = TvSpacing.lg, end = TvSpacing.xs, top = TvSpacing.xs, bottom = TvSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                Text("已从 ${formatVideoTime(initialPositionMs)} 继续", color = TvColors.TextPrimary, style = TvType.body)
                TvActionButton(
                    icon = TvIcons.RotateCcw,
                    label = "从头播放",
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier.focusRequester(restartFocus).focusProperties {
                        up = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
                    onClick = {
                        resumePromptDismissed = true
                        player.replayVideo(seekCoordinator)
                        reportPosition(0L)
                    },
                )
            }
        }
        if (plainCues.isNotEmpty()) {
            PlainSubtitleOverlay(
                player = player,
                cues = plainCues,
                controlsVisible = controlsVisible,
                recordForScreenshot = screenshotSettings?.includeExternalSubtitles == true,
                subtitleLayer = subtitleLayer,
                onSubtitlePosition = { subtitlePosition = it },
                onActiveChanged = { plainSubtitleVisible = it },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        VideoSeekHudOverlay(
            seekCoordinator = seekCoordinator,
            visible = !controlsVisible && error == null,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TvSpacing.xxl),
        )
        val notice = error ?: when {
            audioSwitchFailed -> "外挂音轨无法播放，已恢复视频播放"
            isEnded && !showPlayModeDialog -> "播放结束，按确认键重播"
            else -> null
        }
        if (notice == null && !renderedFrame) {
            Box(Modifier.align(Alignment.Center)) { TvSpinner(size = PreviewSpinnerSize) }
        }
        if (notice != null) {
            val failed = error != null || audioSwitchFailed
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                    .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (failed) TvSpacing.sm else TvSpacing.md),
            ) {
                Icon(
                    imageVector = if (failed) TvIcons.AlertTriangle else TvIcons.RotateCcw,
                    contentDescription = null,
                    tint = if (failed) TvColors.Error else TvColors.Accent,
                    modifier = Modifier.size(if (failed) TvSizes.icon else 28.dp),
                )
                Text(
                    text = notice,
                    color = if (failed) TvColors.Error else TvColors.TextPrimary,
                    style = if (failed) TvType.body else TvType.sectionTitle,
                )
            }
        }
        PreviewControlsVisibility(visible = controlsVisible) {
            Column(Modifier.fillMaxSize()) {
                // 电影级顶部暗幕，移除长条框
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
                        onClick = ::leavePlayback,
                        contentDescription = "返回",
                        modifier = Modifier.focusRequester(backFocus).focusProperties {
                            down = playFocus
                            up = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = episodesFocus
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
                    TvActionButton(
                        icon = TvIcons.List,
                        label = "选集",
                        onClick = onOpenEpisodes,
                        modifier = Modifier.focusRequester(episodesFocus).focusProperties {
                            left = backFocus
                            right = audioFocus
                            up = FocusRequester.Cancel
                            down = playFocus
                        },
                    )
                    Spacer(Modifier.width(TvSpacing.sm))
                    TvActionButton(
                        icon = TvIcons.Music,
                        label = "音轨",
                        onClick = { trackPicker = VideoTrackKind.Audio },
                        modifier = Modifier.focusRequester(audioFocus).focusProperties {
                            left = episodesFocus
                            right = subtitleFocus
                            up = FocusRequester.Cancel
                            down = playFocus
                        },
                    )
                    Spacer(Modifier.width(TvSpacing.sm))
                    TvActionButton(
                        icon = TvIcons.FileText,
                        label = "字幕",
                        onClick = { trackPicker = VideoTrackKind.Subtitle },
                        modifier = Modifier.focusRequester(subtitleFocus).focusProperties {
                            left = audioFocus
                            right = screenshotFocus
                            up = FocusRequester.Cancel
                            down = playFocus
                        },
                    )
                    Spacer(Modifier.width(TvSpacing.sm))
                    TvActionButton(
                        icon = TvIcons.Camera,
                        label = "截图",
                        onClick = ::takeScreenshot,
                        enabled = renderedFrame && error == null && !capturing,
                        contentDescription = "截图",
                        modifier = Modifier.focusRequester(screenshotFocus).focusProperties {
                            left = subtitleFocus
                            right = infoFocus
                            up = FocusRequester.Cancel
                            down = playFocus
                        },
                    )
                    Spacer(Modifier.width(TvSpacing.sm))
                    TvActionButton(
                        icon = TvIcons.Info,
                        label = "信息",
                        onClick = { showInfoDialog = true },
                        modifier = Modifier.focusRequester(infoFocus).focusProperties {
                            left = screenshotFocus
                            right = pluginFocus.firstOrNull() ?: if (externalPlugins.isNotEmpty()) extensionFocus else FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = playFocus
                        },
                    )
                    sessions.forEachIndexed { index, session ->
                        TvActionButton(session.actionIcon, session.actionLabel, { openPlugin = session },
                            modifier = Modifier.padding(start = TvSpacing.sm).focusRequester(pluginFocus[index]).focusProperties {
                                left = pluginFocus.getOrNull(index - 1) ?: infoFocus
                                right = pluginFocus.getOrNull(index + 1) ?: if (externalPlugins.isNotEmpty()) extensionFocus else FocusRequester.Cancel
                                up = FocusRequester.Cancel
                                down = playFocus
                            })
                    }
                    PluginActions(externalPlugins, PluginSurface.Video, name, media.item.handle.path,
                        Modifier.padding(start = TvSpacing.sm).focusRequester(extensionFocus).focusProperties {
                            left = pluginFocus.lastOrNull() ?: infoFocus
                            down = playFocus
                        }, media = media)
                }
                Spacer(Modifier.weight(1f))
                MediaControls(
                    player = player,
                    playbackKey = media to attempt,
                    playing = playing,
                    isEnded = isEnded,
                    seekStepSeconds = seekStepSeconds,
                    duration = duration,
                    seekCoordinator = seekCoordinator,
                    playMode = playMode,
                    onOpenPlayMode = { showPlayModeDialog = true },
                    speed = speed,
                    onSpeed = {
                        speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; else -> 1f }
                        player.setPlaybackSpeed(speed)
                    },
                    scaleMode = effectiveScaleMode,
                    onScaleMode = { scaleMode = scaleMode.next() },
                    onPrevious = onPrevious,
                    onNext = onNext,
                    playFocus = playFocus,
                    prevFocus = prevFocus,
                    rewind10Focus = rewind10Focus,
                    forward10Focus = forward10Focus,
                    nextFocus = nextFocus,
                    playModeFocus = playModeFocus,
                    speedFocus = speedFocus,
                    modeFocus = modeFocus,
                    seekFocus = seekFocus,
                    backFocus = backFocus,
                    lastControlsButton = lastControlsButton,
                )
            }
        }
        val motionEnabled = LocalTvMotionEnabled.current
        val toastBottomPadding by animateDpAsState(
            targetValue = if (controlsVisible) 124.dp else TvSpacing.xl,
            animationSpec = TvMotion.panelSpring(motionEnabled),
            label = "video-screenshot-toast-bottom",
        )
        VideoScreenshotToastHost(
            state = screenshotToast,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = TvSpacing.xl, bottom = toastBottomPadding),
        )
    }
    if (showPlayModeDialog) {
        VideoPlayModeDialog(
            mode = playMode,
            onModeChange = onPlayModeChange,
            onDismiss = {
                showPlayModeDialog = false
                if (controlsVisible) playModeFocus.requestFocus()
            },
        )
    }
    if (trackPicker == VideoTrackKind.Audio) {
        VideoTrackPickerDialog(
            media = media,
            kind = VideoTrackKind.Audio,
            matches = availableAudioFiles,
            active = externalAudio?.item?.handle?.takeIf { externalAudioSelected },
            embeddedTracks = audioChoices,
            activeEmbeddedId = actualAudioId,
            onSelectEmbedded = { id ->
                requestedAudioId = id
                requestedAudioIndex = mediaTracks.embeddedAudioIndex(id, mergedAudio)
                if (externalAudio != null) switchExternalAudio(null)
                trackPicker = null
            },
            onSelectFile = { file ->
                if (availableAudioFiles.none { it.file.handle == file.handle }) {
                    manualAudioMatches = manualAudioMatches + VideoSidecarMatch(file, mediaTrackLanguage(file.name.substringBeforeLast('.')))
                }
                switchExternalAudio(file, externalAudio?.item?.takeIf { externalAudioSelected })
                trackPicker = null
            },
            onDismiss = { trackPicker = null },
        )
    }
    openPlugin?.let { session ->
        session.Dialog(player, screenshotToast) {
            openPlugin = null
            if (controlsVisible) pluginFocus.getOrNull(sessions.indexOf(session))?.requestFocus()
        }
    }
    if (trackPicker == VideoTrackKind.Subtitle) {
        SubtitlePickerDialog(
            media = media,
            matches = subtitleMatches,
            active = activeSubtitle?.file?.handle?.takeIf { hasExternalSubtitle },
            embeddedTracks = embeddedChoices,
            activeEmbeddedId = actualEmbeddedId,
            onSelectEmbedded = { id ->
                requestedEmbeddedId = id
                selectedSubtitle = null
                trackPicker = null
            },
            onSelect = { subtitle ->
                selectedSubtitle = subtitle
                trackPicker = null
            },
            onDismiss = { trackPicker = null },
        )
    }
    if (showInfoDialog) {
        val videoFormat = when (player) {
            is ExoPlayer -> player.videoFormat
            is MpvVideoPlayer -> player.videoFormat
            else -> null
        }
        val audioFormat = when (player) {
            is ExoPlayer -> player.audioFormat
            is MpvVideoPlayer -> player.audioFormat
            else -> null
        }
        val selectedVideo = mediaTracks.videoTracks(C.TRACK_TYPE_VIDEO, mergedAudio).firstOrNull { it.selected }
        val sourceFormat = selectedVideo?.format ?: sourceVideo ?: videoFormat
        val mpv = player as? MpvVideoPlayer
        val display = screenshotSurface?.display
        val output by produceState(VideoOutputInfo(), player, display) {
            while (true) {
                value = withContext(Dispatchers.IO) { readVideoOutput(context, display, stats) }
                delay(1_000)
            }
        }
        val measuredRates by produceState<Pair<Long?, Long?>>(null to null, player, trackBitrates, selectedVideo, playbackAudioTrack) {
            if (selectedVideo == null && playbackAudioTrack == null) {
                value = null to null
                return@produceState
            }
            while (true) {
                val positionMs = player.currentPosition.coerceAtLeast(0L)
                val video = selectedVideo?.let { trackBitrates.estimate(0, C.TRACK_TYPE_VIDEO, it.sourceFormatId, positionMs) }
                val audio = playbackAudioTrack?.let {
                    trackBitrates.estimate(if (it.isSidecar) 1 else 0, C.TRACK_TYPE_AUDIO, it.sourceFormatId, positionMs)
                }
                value = video to audio
                delay(500)
            }
        }
        val embeddedAudio = audioChoices.firstOrNull { it.id == actualAudioId }
        val audioStatus = when {
            externalAudio != null && externalAudioSelected -> availableAudioFiles.sidecarInfo(externalAudio.item)
            embeddedAudio != null -> formatTrackInfo(embeddedAudio.title, "内嵌", embeddedAudio.language)
            error != null -> "不可用"
            externalAudio != null || !ready -> "加载中"
            audioChoices.isNotEmpty() -> "未启用"
            else -> "无音轨"
        }
        val embeddedSubtitle = embeddedChoices.firstOrNull { it.id == actualEmbeddedId }
        val subtitleStatus = when {
            activeSubtitle != null && hasExternalSubtitle -> subtitleMatches.sidecarInfo(activeSubtitle.file)
            embeddedSubtitle != null -> formatTrackInfo(embeddedSubtitle.title, "内嵌", embeddedSubtitle.language)
            error != null -> "不可用"
            activeSubtitle != null || !ready || readerPending -> "加载中"
            embeddedChoices.isNotEmpty() -> "未启用"
            else -> "无字幕"
        }
        val currentProps = buildList {
            add(FileProperty("播放模式", decoderPreference.label))
            add(FileProperty("播放引擎", if (player is MpvVideoPlayer) "libmpv" else "Media3"))
            add(FileProperty("片源规格", videoSourceLabel(sourceFormat, videoSize, mpv?.decodedColor)))
            if (renderedFrame) {
                val videoLabel = if (player is MpvVideoPlayer) {
                    when (player.activeHwdec) {
                        "no" -> "FFmpeg 软解"
                        "mediacodec" -> "硬解 · MediaCodec"
                        else -> "未报告"
                    }
                } else when (stats?.videoHardware) {
                    true -> "系统硬解"
                    false -> "系统软解"
                    null -> "未报告"
                }
                val vision = if (sourceFormat?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) {
                    dolbyVisionDecoder(stats?.videoMime)
                } else null
                add(FileProperty("视频解码", listOfNotNull(videoLabel, vision).joinToString(" · ")))
                val signal = if (mpv != null) mpv.decodedColor.signal else output.signal
                add(FileProperty("解码信号", signal ?: "未报告"))
                val audioLabel = when {
                    audioFormat == null && playbackAudioTrack == null -> audioStatus
                    player is MpvVideoPlayer -> "FFmpeg 软解"
                    audioFormat?.sampleMimeType == MimeTypes.AUDIO_RAW -> "PCM"
                    else -> output.audio?.compressedMode ?: stats?.audioDecoder ?: "未报告"
                }
                add(FileProperty("音频解码", audioLabel))
                val audioOutput = when {
                    audioFormat == null && playbackAudioTrack == null -> audioStatus
                    mpv != null -> mpv.audioOutputFormat?.let { "路由未报告 · PCM ($it)" }
                    else -> output.audio?.label()
                }
                add(FileProperty("音频输出", audioOutput ?: "未报告"))
            }
            add(FileProperty("显示模式", output.displayMode ?: "未报告"))
            output.higherMode?.let { add(FileProperty("最高分辨率", it)) }
            add(FileProperty("显示器 HDR", output.displayHdr ?: "未报告"))
            add(FileProperty("HDMI 能力", output.hdmi ?: "未报告"))
            add(FileProperty("视频码率", formatBitrateInfo(measuredRates.first, selectedVideo?.format ?: videoFormat)))
            add(FileProperty("音频码率", formatBitrateInfo(measuredRates.second, playbackAudioTrack?.format ?: audioFormat)))
            add(FileProperty("音轨", audioStatus))
            add(FileProperty("字幕", subtitleStatus))
        }
        val videoItem = FileItem(
            name = name,
            handle = FileHandle(media.source.key, SourceKind.Local, media.item.handle.path),
            kind = FileKind.Video,
            size = media.item.size,
            modifiedAtMillis = media.item.modifiedAtMillis,
        )
        val extraProps = buildList {
            if (videoSize.width > 0 && videoSize.height > 0) {
                add(FileProperty("分辨率", "${videoSize.width} × ${videoSize.height}"))
            }
            if (duration > 0) {
                add(FileProperty("时长", formatVideoTime(duration)))
            }
            videoFormat?.sampleMimeType?.let { mime ->
                val codec = mime.substringAfterLast('/').uppercase(Locale.ROOT)
                add(FileProperty("视频编码", if (codec == "AV01") "AV1" else codec))
            }
            videoFormat?.frameRate?.takeIf { it > 0 }?.let { fps ->
                add(FileProperty("帧率", "%.2f fps".format(fps)))
            }
            audioFormat?.sampleMimeType?.let { mime ->
                add(FileProperty("音频编码", mime.substringAfterLast('/').uppercase(Locale.ROOT)))
            }
            audioFormat?.channelCount?.takeIf { it > 0 }?.let { ch ->
                add(FileProperty("声道", "$ch 声道"))
            }
            audioFormat?.sampleRate?.takeIf { it > 0 }?.let { rate ->
                add(FileProperty("采样率", "${rate / 1000.0} kHz"))
            }
        }
        FileInfoDialog(
            visible = true,
            info = FileInfoBuilder.build(
                item = videoItem,
                extraMediaProperties = extraProps,
            ),
            onDismissRequest = { showInfoDialog = false },
            currentProperties = currentProps,
        )
    }
}

@Composable
private fun PlainSubtitleOverlay(
    player: Player,
    cues: List<TimedTextCue>,
    controlsVisible: Boolean,
    recordForScreenshot: Boolean,
    subtitleLayer: GraphicsLayer,
    onSubtitlePosition: (Offset) -> Unit,
    onActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeIndex by remember(cues) { mutableIntStateOf(-1) }
    val latestOnActiveChanged by rememberUpdatedState(onActiveChanged)
    DisposableEffect(cues) {
        onDispose { latestOnActiveChanged(false) }
    }
    val wakeups = rememberPlayerWakeupChannel(player, cues)
    LaunchedEffect(player, cues, wakeups) {
        while (true) {
            val (pos, isPlaying, speed) = onPlayerMainThread {
                Triple(
                    player.currentPosition.coerceAtLeast(0L),
                    player.isPlaying,
                    player.playbackParameters.speed,
                )
            }
            val idx = findActiveSubtitleCueIndex(cues, pos)
            if (idx != activeIndex) {
                activeIndex = idx
                latestOnActiveChanged(idx >= 0)
            }
            if (isPlaying) {
                val delayMs = nextSubtitleWakeupDelayMs(
                    cues = cues,
                    activeIndex = idx,
                    positionMs = pos,
                    speed = speed,
                )
                if (delayMs == Long.MAX_VALUE) {
                    wakeups.receive()
                } else {
                    withTimeoutOrNull(delayMs.coerceAtMost(2_000L)) { wakeups.receive() }
                }
            } else {
                wakeups.receive()
            }
        }
    }
    val text = if (activeIndex in cues.indices) cues[activeIndex].text else null
    if (text != null) {
        Text(
            text = text,
            modifier = modifier
                .padding(horizontal = TvSpacing.xxxl, vertical = if (controlsVisible) 148.dp else TvSpacing.xxl)
                .then(
                    if (recordForScreenshot) {
                        Modifier
                            .onGloballyPositioned { onSubtitlePosition(it.positionInWindow()) }
                            .drawWithContent {
                                subtitleLayer.record { this@drawWithContent.drawContent() }
                                drawLayer(subtitleLayer)
                            }
                    } else {
                        Modifier
                    },
                )
                .background(Color.Black.copy(alpha = 0.72f), TvPanelShape)
                .padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
            color = TvColors.TextPrimary,
            fontSize = 24.sp,
            lineHeight = 32.sp,
        )
    }
}

@Composable
private fun VideoSeekHudOverlay(
    seekCoordinator: VideoSeekCoordinator,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val hud = if (visible) seekCoordinator.hudState else null
    val motionEnabled = LocalTvMotionEnabled.current
    AnimatedVisibility(
        visible = hud != null,
        enter = fadeIn(animationSpec = TvMotion.colorSpec(motionEnabled)),
        exit = fadeOut(animationSpec = TvMotion.colorSpec(motionEnabled)),
        modifier = modifier,
    ) {
        val state = hud ?: return@AnimatedVisibility
        val deltaSec = state.deltaMs / 1_000L
        val deltaLabel = when {
            deltaSec > 0 -> "+${deltaSec}s"
            deltaSec < 0 -> "${deltaSec}s"
            else -> "0s"
        }
        Row(
            modifier = Modifier
                .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay, elevationShadow = true)
                .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
        ) {
            Text(
                text = deltaLabel,
                color = TvColors.Accent,
                style = TvType.label,
            )
            Text(
                text = "${formatVideoTime(state.targetMs)} / ${formatVideoTime(state.durationMs)}",
                color = TvColors.TextPrimary,
                style = TvType.meta,
            )
        }
    }
}

private fun List<VideoSidecarMatch>.sidecarInfo(file: FileItem): String =
    formatTrackInfo(file.name, "外挂", firstOrNull { it.file.handle == file.handle }?.language)

private fun formatTrackInfo(title: String, source: String, language: String?): String {
    val details = language?.takeUnless { it == title }?.let { "$source · $it" } ?: source
    return "$title（$details）"
}

@OptIn(UnstableApi::class)
private fun formatBitrateInfo(estimated: Long?, format: Format?): String {
    val bitrate = estimated ?: format?.averageBitrate?.takeIf { it > 0 }?.toLong() ?: return "未提供"
    val value = if (bitrate >= 1_000_000) String.format(Locale.ROOT, "%.1f Mb/s", bitrate / 1_000_000.0)
        else String.format(Locale.ROOT, "%.1f kb/s", bitrate / 1000.0)
    return if (estimated != null) "约 $value" else "$value（平均）"
}

@Composable
@OptIn(UnstableApi::class)
private fun VideoSurface(
    player: Player,
    mode: VideoScaleMode,
    videoSize: VideoSize,
    density: Float,
    onView: (View?) -> Unit,
) {
    Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        if (player is MpvVideoPlayer) {
            AndroidView(
                factory = { SurfaceView(it) },
                update = { view ->
                    player.attach(view, mode)
                    onView(view)
                },
                onRelease = { view ->
                    player.detach(view)
                    onView(null)
                },
                modifier = Modifier.fillMaxSize(),
            )
            return@Box
        }
        val modifier = when {
            mode == VideoScaleMode.Original -> Modifier.requiredSize((videoSize.width / density).dp, (videoSize.height / density).dp)
            mode.targetRatio != null -> Modifier.fillMaxSize().aspectRatio(mode.targetRatio, matchHeightConstraintsFirst = true)
            else -> Modifier.fillMaxSize()
        }
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    subtitleView?.isVisible = false
                }
            },
            update = { view ->
                if (view.player !== player) view.player = player
                if (view.resizeMode != mode.resizeMode) view.resizeMode = mode.resizeMode
                onView(view.videoSurfaceView)
            },
            modifier = modifier,
        )
    }
}

/**
 * 底部电影级渐隐暗幕：移除巨型白框，只留居中轻盈按钮组与通栏无框细进度轨。
 */
@Composable
@OptIn(UnstableApi::class)
private fun MediaControls(
    player: Player,
    playbackKey: Any,
    playing: Boolean,
    isEnded: Boolean,
    seekStepSeconds: Int,
    duration: Long,
    seekCoordinator: VideoSeekCoordinator,
    modifier: Modifier = Modifier,
    playMode: VideoPlayMode,
    onOpenPlayMode: () -> Unit,
    speed: Float,
    onSpeed: () -> Unit,
    scaleMode: VideoScaleMode,
    onScaleMode: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    playFocus: FocusRequester,
    prevFocus: FocusRequester,
    rewind10Focus: FocusRequester,
    forward10Focus: FocusRequester,
    nextFocus: FocusRequester,
    playModeFocus: FocusRequester,
    speedFocus: FocusRequester,
    modeFocus: FocusRequester,
    seekFocus: FocusRequester,
    backFocus: FocusRequester,
    lastControlsButton: MutableState<FocusRequester>,
) {
    val stepMs = seekStepSeconds * 1_000L
    val shortcuts = LocalAppShortcuts.current
    val rewind = { seekCoordinator.stepSeek(-stepMs) }
    val forward = { seekCoordinator.stepSeek(stepMs) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Black.copy(alpha = 0.88f),
                ),
            )
            .padding(horizontal = TvSpacing.xl, vertical = TvSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.height(TvSizes.action),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvActionButton(
                icon = TvIcons.SkipBack,
                label = "上一个",
                labelMode = TvLabelMode.Never,
                onClick = onPrevious,
                modifier = Modifier.focusRequester(prevFocus).focusProperties {
                    left = FocusRequester.Cancel
                    right = rewind10Focus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = prevFocus },
            )
            TvActionButton(
                icon = TvIcons.Rewind,
                label = "−$seekStepSeconds 秒",
                labelMode = TvLabelMode.Never,
                onClick = rewind,
                modifier = Modifier.focusRequester(rewind10Focus).focusProperties {
                    left = prevFocus
                    right = playFocus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = rewind10Focus },
            )
            TvActionButton(
                icon = if (isEnded) TvIcons.RotateCcw else if (playing) TvIcons.Pause else TvIcons.Play,
                label = if (isEnded) "重播" else if (playing) "暂停" else "播放",
                labelMode = TvLabelMode.Never,
                tone = TvActionTone.Primary,
                onClick = {
                    if (isEnded) {
                        player.replayVideo(seekCoordinator)
                    } else if (player.isPlaying) {
                        player.pause()
                    } else {
                        player.play()
                    }
                },
                modifier = Modifier.focusRequester(playFocus).focusProperties {
                    left = rewind10Focus
                    right = forward10Focus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = playFocus },
            )
            TvActionButton(
                icon = TvIcons.FastForward,
                label = "+$seekStepSeconds 秒",
                labelMode = TvLabelMode.Never,
                onClick = forward,
                modifier = Modifier.focusRequester(forward10Focus).focusProperties {
                    left = playFocus
                    right = nextFocus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = forward10Focus },
            )
            TvActionButton(
                icon = TvIcons.SkipForward,
                label = "下一个",
                labelMode = TvLabelMode.Never,
                onClick = onNext,
                modifier = Modifier.focusRequester(nextFocus).focusProperties {
                    left = forward10Focus
                    right = playModeFocus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = nextFocus },
            )
            TvActionButton(
                icon = playMode.icon,
                label = playMode.label,
                contentDescription = "连播方式，${playMode.label}",
                onClick = onOpenPlayMode,
                modifier = Modifier.focusRequester(playModeFocus).focusProperties {
                    left = nextFocus
                    right = speedFocus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = playModeFocus },
            )
            TvActionButton(
                icon = TvIcons.Gauge,
                label = "${speed}×",
                onClick = onSpeed,
                modifier = Modifier.focusRequester(speedFocus).focusProperties {
                    left = playModeFocus
                    right = modeFocus
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = speedFocus },
            )
            TvActionButton(
                icon = TvIcons.AspectRatio,
                label = scaleMode.label,
                onClick = onScaleMode,
                modifier = Modifier.focusRequester(modeFocus).focusProperties {
                    left = speedFocus
                    right = FocusRequester.Cancel
                    up = backFocus
                    down = seekFocus
                }.onFocusChanged { if (it.isFocused) lastControlsButton.value = modeFocus },
            )
        }
        Spacer(Modifier.height(TvSpacing.sm))
        VideoProgressSection(
            player = player,
            playbackKey = playbackKey,
            duration = duration,
            seekCoordinator = seekCoordinator,
            seekStepSeconds = seekStepSeconds,
            seekFocus = seekFocus,
            lastControlsButton = lastControlsButton,
            shortcuts = shortcuts,
        )
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun VideoProgressSection(
    player: Player,
    playbackKey: Any,
    duration: Long,
    seekCoordinator: VideoSeekCoordinator,
    seekStepSeconds: Int,
    seekFocus: FocusRequester,
    lastControlsButton: MutableState<FocusRequester>,
    shortcuts: ShortcutBindings,
) {
    var sampledPositionMs by remember(player, playbackKey) {
        mutableLongStateOf(player.currentPosition.coerceAtLeast(0L))
    }
    var sampledBufferedMs by remember(player, playbackKey) {
        mutableLongStateOf(player.bufferedPosition.coerceAtLeast(0L))
    }
    var scrubbingPreviewMs by remember(player, playbackKey) { mutableStateOf<Long?>(null) }
    var lastDragSeekAtMs by remember(player, playbackKey) { mutableLongStateOf(0L) }

    val wakeups = rememberPlayerWakeupChannel(player, playbackKey)
    LaunchedEffect(player, playbackKey, wakeups) {
        while (true) {
            val (pos, buffered, isPlaying) = onPlayerMainThread {
                Triple(
                    player.currentPosition.coerceAtLeast(0L),
                    player.bufferedPosition.coerceAtLeast(0L),
                    player.isPlaying,
                )
            }
            sampledPositionMs = pos
            sampledBufferedMs = buffered
            if (isPlaying) {
                withTimeoutOrNull(250L) { wakeups.receive() }
            } else {
                wakeups.receive()
            }
        }
    }

    val displayPositionProvider = remember(player, playbackKey, seekCoordinator) {
        { scrubbingPreviewMs ?: seekCoordinator.activeTargetOr(sampledPositionMs) }
    }
    val bufferedProvider = remember(player, playbackKey) { { sampledBufferedMs } }
    val displaySecond by remember(player, playbackKey, seekCoordinator) {
        derivedStateOf {
            (scrubbingPreviewMs ?: seekCoordinator.activeTargetOr(sampledPositionMs)) / 1_000L
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(formatVideoTime(displaySecond * 1_000L), color = TvColors.TextSecondary, style = TvType.meta, maxLines = 1)
        Spacer(Modifier.width(TvSpacing.sm))
        TvSeekBar(
            positionProvider = displayPositionProvider,
            bufferedProvider = bufferedProvider,
            durationMs = duration,
            onSeek = { target ->
                scrubbingPreviewMs = null
                seekCoordinator.reset()
                player.seekTo(target)
            },
            onScrubStateChanged = { scrubbing ->
                if (player is ExoPlayer && player.isScrubbingModeEnabled != scrubbing) {
                    player.isScrubbingModeEnabled = scrubbing
                }
                if (!scrubbing) scrubbingPreviewMs = null
            },
            onScrubPreview = { previewTarget ->
                scrubbingPreviewMs = previewTarget
                val now = SystemClock.elapsedRealtime()
                if (now - lastDragSeekAtMs >= 150L) {
                    lastDragSeekAtMs = now
                    if (player is MpvVideoPlayer) player.seekScrub(previewTarget) else player.seekTo(previewTarget)
                }
            },
            modifier = Modifier.weight(1f).focusRequester(seekFocus)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionUp -> {
                                lastControlsButton.value.requestFocus()
                                return@onPreviewKeyEvent true
                            }
                            Key.DirectionDown -> return@onPreviewKeyEvent true
                        }
                    }
                    seekCoordinator.handleSeekKey(event, seekStepSeconds, shortcuts)
                },
        )
        Spacer(Modifier.width(TvSpacing.sm))
        Text(formatVideoTime(duration), color = TvColors.TextSecondary, style = TvType.meta, maxLines = 1)
    }
}

private fun playbackErrorMessage(error: PlaybackException): String = when {
    error.message?.contains("MediaCodecVideoRenderer") == true -> "当前设备不支持此视频编码"
    error.message?.contains("MediaCodecAudioRenderer") == true -> "当前设备不支持此音频编码"
    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "不支持此媒体容器"
    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "媒体文件结构异常"
    else -> "媒体加载失败，请检查文件或网络连接"
}
