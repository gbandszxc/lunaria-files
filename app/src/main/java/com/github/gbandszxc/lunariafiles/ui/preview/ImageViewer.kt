package com.github.gbandszxc.lunariafiles.ui.preview

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Precision
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.persistence.ImageReadingOptions
import com.github.gbandszxc.lunariafiles.data.persistence.ImageSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.domain.ComicNameOrder
import com.github.gbandszxc.lunariafiles.domain.ImageHeaders
import com.github.gbandszxc.lunariafiles.domain.ImageSpread
import com.github.gbandszxc.lunariafiles.domain.ImageSpreads
import com.github.gbandszxc.lunariafiles.domain.FileInfoBuilder
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadata
import com.github.gbandszxc.lunariafiles.domain.PreviewMetadataRepository
import com.github.gbandszxc.lunariafiles.ui.components.FileInfoDialog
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
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSort
import com.github.gbandszxc.lunariafiles.viewmodel.BrowserSortField
import com.github.gbandszxc.lunariafiles.viewmodel.MainViewModel
import com.github.gbandszxc.lunariafiles.viewmodel.SortDirection
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val FilmstripHeight = 96.dp
private val FilmstripItemWidth = 112.dp
private val FilmstripFallbackIconSize = 32.dp

private fun ShortcutBindings.imageKey(action: ShortcutAction, rightToLeft: Boolean): Int? {
    if (!rightToLeft || !isDefault(action)) return keyCode(action)
    val opposite = if (action == ShortcutAction.ImagePrevious) ShortcutAction.ImageNext else ShortcutAction.ImagePrevious
    val reversed = opposite.defaultKeyCode
    val conflict = findConflict(action, reversed)
    return if (conflict != null && !isDefault(conflict)) keyCode(action) else reversed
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
    sort: BrowserSort = BrowserSort(),
    onReadingOptionsChange: (ImageReadingOptions) -> Unit = {},
    preloadCount: Int = ImageSettingsRepository.DEFAULT_PRELOAD_COUNT,
) {
    val options = state.imageOptions ?: ImageReadingOptions()
    val rightToLeft = options.doublePage && options.rightToLeft
    val natural = options.doublePage && sort.field == BrowserSortField.Name
    var naturalOrder by remember(images, sort) { mutableStateOf<List<FileItem>?>(null) }
    LaunchedEffect(images, sort, natural) {
        if (natural && naturalOrder == null) {
            naturalOrder = withContext(Dispatchers.Default) {
                val compare = compareBy<FileItem, String>(ComicNameOrder) { it.name }
                images.sortedWith(if (sort.direction == SortDirection.Descending) compare.reversed() else compare)
            }
        }
    }
    val ordered = if (natural) naturalOrder ?: images else images
    val selectedIndex = remember(ordered, selectedPath) { ordered.indexOfFirst { it.handle.path == selectedPath } }
    if (selectedIndex < 0) return
    val pairFromIndex = remember(ordered, options.pairFromPath) {
        options.pairFromPath?.let { path -> ordered.indexOfFirst { it.handle.path == path } } ?: -1
    }
    val source = state.image?.source
    val sorting = natural && naturalOrder == null
    val pager = remember(ordered, source, options.doublePage, options.firstPageAlone, pairFromIndex, sorting) {
        if (!options.doublePage || sorting || source == null) null
        else ImageSpreads(ordered.size, options.firstPageAlone, pairFromIndex) { ImageHeaders.aspect(source, ordered[it]) }
    }
    var resolved by remember(pager, selectedIndex) { mutableStateOf(pager?.peekIfReady(selectedIndex)) }
    val spread = resolved ?: ImageSpread(selectedIndex)
    val ready = !sorting && (state.imageOptions != null || source == null) && (pager == null || resolved != null)
    LaunchedEffect(pager, selectedIndex, preloadCount) {
        if (pager == null) return@LaunchedEffect
        val current = pager.resolve(selectedIndex)
        resolved = current
        if (preloadCount < 4) {
            delay(180)
            for (distance in 1..2) {
                pager.preload(current.last + distance)
                pager.preload(current.first - distance)
            }
        }
    }
    val stage = remember(ordered, spread) { ImageStageState() }
    var controlsVisible by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var toolbarFocused by remember { mutableStateOf(false) }
    var pendingTurn by remember(selectedPath) { mutableStateOf<Boolean?>(null) }
    var lastTurnAt by remember { mutableLongStateOf(0L) }
    var fastTurning by remember { mutableStateOf(false) }
    var preferForward by remember(ordered) { mutableStateOf(true) }
    fun turn(forward: Boolean) {
        if (!ready) {
            pendingTurn = forward
            return
        }
        if (source?.kind == SourceKind.Smb) {
            val now = SystemClock.uptimeMillis()
            fastTurning = now - lastTurnAt < 180
            lastTurnAt = now
        }
        preferForward = forward
        if (options.doublePage) {
            ordered.getOrNull(spread.target(forward))?.let(onSelect)
        } else if (forward) onNext() else onPrevious()
    }
    // 只合并连续的远端翻页。首次打开、单次翻页和从胶卷选图无需等待。
    if (fastTurning) LaunchedEffect(lastTurnAt) {
        delay(65)
        fastTurning = false
    }
    LaunchedEffect(ready, controlsVisible) {
        if (controlsVisible) pendingTurn = null
        if (ready) {
            pendingTurn?.let(::turn)
            pendingTurn = null
        }
    }
    val swipe by rememberUpdatedState<(Boolean) -> Unit> { forward -> turn(forward != rightToLeft) }
    val viewerFocus = remember { FocusRequester() }
    val selectedFilmFocus = remember(selectedPath) { FocusRequester() }
    val modeFocus = remember { FocusRequester() }
    val filmstripState = rememberLazyListState()
    LaunchedEffect(controlsVisible, stage.hasFailure) {
        if (!controlsVisible) {
            toolbarFocused = false
            if (!stage.hasFailure) viewerFocus.requestFocus()
        }
    }
    // 同屏伙伴和邻页只持有缩略图请求，不进入选中、历史或目录定位流程。
    LaunchedEffect(ordered, selectedIndex, spread, ready, options.doublePage) {
        if (!ready) return@LaunchedEffect
        val held = mutableListOf<FileItem>()
        try {
            fun hold(index: Int) {
                if (index == selectedIndex) return
                val item = ordered.getOrNull(index) ?: return
                onThumbnailVisible(item)
                held += item
            }
            if (spread.isPair) hold(if (selectedIndex == spread.first) spread.last else spread.first)
            delay(120)
            for (distance in 1..if (options.doublePage) 2 else 1) {
                hold(spread.last + distance)
                hold(spread.first - distance)
            }
            awaitCancellation()
        } finally {
            held.forEach(onThumbnailHidden)
        }
    }
    LaunchedEffect(controlsVisible, filmstripState, ordered) {
        if (!controlsVisible) return@LaunchedEffect
        val heldItems = mutableMapOf<String, FileItem>()
        try {
            snapshotFlow { filmstripState.layoutInfo.visibleItemsInfo.map { it.index }.toSet() }
                .distinctUntilChanged()
                .collect { visibleIndices ->
                    val visibleItems = visibleIndices.mapNotNull(ordered::getOrNull)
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
    val previousKey = shortcuts.imageKey(ShortcutAction.ImagePrevious, rightToLeft)
    val nextKey = shortcuts.imageKey(ShortcutAction.ImageNext, rightToLeft)
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onShortcutKey(shortcuts.keyCode(ShortcutAction.ImageInfo)) { if (state.image != null) showInfoDialog = true }
            .focusRequester(viewerFocus)
            .onPreviewKeyEvent { event ->
                if (controlsVisible) return@onPreviewKeyEvent false
                val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                val code = event.nativeKeyEvent.keyCode
                when {
                    isOk && !stage.hasFailure -> {
                        if (event.type == KeyEventType.KeyUp) controlsVisible = true
                        true
                    }
                    event.type != KeyEventType.KeyDown -> false
                    previousKey == code -> {
                        turn(false)
                        true
                    }
                    nextKey == code -> {
                        turn(true)
                        true
                    }
                    event.key == Key.DirectionUp && stage.hasFailure -> {
                        controlsVisible = true
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        if (source != null) {
            ImageStage(
                source = source,
                images = ordered,
                thumbnails = thumbnails,
                spread = spread,
                pager = pager,
                spreadReady = ready,
                allowNetworkLoad = ready && !fastTurning,
                rightToLeft = rightToLeft,
                doublePage = options.doublePage,
                preloadCount = preloadCount,
                preferForward = preferForward,
                state = stage,
                controlsVisible = controlsVisible,
                onInfo = { showInfoDialog = true },
                modifier = Modifier.horizontalSwipe({ swipe(false) }, { swipe(true) })
                    .pointerInput(Unit) { detectTapGestures { controlsVisible = !controlsVisible } }
                    .semantics {
                        contentDescription = "$name，点击显示控制栏，左右滑动翻页"
                        onClick {
                            controlsVisible = !controlsVisible
                            true
                        }
                    },
            )
        }
        PreviewControlsVisibility(visible = controlsVisible) {
            var returnToFilm by remember(ordered, selectedPath) { mutableStateOf(selectedFilmFocus) }
            LaunchedEffect(ordered, selectedIndex, controlsVisible) {
                if (!controlsVisible) return@LaunchedEffect
                if (filmstripState.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
                    filmstripState.scrollToItem(selectedIndex)
                }
                snapshotFlow { filmstripState.layoutInfo.visibleItemsInfo.any { it.index == selectedIndex } }.first { it }
                if (!toolbarFocused) selectedFilmFocus.requestFocus()
            }
            Column(Modifier.fillMaxSize()) {
                if (state.image != null) {
                    ImageToolbar(
                        image = state.image,
                        spread = spread,
                        count = ordered.size,
                        options = options,
                        pairFromIndex = pairFromIndex,
                        modeFocus = modeFocus,
                        filmstripFocus = returnToFilm,
                        onFocus = { toolbarFocused = it },
                        onReadingOptionsChange = onReadingOptionsChange,
                        onInfo = { showInfoDialog = true },
                        onBack = onBack,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .86f))))
                        .padding(vertical = TvSpacing.md),
                ) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().height(FilmstripHeight),
                        state = filmstripState,
                        contentPadding = PaddingValues(horizontal = TvSpacing.xl, vertical = TvSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        itemsIndexed(ordered, key = { _, item -> item.handle.sourceKey + item.handle.path }) { index, item ->
                            val selected = index == selectedIndex
                            val filmFocus = if (selected) selectedFilmFocus else remember { FocusRequester() }
                            ImageFilmstripItem(
                                item = item,
                                thumbnail = thumbnails[MainViewModel.thumbKey(item)],
                                selected = selected,
                                partner = !selected && index in spread.first..spread.last,
                                number = if (options.doublePage) index + 1 else null,
                                focusRequester = filmFocus,
                                onFocused = { returnToFilm = filmFocus },
                                toolbarFocus = if (state.image != null) modeFocus else FocusRequester.Cancel,
                                onSelect = {
                                    if (!selected) {
                                        preferForward = index >= selectedIndex
                                        onSelect(item)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    if (showInfoDialog) {
        val item = ordered[selectedIndex]
        var metadata by remember(item) { mutableStateOf<PreviewMetadata?>(null) }
        LaunchedEffect(source, item) {
            if (source != null) {
                metadata = try {
                    PreviewMetadataRepository().read(source, item)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    PreviewMetadata()
                }
            }
        }
        FileInfoDialog(
            visible = true,
            info = FileInfoBuilder.build(item = item, sourceName = source?.title, previewMetadata = metadata),
            loading = source != null && metadata == null,
            onDismissRequest = { showInfoDialog = false },
        )
    }
}

@Composable
private fun ImageFilmstripItem(
    item: FileItem,
    thumbnail: java.io.File?,
    selected: Boolean,
    partner: Boolean,
    number: Int?,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    toolbarFocus: FocusRequester,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val label = when {
        selected -> "当前"
        partner -> "同屏"
        else -> null
    }
    Box(
        Modifier
            .width(FilmstripItemWidth)
            .fillMaxHeight()
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.Surface,
                idleRimColor = if (selected || partner) TvColors.Accent else TvColors.OutlineVariant,
                idleRimWidth = if (selected || partner) 1.5.dp else 0.75.dp,
                scaleOnFocus = 1.07f,
                focusFrameWidth = 2.dp,
                elevationShadow = true,
            )
            .clip(TvControlShape)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .focusRequester(focusRequester)
            .focusProperties { up = toolbarFocus }
            .focusable()
            .tvClickable(onClick = onSelect)
            .semantics { contentDescription = listOfNotNull(item.name, label).joinToString("，") },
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
        if (label != null || number != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(TvSpacing.xs)
                    .background(Color.Black.copy(alpha = 0.65f), TvPillShape)
                    .padding(horizontal = TvSpacing.sm, vertical = 2.dp),
            ) {
                Text(
                    text = listOfNotNull(number?.toString(), label).joinToString(" "),
                    color = if (label != null) TvColors.Accent else TvColors.TextPrimary,
                    fontSize = 12.sp,
                )
            }
        }
    }
}
