package com.github.gbandszxc.lunariafiles.browser.reader

import android.app.ActivityManager.TaskDescription
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.browser.BrowserContracts
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingOptions
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutBindings
import com.github.gbandszxc.lunariafiles.data.persistence.ShortcutSettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.TextSettingsRepository
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.preview.TextPreview
import com.github.gbandszxc.lunariafiles.ui.theme.LocalAppShortcuts
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import java.io.File
import kotlinx.coroutines.Job

/**
 * 网页净化阅读模式独立页面：在主进程运行并复用 Lunaria 双页小说排版与全局字体、纸色设置，
 * 不向文件浏览阅读历史写入临时缓存记录，并在退出时清理临时正文文件。
 */
class WebReaderActivity : ComponentActivity() {
    private var tempReaderFile: File? = null
    private var activeReaderJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureTaskDescription()
        hideSystemBars()

        val rawPath = intent.getStringExtra(BrowserContracts.EXTRA_READER_HTML_PATH)?.trim()
        val rawTitle = intent.getStringExtra(BrowserContracts.EXTRA_TITLE)?.trim().orEmpty()
        val rawUrl = intent.getStringExtra(BrowserContracts.EXTRA_URL)?.trim().orEmpty()
        val displayTitle = rawTitle.ifBlank { rawUrl.ifBlank { "网页阅读" } }

        val candidateFile = rawPath?.takeIf { it.isNotEmpty() }?.let(::File)
        tempReaderFile = candidateFile
        val readableFile = candidateFile?.takeIf { it.exists() && it.isFile && it.canRead() }

        val displaySettings = DisplaySettingsRepository(applicationContext)
        val shortcutSettings = ShortcutSettingsRepository(applicationContext)
        val textSettings = TextSettingsRepository(applicationContext)

        setContent {
            TvTheme {
                val fontScale: Float? by displaySettings.fontScale.collectAsState(initial = null)
                val shortcuts by shortcutSettings.bindings.collectAsState(initial = ShortcutBindings.Default)

                TvDisplayScale(fontScale = fontScale) {
                    CompositionLocalProvider(LocalAppShortcuts provides shortcuts) {
                        if (readableFile == null) {
                            WebReaderErrorScreen(
                                message = "无法读取网页正文，请返回后重试",
                                subtitle = rawUrl.takeIf { it.isNotEmpty() },
                                onClose = { finish() },
                            )
                        } else {
                            val controller = remember(readableFile) {
                                val localSource = LocalFileSource(readableFile.parentFile ?: cacheDir)
                                val item = FileItem(
                                    name = readableFile.name,
                                    handle = FileHandle(localSource.key, SourceKind.Local, readableFile.name),
                                    kind = FileKind.Text,
                                    size = readableFile.length(),
                                    modifiedAtMillis = readableFile.lastModified(),
                                )
                                ReaderController(
                                    media = StreamingMedia(localSource, item),
                                    restore = { ReadingState(options = ReadingOptions(mode = ReadingMode.Novel)) },
                                    save = {},
                                    observeSettings = { textSettings.settings },
                                    readSettings = { textSettings.read() },
                                    saveNovel = textSettings::saveNovel,
                                    saveCode = textSettings::saveCode,
                                    savePlain = textSettings::savePlain,
                                    resetNovel = textSettings::resetNovel,
                                    resetCode = textSettings::resetCode,
                                    resetPlain = textSettings::resetPlain,
                                )
                            }

                            LaunchedEffect(controller) {
                                val job = coroutineContext[Job]
                                activeReaderJob = job
                                try {
                                    controller.run {}
                                } finally {
                                    if (activeReaderJob === job) {
                                        activeReaderJob = null
                                    }
                                }
                            }

                            DisposableEffect(controller) {
                                onDispose {
                                    activeReaderJob?.cancel()
                                    activeReaderJob = null
                                }
                            }

                            TextPreview(
                                name = displayTitle,
                                state = PreviewState(reader = controller),
                                onBack = { finish() },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    override fun onDestroy() {
        activeReaderJob?.cancel()
        activeReaderJob = null
        if (isFinishing) {
            tempReaderFile?.let { file ->
                runCatching {
                    if (file.exists()) {
                        file.delete()
                    }
                }
            }
        }
        super.onDestroy()
    }

    private fun configureTaskDescription() {
        val appName = getString(R.string.app_name)
        @Suppress("DEPRECATION")
        val taskDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            TaskDescription.Builder().setLabel(appName).build()
        } else {
            TaskDescription(appName)
        }
        setTaskDescription(taskDescription)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun WebReaderErrorScreen(
    message: String,
    subtitle: String?,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    BackHandler(onBack = onClose)
    LaunchedEffect(closeFocus) {
        closeFocus.requestFocus()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .tvBackdrop(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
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
                style = TvType.sectionTitle,
                textAlign = TextAlign.Center,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TvActionButton(
                icon = TvIcons.X,
                label = "关闭",
                onClick = onClose,
                labelMode = TvLabelMode.Always,
                tone = TvActionTone.Primary,
                contentDescription = "关闭",
                modifier = Modifier.focusRequester(closeFocus),
            )
        }
    }
}
