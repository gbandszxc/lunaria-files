package com.github.gbandszxc.lunariafiles

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.DisplayScaleRange
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.data.VideoDecoderPreference
import com.github.gbandszxc.lunariafiles.data.deviceReleaseAbi
import com.github.gbandszxc.lunariafiles.data.fontScalePercent
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.FileOpenHistoryRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ImageSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.PlaybackSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ScreenshotFormat
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutAction
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindResult
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutConflictResolution
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.data.persistence.TextSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.VideoScreenshotSettings
import com.github.gbandszxc.lunariafiles.domain.defaultScreenshotPath
import com.github.gbandszxc.lunariafiles.data.persistence.RecycleBinRepository
import com.github.gbandszxc.lunariafiles.data.persistence.RecycleSettings
import com.github.gbandszxc.lunariafiles.domain.CacheRepository
import com.github.gbandszxc.lunariafiles.domain.Formatters
import com.github.gbandszxc.lunariafiles.ui.browser.FileInputDialog
import com.github.gbandszxc.lunariafiles.ui.components.AppUpdatePreview
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.onTvMenuKey
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvHintHost
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvPercentagePicker
import com.github.gbandszxc.lunariafiles.ui.components.TvToggleTrack
import com.github.gbandszxc.lunariafiles.ui.components.rememberTvHintState
import com.github.gbandszxc.lunariafiles.ui.components.rememberUpdateCheck
import com.github.gbandszxc.lunariafiles.ui.components.tvTabClick
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.preview.VideoCodecSupportDialog
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvControlShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvFileKindColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvInputShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.ui.theme.TvThumbShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val SettingsSidebarWidth = 208.dp
private val SettingsRowMinHeight = 62.dp
private val SettingsMenuItemHeight = 44.dp
private val SettingsDescriptionStyle = TvType.meta

private enum class SettingsSection(val title: String) {
    Display("显示设置"),
    Playback("播放设置"),
    Text("文本设置"),
    Image("图片设置"),
    Files("文件管理"),
    Shortcuts("快捷键"),
    Plugins("插件"),
    Cache("缓存设置"),
    About("关于"),
    Credits("第三方致谢"),
}

class SettingsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_INITIAL_SECTION = "initial_section"
        const val SECTION_PLUGINS = "plugins"
    }

    private val displaySettings by lazy { DisplaySettingsRepository(applicationContext) }
    private val playbackSettings by lazy { PlaybackSettingsRepository(applicationContext) }
    private val textSettings by lazy { TextSettingsRepository(applicationContext) }
    private val imageSettings by lazy { ImageSettingsRepository(applicationContext) }
    private val shortcutSettings by lazy { ShortcutSettingsRepository(applicationContext) }
    private val recycleBin by lazy { RecycleBinRepository(applicationContext) }
    private val cache by lazy { CacheRepository(applicationContext) }
    private val history by lazy { FileOpenHistoryRepository(applicationContext) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvTheme {
                val fontScale: Float? by displaySettings.fontScale.collectAsState(initial = null)
                val seekStepSeconds by playbackSettings.seekStepSeconds.collectAsState(initial = PlaybackSettingsRepository.DEFAULT_SEEK_STEP_SECONDS)
                val videoDecoderPreference by playbackSettings.videoDecoderPreference.collectAsState(initial = VideoDecoderPreference.Smart)
                val rememberVideoPosition by playbackSettings.rememberVideoPosition.collectAsState(initial = true)
                val textReadingSettings by textSettings.settings.collectAsState(initial = TextReadingSettings.Default)
                val imagePreloadCount by imageSettings.preloadCount.collectAsState(initial = ImageSettingsRepository.DEFAULT_PRELOAD_COUNT)
                val shortcuts by shortcutSettings.bindings.collectAsState(initial = ShortcutBindings.Default)
                val recycleSettings by recycleBin.settings.collectAsState(initial = RecycleSettings())
                TvDisplayScale(fontScale = fontScale) {
                    val displayScale = checkNotNull(fontScale).coerceIn(0.8f, 1.2f)
                    BackHandler { finish() }
                    val initialSection = if (intent.getStringExtra(EXTRA_INITIAL_SECTION) == SECTION_PLUGINS) {
                        SettingsSection.Plugins
                    } else {
                        SettingsSection.Display
                    }
                    SettingsScreen(
                        initialSection = initialSection,
                        fontScale = displayScale,
                        onFontScale = { value -> lifecycleScope.launch { displaySettings.setFontScale(value) } },
                        seekStepSeconds = seekStepSeconds,
                        onSeekStepChange = { seconds -> lifecycleScope.launch { playbackSettings.setSeekStepSeconds(seconds) } },
                        videoDecoderPreference = videoDecoderPreference,
                        onVideoDecoderChange = { preference -> lifecycleScope.launch { playbackSettings.setVideoDecoderPreference(preference) } },
                        rememberVideoPosition = rememberVideoPosition,
                        onRememberVideoPositionChange = { enabled -> lifecycleScope.launch { playbackSettings.setRememberVideoPosition(enabled) } },
                        textReadingSettings = textReadingSettings,
                        onSaveNovelSettings = textSettings::saveNovel,
                        onSaveCodeSettings = textSettings::saveCode,
                        onSavePlainSettings = textSettings::savePlain,
                        onResetNovelSettings = textSettings::resetNovel,
                        onResetCodeSettings = textSettings::resetCode,
                        onResetPlainSettings = textSettings::resetPlain,
                        onResetAllTextSettings = textSettings::resetAll,
                        imagePreloadCount = imagePreloadCount,
                        onSaveImagePreloadCount = imageSettings::setPreloadCount,
                        onResetImagePreloadCount = imageSettings::resetPreloadCount,
                        shortcuts = shortcuts,
                        onBindShortcut = shortcutSettings::bind,
                        onClearShortcut = shortcutSettings::clear,
                        onResetShortcut = shortcutSettings::reset,
                        onResetAllShortcuts = shortcutSettings::resetAll,
                        recycleSettings = recycleSettings,
                        onRecycleSettingsChange = recycleBin::save,
                        cacheSize = { cache.sizeBytes() },
                        clearCache = { cache.clear() },
                        danmakuCacheSize = cache::danmakuSize,
                        clearDanmaku = cache::clearDanmaku,
                        clearHistory = { history.clear() },
                        onClose = ::finish,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    initialSection: SettingsSection = SettingsSection.Display,
    fontScale: Float,
    onFontScale: (Float) -> Unit,
    seekStepSeconds: Int,
    onSeekStepChange: (Int) -> Unit,
    videoDecoderPreference: VideoDecoderPreference,
    onVideoDecoderChange: (VideoDecoderPreference) -> Unit,
    rememberVideoPosition: Boolean,
    onRememberVideoPositionChange: (Boolean) -> Unit,
    textReadingSettings: TextReadingSettings,
    onSaveNovelSettings: suspend (NovelReadingSettings) -> Unit,
    onSaveCodeSettings: suspend (CodeReadingSettings) -> Unit,
    onSavePlainSettings: suspend (PlainReadingSettings) -> Unit,
    onResetNovelSettings: suspend () -> Unit,
    onResetCodeSettings: suspend () -> Unit,
    onResetPlainSettings: suspend () -> Unit,
    onResetAllTextSettings: suspend () -> Unit,
    imagePreloadCount: Int,
    onSaveImagePreloadCount: suspend (Int) -> Unit,
    onResetImagePreloadCount: suspend () -> Unit,
    shortcuts: ShortcutBindings,
    onBindShortcut: suspend (ShortcutAction, Int, ShortcutConflictResolution) -> ShortcutBindResult,
    onClearShortcut: suspend (ShortcutAction) -> Unit,
    onResetShortcut: suspend (ShortcutAction, ShortcutConflictResolution) -> ShortcutBindResult,
    onResetAllShortcuts: suspend () -> Unit,
    recycleSettings: RecycleSettings,
    onRecycleSettingsChange: suspend (RecycleSettings) -> Unit,
    cacheSize: suspend () -> Long,
    clearCache: suspend () -> Unit,
    danmakuCacheSize: suspend () -> Long,
    clearDanmaku: suspend () -> Unit,
    clearHistory: suspend () -> Unit,
    onClose: () -> Unit,
) {
    var section by remember(initialSection) { mutableStateOf(initialSection) }
    val displayMenuFocus = remember { FocusRequester() }
    val playbackMenuFocus = remember { FocusRequester() }
    val textMenuFocus = remember { FocusRequester() }
    val imageMenuFocus = remember { FocusRequester() }
    val filesMenuFocus = remember { FocusRequester() }
    val shortcutsMenuFocus = remember { FocusRequester() }
    val pluginsMenuFocus = remember { FocusRequester() }
    val pluginsActionFocus = remember { FocusRequester() }
    val recycleActionFocus = remember { FocusRequester() }
    val textActionFocus = remember { FocusRequester() }
    val textResetAllFocus = remember { FocusRequester() }
    val imageActionFocus = remember { FocusRequester() }
    val shortcutActionFocus = remember { FocusRequester() }
    val shortcutResetAllFocus = remember { FocusRequester() }
    val cacheMenuFocus = remember { FocusRequester() }
    val aboutMenuFocus = remember { FocusRequester() }
    val creditsMenuFocus = remember { FocusRequester() }
    val backMenuFocus = remember { FocusRequester() }
    val decreaseFontFocus = remember { FocusRequester() }
    val increaseFontFocus = remember { FocusRequester() }
    val playbackActionFocus = remember { FocusRequester() }
    val aboutActionFocus = remember { FocusRequester() }
    val creditsActionFocus = remember { FocusRequester() }
    val cacheContentFocus = remember { FocusRequester() }
    val percentage = fontScalePercent(fontScale)
    val sectionContentFocus = when (section) {
        SettingsSection.Display -> if (percentage > DisplayScaleRange.first) decreaseFontFocus else increaseFontFocus
        SettingsSection.Playback -> playbackActionFocus
        SettingsSection.Text -> textActionFocus
        SettingsSection.Image -> imageActionFocus
        SettingsSection.Files -> recycleActionFocus
        SettingsSection.Shortcuts -> shortcutActionFocus
        SettingsSection.Plugins -> pluginsActionFocus
        SettingsSection.Cache -> cacheContentFocus
        SettingsSection.About -> aboutActionFocus
        SettingsSection.Credits -> creditsActionFocus
    }
    val sectionMenuFocus = when (section) {
        SettingsSection.Display -> displayMenuFocus
        SettingsSection.Playback -> playbackMenuFocus
        SettingsSection.Text -> textMenuFocus
        SettingsSection.Image -> imageMenuFocus
        SettingsSection.Files -> filesMenuFocus
        SettingsSection.Shortcuts -> shortcutsMenuFocus
        SettingsSection.Plugins -> pluginsMenuFocus
        SettingsSection.Cache -> cacheMenuFocus
        SettingsSection.About -> aboutMenuFocus
        SettingsSection.Credits -> creditsMenuFocus
    }
    val context = LocalContext.current
    val githubUrl = "https://github.com/gbandszxc/lunaria-files"
    val hint = rememberTvHintState()
    val scope = rememberCoroutineScope()
    val checkUpdate = rememberUpdateCheck(hint)

    LaunchedEffect(Unit) { sectionMenuFocus.requestFocus() }

    Box(Modifier.fillMaxSize().onTvMenuKey { sectionMenuFocus.requestFocus() }.tvBackdrop()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(TvSpacing.xl),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.xl),
        ) {
            // 真正悬浮于背景之上的液态玻璃侧板，不贴屏边；
            // 横向内缩由各子项自理，底部返回 dock 需要更小的 4dp 内缩以与面板圆角同心。
            Column(
                Modifier
                    .width(SettingsSidebarWidth)
                    .fillMaxHeight()
                    .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel, elevationShadow = true)
                    .clip(TvPanelShape)
                    .padding(top = TvSpacing.lg),
            ) {
                Text(
                    text = "设置",
                    color = TvColors.TextPrimary,
                    style = TvType.pageTitle,
                    modifier = Modifier.padding(horizontal = TvSpacing.xl),
                )
                Spacer(Modifier.height(TvSpacing.sm))
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = TvSpacing.md)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SettingsMenuItem(
                        icon = TvIcons.Monitor,
                        text = SettingsSection.Display.title,
                        selected = section == SettingsSection.Display,
                        focusRequester = displayMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Display },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Film,
                        text = SettingsSection.Playback.title,
                        selected = section == SettingsSection.Playback,
                        focusRequester = playbackMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Playback },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.FileText,
                        text = SettingsSection.Text.title,
                        selected = section == SettingsSection.Text,
                        focusRequester = textMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Text },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Image,
                        text = SettingsSection.Image.title,
                        selected = section == SettingsSection.Image,
                        focusRequester = imageMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Image },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Folder,
                        text = SettingsSection.Files.title,
                        selected = section == SettingsSection.Files,
                        focusRequester = filesMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Files },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Keyboard,
                        text = SettingsSection.Shortcuts.title,
                        selected = section == SettingsSection.Shortcuts,
                        focusRequester = shortcutsMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Shortcuts },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Database,
                        text = SettingsSection.Cache.title,
                        selected = section == SettingsSection.Cache,
                        focusRequester = cacheMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Cache },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Grid, text = SettingsSection.Plugins.title,
                        selected = section == SettingsSection.Plugins, focusRequester = pluginsMenuFocus,
                        rightFocus = sectionContentFocus, onClick = { section = SettingsSection.Plugins },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.Info,
                        text = SettingsSection.About.title,
                        selected = section == SettingsSection.About,
                        focusRequester = aboutMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.About },
                    )
                    SettingsMenuItem(
                        icon = TvIcons.FileText,
                        text = SettingsSection.Credits.title,
                        selected = section == SettingsSection.Credits,
                        focusRequester = creditsMenuFocus,
                        rightFocus = sectionContentFocus,
                        onClick = { section = SettingsSection.Credits },
                    )
                }
                // 底部返回 dock：四周 4dp 内缩，药丸圆角与面板外圆角同心（18 - 4 = 14）；
                // 内容缩进 20dp（4 + 20 = 24）让图标与文字对齐上方导航项的图标列。
                Spacer(Modifier.height(TvSpacing.sm))
                SettingsMenuItem(
                    icon = TvIcons.ArrowLeft,
                    text = "返回",
                    selected = false,
                    focusRequester = backMenuFocus,
                    idleTint = TvColors.GlassPill,
                    idleRimColor = TvColors.OutlineVariant,
                    idleRimWidth = 0.75.dp,
                    contentPadding = TvSpacing.xl,
                    modifier = Modifier.padding(start = TvSpacing.xs, end = TvSpacing.xs, bottom = TvSpacing.xs),
                    onClick = onClose,
                )
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = TvSpacing.sm, vertical = TvSpacing.xs),
            ) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxHeight()) {
                    key(section) {
                        var confirmResetText by remember { mutableStateOf(false) }
                        var confirmResetShortcuts by remember { mutableStateOf(false) }
                        val isPluginSection = section == SettingsSection.Plugins
                        if (!isPluginSection) {
                            SettingsPageHeader(section.title) {
                                when (section) {
                                    SettingsSection.Text -> TextSettingsHeaderAction(
                                        hasCustomizations = !textReadingSettings.isDefault,
                                        menuFocus = textMenuFocus,
                                        resetAllFocus = textResetAllFocus,
                                        firstActionFocus = textActionFocus,
                                        onRequestResetAll = { confirmResetText = true },
                                    )
                                    SettingsSection.Shortcuts -> ShortcutSettingsHeaderAction(
                                        hasCustomizations = shortcuts.hasCustomizations(),
                                        menuFocus = shortcutsMenuFocus,
                                        resetAllFocus = shortcutResetAllFocus,
                                        firstActionFocus = shortcutActionFocus,
                                        onRequestResetAll = { confirmResetShortcuts = true },
                                    )
                                    else -> Unit
                                }
                            }
                        }
                        val contentModifier = Modifier.weight(1f).fillMaxWidth()
                        Column(
                            if (isPluginSection) contentModifier
                            else contentModifier.verticalScroll(rememberScrollState()),
                        ) {
                            when (section) {
                                SettingsSection.Display -> DisplaySettingsContent(
                                    fontScale = fontScale,
                                    menuFocus = displayMenuFocus,
                                    decreaseFontFocus = decreaseFontFocus,
                                    increaseFontFocus = increaseFontFocus,
                                    onFontScale = onFontScale,
                                )
                                SettingsSection.Playback -> PlaybackSettingsContent(
                                    seekStepSeconds = seekStepSeconds,
                                    onSeekStepChange = onSeekStepChange,
                                    videoDecoderPreference = videoDecoderPreference,
                                    onVideoDecoderChange = onVideoDecoderChange,
                                    rememberVideoPosition = rememberVideoPosition,
                                    onRememberVideoPositionChange = onRememberVideoPositionChange,
                                    menuFocus = playbackMenuFocus,
                                    firstActionFocus = playbackActionFocus,
                                    onScreenshotSettingError = { hint.show("无法更新截图设置，请重试") },
                                )
                                SettingsSection.Text -> TextSettingsContent(
                                    settings = textReadingSettings,
                                    menuFocus = textMenuFocus,
                                    firstActionFocus = textActionFocus,
                                    resetAllFocus = textResetAllFocus,
                                    confirmResetAll = confirmResetText,
                                    onDismissResetAll = { confirmResetText = false },
                                    onSaveNovel = onSaveNovelSettings,
                                    onSaveCode = onSaveCodeSettings,
                                    onSavePlain = onSavePlainSettings,
                                    onResetNovel = onResetNovelSettings,
                                    onResetCode = onResetCodeSettings,
                                    onResetPlain = onResetPlainSettings,
                                    onResetAll = onResetAllTextSettings,
                                    onMessage = hint::show,
                                )
                                SettingsSection.Image -> ImageSettingsContent(
                                    preloadCount = imagePreloadCount,
                                    menuFocus = imageMenuFocus,
                                    firstActionFocus = imageActionFocus,
                                    onSavePreloadCount = onSaveImagePreloadCount,
                                    onResetPreloadCount = onResetImagePreloadCount,
                                    onMessage = hint::show,
                                )
                                SettingsSection.Files -> FileSettingsContent(
                                    settings = recycleSettings,
                                    menuFocus = filesMenuFocus,
                                    firstActionFocus = recycleActionFocus,
                                    onChange = { settings ->
                                        scope.launch {
                                            try {
                                                onRecycleSettingsChange(settings)
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (_: Exception) {
                                                hint.show("无法更新回收站，请重试")
                                            }
                                        }
                                    },
                                )
                                SettingsSection.Shortcuts -> ShortcutSettingsContent(
                                    shortcuts = shortcuts,
                                    menuFocus = shortcutsMenuFocus,
                                    firstActionFocus = shortcutActionFocus,
                                    resetAllFocus = shortcutResetAllFocus,
                                    confirmResetAll = confirmResetShortcuts,
                                    onDismissResetAll = { confirmResetShortcuts = false },
                                    onBind = onBindShortcut,
                                    onClear = onClearShortcut,
                                    onReset = onResetShortcut,
                                    onResetAll = onResetAllShortcuts,
                                    onMessage = hint::show,
                                )
                                SettingsSection.Cache -> CacheSettingsContent(
                                    cacheSize = cacheSize,
                                    clearCache = clearCache,
                                    danmakuCacheSize = danmakuCacheSize,
                                    clearDanmaku = clearDanmaku,
                                    onFailure = { hint.show("清理缓存失败，请重试") },
                                    clearHistory = {
                                        try {
                                            clearHistory()
                                            hint.show("已清空打开历史")
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (_: Exception) {
                                            hint.show("清空打开历史失败，请重试")
                                        }
                                    },
                                    menuFocus = cacheMenuFocus,
                                    firstActionFocus = cacheContentFocus,
                                )
                                SettingsSection.Plugins -> PluginSettingsContent(section.title, pluginsMenuFocus, pluginsActionFocus, hint::show)
                                SettingsSection.About -> AboutContent(
                                    version = "v${BuildConfig.VERSION_NAME} / ${deviceReleaseAbi.ifEmpty { "unknown" }}",
                                    menuFocus = aboutMenuFocus,
                                    firstActionFocus = aboutActionFocus,
                                    onCheckUpdate = checkUpdate,
                                    onOpenGithub = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, githubUrl.toUri()))
                                        }
                                    },
                                )
                                SettingsSection.Credits -> CreditsContent(
                                    menuFocus = creditsMenuFocus,
                                    firstActionFocus = creditsActionFocus,
                                    onOpenLink = { url ->
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                                        } catch (_: ActivityNotFoundException) {
                                            hint.show("此设备没有可打开链接的浏览器")
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        TvHintHost(
            state = hint,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp)
                .zIndex(10f),
        )
    }
}

@Composable
internal fun SettingsPageHeader(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = TvSizes.actionCompact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            color = TvColors.TextPrimary,
            style = TvType.pageTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
    Spacer(Modifier.height(14.dp))
}

/**
 * 去除图标与文字间的圆点，选中态使用轻透玻璃胶囊 + Accent 图标，聚焦态使用冰白光学胶囊。
 */
@Composable
private fun SettingsMenuItem(
    icon: ImageVector,
    text: String,
    selected: Boolean,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    rightFocus: FocusRequester? = null,
    idleTint: Color = Color.Transparent,
    idleRimColor: Color? = null,
    idleRimWidth: Dp = 0.dp,
    contentPadding: Dp = TvSpacing.md,
    onClick: () -> Unit,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    var focused by remember { mutableStateOf(false) }
    val contentColor by animateColorAsState(
        targetValue = when {
            focused -> TvColors.OnFocus
            selected -> TvColors.TextPrimary
            else -> TvColors.TextSecondary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "$text-color",
    )
    val iconColor by animateColorAsState(
        targetValue = when {
            focused -> TvColors.OnFocus
            selected -> TvColors.Accent
            else -> TvColors.TextSecondary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "$text-icon",
    )

    Row(
        modifier
            .fillMaxWidth()
            .height(SettingsMenuItemHeight)
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = focused,
                style = TvFocusStyle.LuminousPill,
                idleTint = if (selected) TvColors.GlassSelected else idleTint,
                idleRimColor = if (selected) TvColors.GlassSelectedRim else idleRimColor,
                idleRimWidth = if (selected) 0.75.dp else idleRimWidth,
                scaleOnFocus = 1.02f,
            )
            .clip(TvControlShape)
            .then(if (rightFocus == null) Modifier else Modifier.focusProperties { right = rightFocus })
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvTabClick(
                selected = selected,
                onClick = {
                    focusRequester.requestFocus()
                    onClick()
                },
            )
            .padding(horizontal = contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(TvSizes.icon),
        )
        Text(
            text = text,
            color = contentColor,
            style = TvType.label,
            maxLines = 1,
        )
    }
}

@Composable
private fun DisplaySettingsContent(
    fontScale: Float,
    menuFocus: FocusRequester,
    decreaseFontFocus: FocusRequester,
    increaseFontFocus: FocusRequester,
    onFontScale: (Float) -> Unit,
) {
    val percentage = fontScalePercent(fontScale)

    Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
        SettingsGroup {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = SettingsRowMinHeight)
                    .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.md),
            ) {
                Text(
                    text = "界面缩放",
                    color = TvColors.TextPrimary,
                    style = TvType.rowTitle,
                )
                Spacer(Modifier.height(TvSpacing.xs))
                Text(
                    text = "调整电视端的信息密度；尺寸和文字同步变化，100% 为应用标准大小，更改会立即生效。",
                    color = TvColors.TextSecondary,
                    style = SettingsDescriptionStyle,
                )
                Spacer(Modifier.height(TvSpacing.md))
                TvPercentagePicker(
                    value = percentage,
                    range = DisplayScaleRange,
                    onValueChange = { onFontScale(it / 100f) },
                    decreaseModifier = Modifier.focusRequester(decreaseFontFocus).focusProperties { left = menuFocus },
                    increaseModifier = Modifier.focusRequester(increaseFontFocus),
                    decreaseLabel = "缩小界面",
                    increaseLabel = "放大界面",
                ) {
                    TvActionButton(
                        icon = TvIcons.RefreshCw,
                        label = "恢复默认",
                        onClick = { onFontScale(1f) },
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier.focusProperties { right = FocusRequester.Cancel },
                    )
                }
            }
        }

        // 实时缩放样张卡：直观感受当前比例在列表中的视距可读性
        SettingsGroup {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.md),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "当前比例效果预览",
                    color = TvColors.TextSecondary,
                    style = TvType.caption,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TvColors.GlassSunken, TvInputShape)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(TvFileKindColors.VideoGradient.first, TvThumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TvIcons.Film,
                            contentDescription = null,
                            tint = TvFileKindColors.VideoIcon,
                            modifier = Modifier.size(TvSizes.iconLarge),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "4K HDR 测试样片.mkv",
                            color = TvColors.TextPrimary,
                            style = TvType.rowTitle,
                            maxLines = 1,
                        )
                        Text(
                            text = "2.4 GB  ·  视频文件",
                            color = TvColors.TextSecondary,
                            style = TvType.meta,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackSettingsContent(
    seekStepSeconds: Int,
    onSeekStepChange: (Int) -> Unit,
    videoDecoderPreference: VideoDecoderPreference,
    onVideoDecoderChange: (VideoDecoderPreference) -> Unit,
    rememberVideoPosition: Boolean,
    onRememberVideoPositionChange: (Boolean) -> Unit,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onScreenshotSettingError: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playbackSettings = remember(context) { PlaybackSettingsRepository(context) }
    val screenshot by playbackSettings.videoScreenshot.collectAsState(initial = VideoScreenshotSettings())
    val connectionsStore = remember(context) { SmbConnectionRepository(context) }
    val connections by connectionsStore.all.collectAsState(initial = null)
    val seekFocus = remember { FocusRequester() }
    val codecFocus = remember { FocusRequester() }
    val rememberPositionFocus = remember { FocusRequester() }
    val screenshotModeFocus = remember { FocusRequester() }
    val screenshotFormatFocus = remember { FocusRequester() }
    val screenshotPathFocus = remember { FocusRequester() }
    var showCodecSupport by remember { mutableStateOf(false) }
    var chooseScreenshotPath by remember { mutableStateOf(false) }

    fun updateScreenshotSetting(update: suspend () -> Unit) {
        scope.launch {
            try {
                update()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onScreenshotSettingError()
            }
        }
    }

    SettingsGroup {
        PlaybackSettingOptions(
            title = "解码模式",
            description = "智能硬解+ 优先硬解视频，按需软解音频，遇到不兼容的封装时切换引擎。",
        ) {
            VideoDecoderPreference.entries.forEachIndexed { index, preference ->
                val isSelected = preference == videoDecoderPreference
                TvActionButton(
                    icon = if (isSelected) TvIcons.Check else if (preference == VideoDecoderPreference.SoftwareFirst) TvIcons.Film else TvIcons.Monitor,
                    label = preference.label,
                    onClick = { onVideoDecoderChange(preference) },
                    selected = isSelected,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .then(if (isSelected) Modifier.focusRequester(firstActionFocus) else Modifier)
                        .focusProperties {
                            if (index == 0) left = menuFocus
                            if (index == VideoDecoderPreference.entries.lastIndex) right = FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = seekFocus
                        }
                        .semantics { selected = isSelected },
                )
            }
        }
        SettingsGroupDivider()
        PlaybackSettingOptions(
            title = "快进 / 快退步长",
            description = "设置视频播放页快进与快退按钮单次跳跃的时间长度。",
        ) {
            PlaybackSettingsRepository.SUPPORTED_SEEK_STEPS.forEachIndexed { index, seconds ->
                val isSelected = seconds == seekStepSeconds
                TvActionButton(
                    icon = if (isSelected) TvIcons.Check else TvIcons.Timer,
                    label = "$seconds 秒",
                    onClick = { onSeekStepChange(seconds) },
                    selected = isSelected,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(seekFocus) else Modifier)
                        .focusProperties {
                            if (index == 0) left = menuFocus
                            if (index == PlaybackSettingsRepository.SUPPORTED_SEEK_STEPS.lastIndex) right = FocusRequester.Cancel
                            up = firstActionFocus
                            down = codecFocus
                        },
                )
            }
        }
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Info,
            title = "编码支持",
            description = "查看当前设备报告的视频硬解与软解能力。",
            detail = "检测",
            modifier = Modifier.focusRequester(codecFocus).focusProperties {
                up = seekFocus
                left = menuFocus
                right = FocusRequester.Cancel
                down = rememberPositionFocus
            },
            onClick = { showCodecSupport = true },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.History,
            title = "记忆播放位置",
            description = "再次打开视频时从上次的位置继续播放。",
            checked = rememberVideoPosition,
            modifier = Modifier.focusRequester(rememberPositionFocus).focusProperties {
                up = codecFocus
                left = menuFocus
                right = FocusRequester.Cancel
                down = screenshotModeFocus
            },
            onClick = { onRememberVideoPositionChange(!rememberVideoPosition) },
        )
        SettingsGroupDivider()
        PlaybackSettingOptions(
            title = "截图内容",
            description = "控制栏隐藏时按遥控器下键，或点击顶栏截图按钮保存画面。",
        ) {
            for (includeSubtitles in listOf(true, false)) {
                val isSelected = screenshot.includeExternalSubtitles == includeSubtitles
                TvActionButton(
                    icon = if (isSelected) TvIcons.Check else TvIcons.Image,
                    label = if (includeSubtitles) "画面 + 外挂字幕" else "仅画面",
                    selected = isSelected,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .then(if (isSelected) Modifier.focusRequester(screenshotModeFocus) else Modifier)
                        .focusProperties {
                            up = rememberPositionFocus
                            down = screenshotFormatFocus
                            if (includeSubtitles) left = menuFocus else right = FocusRequester.Cancel
                        }
                        .semantics { selected = isSelected },
                    onClick = { updateScreenshotSetting { playbackSettings.setScreenshotSubtitles(includeSubtitles) } },
                )
            }
        }
        SettingsGroupDivider()
        PlaybackSettingOptions(
            title = "截图格式",
            description = "JPG 质量为 90，PNG 无损保存。",
        ) {
            for (format in ScreenshotFormat.entries) {
                val isSelected = screenshot.format == format
                TvActionButton(
                    icon = if (isSelected) TvIcons.Check else TvIcons.Image,
                    label = format.extension.uppercase(),
                    selected = isSelected,
                    labelMode = TvLabelMode.Always,
                    modifier = Modifier
                        .then(if (isSelected) Modifier.focusRequester(screenshotFormatFocus) else Modifier)
                        .focusProperties {
                            up = screenshotModeFocus
                            down = screenshotPathFocus
                            if (format == ScreenshotFormat.Jpg) left = menuFocus else right = FocusRequester.Cancel
                        }
                        .semantics { selected = isSelected },
                    onClick = { updateScreenshotSetting { playbackSettings.setScreenshotFormat(format) } },
                )
            }
        }
        SettingsGroupDivider()
        val directory = screenshot.directory
        val path = if (directory == null) defaultScreenshotPath(context) else {
            val source = if (directory.sourceKey == "local") "本机" else
                connections.orEmpty().firstOrNull { "smb:${it.id}" == directory.sourceKey }?.name ?: "网络"
            if (directory.path.isEmpty()) "$source（根目录）" else "$source / ${directory.path}"
        }
        SettingsRow(
            icon = TvIcons.Folder,
            title = "截图保存位置",
            description = path,
            detail = "选择目录",
            modifier = Modifier.focusRequester(screenshotPathFocus).focusProperties {
                up = screenshotFormatFocus
                left = menuFocus
                right = FocusRequester.Cancel
                down = FocusRequester.Cancel
            },
            onClick = { chooseScreenshotPath = true },
        )
    }
    if (showCodecSupport) VideoCodecSupportDialog {
        showCodecSupport = false
        codecFocus.requestFocus()
    }
    if (chooseScreenshotPath) ScreenshotDirectoryDialog(
        current = screenshot.directory,
        connections = connections.orEmpty(),
        connectionsLoaded = connections != null,
        onSave = playbackSettings::setScreenshotDirectory,
        onClose = {
            chooseScreenshotPath = false
            screenshotPathFocus.requestFocus()
        },
    )
}

@Composable
private fun PlaybackSettingOptions(title: String, description: String, content: @Composable RowScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SettingsRowMinHeight)
            .padding(horizontal = TvSpacing.lg, vertical = TvSpacing.md),
    ) {
        Text(title, color = TvColors.TextPrimary, style = TvType.rowTitle)
        Spacer(Modifier.height(TvSpacing.xs))
        Text(description, color = TvColors.TextSecondary, style = SettingsDescriptionStyle)
        Spacer(Modifier.height(TvSpacing.md))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
            content = content,
        )
    }
}

@Composable
private fun CacheSettingsContent(
    cacheSize: suspend () -> Long,
    clearCache: suspend () -> Unit,
    danmakuCacheSize: suspend () -> Long,
    clearDanmaku: suspend () -> Unit,
    onFailure: () -> Unit,
    clearHistory: suspend () -> Unit,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
) {
    var size by remember { mutableStateOf<Long?>(null) }
    var danmakuBytes by remember { mutableStateOf<Long?>(null) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    val cancelFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    suspend fun refresh() { size = cacheSize(); danmakuBytes = danmakuCacheSize() }
    fun clear(action: suspend () -> Unit) {
        scope.launch {
            try { action() } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { onFailure() }
            refresh()
        }
    }
    LaunchedEffect(Unit) { refresh() }

    SettingsGroup {
        SettingsRow(
            icon = TvIcons.Database,
            title = "当前缓存",
            description = "媒体缩略图、弹幕与临时文件",
            detail = size?.let(Formatters::size) ?: "正在统计…",
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Trash2,
            title = "清理缓存",
            description = "不影响已保存的 SMB 连接和显示设置。",
            detail = "清理",
            modifier = Modifier.focusRequester(firstActionFocus)
                .focusProperties { left = menuFocus },
            enabled = size != null && size != 0L,
            onClick = { clear(clearCache) },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Trash2, title = "清理弹幕缓存", description = "仅删除下载和导入的弹幕副本。",
            detail = danmakuBytes?.let(Formatters::size) ?: "正在统计…",
            modifier = Modifier.focusProperties { left = menuFocus },
            enabled = (danmakuBytes ?: 0L) > 0, onClick = { clear(clearDanmaku) },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.History,
            title = "清空打开历史",
            description = "删除本机和 SMB 文件的打开记录。",
            detail = "清空",
            modifier = Modifier.focusProperties { left = menuFocus },
            onClick = { confirmClearHistory = true },
        )
    }

    TvDialog(
        visible = confirmClearHistory,
        onDismissRequest = { confirmClearHistory = false },
        title = "清空打开历史？",
        content = {
            Text("所有文件打开记录将被删除。", color = TvColors.TextSecondary, style = TvType.body)
        },
        actions = {
            LaunchedEffect(Unit) { cancelFocus.requestFocus() }
            TvActionButton(
                null, "取消", { confirmClearHistory = false },
                modifier = Modifier.focusRequester(cancelFocus),
                labelMode = TvLabelMode.Always,
            )
            TvActionButton(
                null, "清空", {
                    confirmClearHistory = false
                    scope.launch { clearHistory() }
                },
                tone = TvActionTone.Destructive,
                labelMode = TvLabelMode.Always,
            )
        },
    )
}

@Composable
private fun AboutContent(
    version: String,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onCheckUpdate: () -> Unit,
    onOpenGithub: () -> Unit,
) {
    var showUpdatePreview by remember { mutableStateOf(false) }
    SettingsGroup {
        SettingsRow(
            icon = TvIcons.Info,
            title = "项目信息",
            description = "本地与 SMB / NAS 媒体文件管理器",
            detail = version,
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.RefreshCw,
            title = "检查更新",
            description = "在 GitHub 上查找适用于此设备的新版本",
            modifier = Modifier.focusRequester(firstActionFocus)
                .focusProperties { left = menuFocus },
            onClick = onCheckUpdate,
        )
        if (BuildConfig.DEBUG) {
            SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.Eye,
                title = "预览更新样式",
                description = "用示例版本查看更新提示",
                modifier = Modifier.focusProperties { left = menuFocus },
                onClick = { showUpdatePreview = true },
            )
        }
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.Github,
            title = "GitHub",
            description = "github.com/gbandszxc/lunaria-files",
            detail = "打开",
            modifier = Modifier.focusProperties { left = menuFocus },
            onClick = onOpenGithub,
        )
    }
    if (BuildConfig.DEBUG && showUpdatePreview) {
        AppUpdatePreview(onDismiss = { showUpdatePreview = false })
    }
}

private data class ThirdPartyCredit(val name: String, val attribution: String, val url: String, val linkLabel: String = "查看许可")

private val thirdPartyCredits = listOf(
    ThirdPartyCredit(
        "MiSans", "小米科技 · 界面与字幕字体 · MiSans 字体许可协议",
        "https://hyperos.mi.com/font/download",
    ),
    ThirdPartyCredit(
        "Lucide", "Lucide 与 Feather 贡献者 · 图标参考 · ISC / MIT",
        "https://lucide.dev/license",
    ),
    ThirdPartyCredit(
        "AndroidX", "Android Jetpack · Compose、Room、Media3、WebKit 与 ExifInterface · Apache 2.0",
        "https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt",
    ),
    ThirdPartyCredit(
        "ZXing", "Sean Owen 与贡献者 · 局域网协同二维码编码 · Apache 2.0",
        "https://github.com/zxing/zxing/blob/master/LICENSE",
    ),
    ThirdPartyCredit(
        "Media3 FFmpeg 音频扩展", "Jellyfin、AndroidX 与 FFmpeg 贡献者 · 音频软解 · GPL 3.0",
        "https://github.com/jellyfin/jellyfin-androidx-media/tree/v1.9.0%2B1", "查看源码",
    ),
    ThirdPartyCredit(
        "libmpv-android", "mpv、FFmpeg 与 libmpv-android 贡献者 · 视频兼容播放 · GPL 3.0",
        "https://www.gnu.org/licenses/gpl-3.0.html",
    ),
    ThirdPartyCredit(
        "libass-android", "peerless2012 · Android 字幕渲染接口 · MIT",
        "https://github.com/peerless2012/libass-android/blob/v0.5.1/LICENSE",
    ),
    ThirdPartyCredit(
        "libass", "libass 贡献者 · ASS/SSA 字幕渲染 · ISC",
        "https://github.com/libass/libass/blob/bbb3c7f1570a4a021e52683f3fbdf74fe492ae84/COPYING",
    ),
    ThirdPartyCredit(
        "Coil", "Coil 贡献者 · 图片加载、动图与 SVG · Apache 2.0",
        "https://github.com/coil-kt/coil/blob/3.4.0/LICENSE.txt",
    ),
    ThirdPartyCredit(
        "jsoup", "Jonathan Hedley 与贡献者 · 电子书与 HTML 正文解析 · MIT",
        "https://jsoup.org/license",
    ),
    ThirdPartyCredit(
        "AndroidSVG", "Paul LeBeau 与贡献者 · 静态矢量图渲染 · Apache 2.0",
        "https://github.com/BigBadaboom/androidsvg",
    ),
    ThirdPartyCredit(
        "APNG4Android", "penfeizhou 与贡献者 · APNG 与动态 WebP · Apache 2.0",
        "https://github.com/penfeizhou/APNG4Android/blob/master/LICENSE",
    ),
    ThirdPartyCredit(
        "libavif", "AOMedia 与贡献者 · AVIF 解码，含 dav1d、libyuv · BSD",
        "https://github.com/AOMediaCodec/libavif/blob/841110fd/LICENSE",
    ),
    ThirdPartyCredit(
        "libjxl", "JPEG XL 项目与贡献者 · JPEG XL 解码 · BSD 3-Clause",
        "https://github.com/libjxl/libjxl/blob/v0.13.0/LICENSE",
    ),
    ThirdPartyCredit(
        "libheif", "Dirk Farin 与贡献者 · HEIF 容器与分块解码 · LGPL 3.0 或更高版本",
        "https://github.com/strukturag/libheif/blob/v1.23.7/COPYING",
    ),
    ThirdPartyCredit(
        "libde265", "struktur AG 与贡献者 · HEIC 图片解码 · LGPL 3.0 或更高版本",
        "https://github.com/strukturag/libde265/blob/v1.1.3/COPYING",
    ),
    ThirdPartyCredit(
        "ImageKodec", "Yuroyami 与贡献者 · TIFF、照片方向识别与解码回退 · Apache 2.0",
        "https://github.com/yuroyami/ImageKodec",
    ),
    ThirdPartyCredit(
        "SMBJ", "Jeroen van Erp 与贡献者 · SMB 文件访问 · Apache 2.0",
        "https://www.apache.org/licenses/LICENSE-2.0",
    ),
    ThirdPartyCredit(
        "DCE/RPC", "Rapid7 · SMB 共享枚举 · BSD 3-Clause",
        "https://opensource.org/license/bsd-3-clause",
    ),
    ThirdPartyCredit(
        "Zip4j", "Srikanth Reddy Lingala 与贡献者 · ZIP 解压 · Apache 2.0",
        "https://github.com/srikanth-lingala/zip4j/blob/master/LICENSE",
    ),
    ThirdPartyCredit(
        "7-Zip-JBinding-4Android", "Igor Pavlov、Boris Brodski、Fredrik Claesson · RAR 与 7z 解压 · LGPL 2.1 / unRAR",
        "https://github.com/omicronapps/7-Zip-JBinding-4Android/blob/Release-16.02-2.03/License.txt",
    ),
    ThirdPartyCredit(
        "弹弹play开放弹幕网络", "弹弹play · 动画剧集匹配与在线弹幕数据服务",
        "https://doc.dandanplay.com/open/", "查看服务",
    ),
)

@Composable
private fun CreditsContent(
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onOpenLink: (String) -> Unit,
) {
    val rowFocus = remember(firstActionFocus) {
        List(thirdPartyCredits.size) { index -> if (index == 0) firstActionFocus else FocusRequester() }
    }
    SettingsGroup {
        thirdPartyCredits.forEachIndexed { index, credit ->
            if (index > 0) SettingsGroupDivider()
            SettingsRow(
                icon = TvIcons.FileText,
                title = credit.name,
                description = credit.attribution,
                detail = credit.linkLabel,
                modifier = Modifier.focusRequester(rowFocus[index]).focusProperties {
                    left = menuFocus
                    right = FocusRequester.Cancel
                    up = rowFocus.getOrNull(index - 1) ?: FocusRequester.Cancel
                    down = rowFocus.getOrNull(index + 1) ?: FocusRequester.Cancel
                },
                onClick = { onOpenLink(credit.url) },
            )
        }
    }
}

@Composable
private fun FileSettingsContent(
    settings: RecycleSettings,
    menuFocus: FocusRequester,
    firstActionFocus: FocusRequester,
    onChange: (RecycleSettings) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val retentionFocus = remember { FocusRequester() }
    SettingsGroup {
        SettingsRow(
            icon = TvIcons.Trash2,
            title = "回收站",
            description = "保留本机已删除的文件。网络文件将永久删除。",
            checked = settings.enabled,
            modifier = Modifier.focusRequester(firstActionFocus).focusProperties { left = menuFocus },
            onClick = { onChange(settings.copy(enabled = !settings.enabled)) },
        )
        SettingsGroupDivider()
        SettingsRow(
            icon = TvIcons.History,
            title = "自动删除时间",
            description = "可设为 0–90 天。设为 0 天时立即清理。",
            detail = "${settings.days} 天",
            enabled = settings.enabled,
            modifier = Modifier.focusRequester(retentionFocus).focusProperties { left = menuFocus },
            onClick = { editing = true },
        )
    }
    if (editing) {
        FileInputDialog(
            title = "自动删除时间",
            label = "保留天数（0–90）",
            action = "保存",
            initial = settings.days.toString(),
            keyboard = KeyboardType.Number,
            valid = { value -> value.toIntOrNull() in 0..90 },
            onDismiss = { editing = false },
            onSubmit = { value ->
                editing = false
                onChange(settings.copy(days = value.toInt()))
            },
        )
    }
}

@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .focusGroup()
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel, elevationShadow = true)
            .clip(TvPanelShape)
            .padding(TvSpacing.xs),
        content = content,
    )
}

@Composable
internal fun SettingsGroupDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = TvSpacing.xl)
            .height(1.dp)
            .background(TvColors.Divider),
    )
}

@Composable
internal fun SettingsRow(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    checked: Boolean? = null,
    onClick: (() -> Unit)? = null,
) {
    val motionEnabled = LocalTvMotionEnabled.current
    var focused by remember { mutableStateOf(false) }
    val interactive = onClick != null
    val active = interactive && enabled
    val isFocused = interactive && focused
    val disabledAlpha = 0.45f

    val titleColor by animateColorAsState(
        targetValue = when {
            isFocused -> TvColors.OnFocus
            interactive && !enabled -> TvColors.TextPrimary.copy(alpha = disabledAlpha)
            else -> TvColors.TextPrimary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "$title-color",
    )
    val supportingColor by animateColorAsState(
        targetValue = when {
            isFocused -> TvColors.OnFocusMuted
            interactive && !enabled -> TvColors.TextSecondary.copy(alpha = disabledAlpha)
            else -> TvColors.TextSecondary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "$title-supporting-color",
    )
    val iconColor by animateColorAsState(
        targetValue = when {
            isFocused -> TvColors.OnFocus
            interactive && !enabled -> TvColors.TextSecondary.copy(alpha = disabledAlpha)
            interactive -> TvColors.Accent
            else -> TvColors.TextSecondary
        },
        animationSpec = TvMotion.colorSpec(motionEnabled),
        label = "$title-icon-color",
    )
    val surfaceModifier = if (interactive) {
        Modifier
            .tvLuminousFocus(
                shape = TvControlShape,
                focused = isFocused,
                style = TvFocusStyle.LuminousPill,
                idleTint = Color.Transparent,
                scaleOnFocus = 1f,
            )
            .clip(TvControlShape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .then(if (checked == null) Modifier else Modifier.semantics { toggleableState = ToggleableState(checked) })
            .tvClickable(enabled = active, role = if (checked == null) Role.Button else Role.Switch, onClick = { onClick() })
    } else {
        Modifier
    }

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = SettingsRowMinHeight)
            .then(surfaceModifier)
            .padding(horizontal = TvSpacing.lg, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(TvSizes.icon),
        )
        Spacer(Modifier.width(TvSpacing.md))
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    color = titleColor,
                    style = TvType.rowTitle,
                    maxLines = 1,
                )
                detail?.let {
                    Spacer(Modifier.width(TvSpacing.md))
                    Text(
                        text = it,
                        color = supportingColor,
                        style = TvType.meta,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = description,
                color = supportingColor,
                style = SettingsDescriptionStyle,
            )
        }
        if (checked != null) {
            Spacer(Modifier.width(TvSpacing.md))
            TvToggleTrack(
                checked = checked,
                modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else disabledAlpha },
                onLightSurface = isFocused,
            )
        }
    }
}
