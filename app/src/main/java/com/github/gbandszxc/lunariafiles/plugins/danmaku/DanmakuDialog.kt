package com.github.gbandszxc.lunariafiles.plugins.danmaku

import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.persistence.PluginRepository
import com.github.gbandszxc.lunariafiles.domain.CacheRepository
import com.github.gbandszxc.lunariafiles.plugins.VideoPluginSession
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.components.*
import com.github.gbandszxc.lunariafiles.ui.preview.VideoScreenshotToastState
import com.github.gbandszxc.lunariafiles.ui.preview.VideoTrackKind
import com.github.gbandszxc.lunariafiles.ui.preview.VideoTrackPickerDialog
import com.github.gbandszxc.lunariafiles.ui.theme.*
import kotlinx.coroutines.CancellationException
import java.io.IOException

internal data class LoadedDanmaku(val name: String, val comments: List<Comment>, val shift: Long = 0, val file: FileHandle? = null)

internal class DanmakuSession(private val media: StreamingMedia) : VideoPluginSession {
    override val actionLabel = "弹幕匹配"
    override val actionIcon get() = TvIcons.Danmaku
    override var screenshotOverlay: View? = null
        private set
    private var track by mutableStateOf<LoadedDanmaku?>(null)

    @Composable override fun Overlay(player: Player) {
        val active = track ?: return
        val context = LocalContext.current
        val settings = remember(context) { PluginRepository(context).options(PluginRepository.DANMAKU_ID) }
        val values by settings.collectAsStateWithLifecycle(initialValue = null)
        values?.let {
            val options = remember(it) { DanmakuOptions(it) }
            DanmakuLayer(player, active.comments, active.shift, options) { view ->
                screenshotOverlay = view.takeIf { options.includeInScreenshot }
            }
        }
    }

    @Composable override fun Dialog(player: Player, toast: VideoScreenshotToastState?, close: () -> Unit) {
        val context = LocalContext.current
        val relay = remember(context) { DandanRelay(context) }
        val client = remember(context) { DandanClient(CacheRepository(context), relay::request) }
        DanmakuDialog(client, relay, media, player.duration, track, toast, onLoaded = { track = it; close() }, onClose = close)
    }
}

private sealed interface Request {
    data object Match : Request
    data class Search(val query: EpisodeQuery) : Request
    data class Load(val episode: Episode) : Request
}

@Composable
internal fun DanmakuDialog(
    client: DandanClient, relay: DandanRelay, media: StreamingMedia, duration: Long, track: LoadedDanmaku?,
    toast: VideoScreenshotToastState? = null, onLoaded: (LoadedDanmaku?) -> Unit, onClose: () -> Unit,
) {
    var form by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf(guessEpisode(media.item.name, media.item.handle.path)) }
    var request by remember { mutableStateOf<Request?>(null) }
    var afterLogin by remember { mutableStateOf<Request?>(null) }
    var login by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf(emptyList<Episode>()) }
    var notice by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }

    // 加载成功后弹窗会关闭，用右下角通知反馈结果，避免弹幕较少时无法确认是否匹配成功。
    suspend fun load(episode: Episode, viaMatch: Boolean = false) {
        val comments = client.comments(episode)
        require(comments.isNotEmpty()) { "这一集暂无可播放弹幕，可换一组结果或从文件导入" }
        toast?.showInfo(
            if (viaMatch) "弹幕匹配成功" else "弹幕已加载",
            "${episode.label} · ${comments.size} 条",
        )
        onLoaded(LoadedDanmaku(episode.label, comments, episode.shiftMs))
    }
    LaunchedEffect(request) {
        val action = request ?: return@LaunchedEffect
        notice = when (action) {
            Request.Match -> "正在识别视频…"
            is Request.Search -> "正在搜索剧集…"
            is Request.Load -> "正在加载弹幕…"
        }
        failed = false
        try {
                when (action) {
                    is Request.Load -> load(action.episode)
                    else -> {
                        val result = if (action is Request.Search) MatchResult(false, client.search(action.query))
                        else client.match(media, duration)
                        if (result.exact) load(result.episodes.single(), viaMatch = true)
                    else {
                        candidates = if (action == Request.Match && result.episodes.isEmpty() && query.title.length >= 2 && query.episode.isNotEmpty()) {
                            client.search(query)
                        } else result.episodes
                        notice = if (candidates.isEmpty()) "没有匹配的剧集，可按名称搜索或从文件导入。" else "请选择对应剧集"
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: GitHubLoginRequired) {
            afterLogin = action
            notice = "登录 GitHub 后可继续联网获取弹幕，也可从文件导入。"
        } catch (_: IOException) {
            failed = true
            notice = "无法读取文件或连接弹幕服务，可重试或从文件导入。"
        } catch (error: Exception) {
            failed = true
            notice = if (error is IllegalArgumentException || error is IllegalStateException) error.message.orEmpty()
                else "无法解析弹幕服务的响应，请重试。"
        } finally {
            if (request == action) request = null
        }
    }

    if (login) {
        GitHubDeviceDialog(relay, { login = false }, {
            login = false
            request = afterLogin ?: Request.Match
            afterLogin = null
        })
        return
    }
    if (importing) {
        VideoTrackPickerDialog(media, VideoTrackKind.Danmaku, emptyList(), track?.file, emptyList(), null, {},
            onSelectFile = { item ->
                val comments = client.import(media, item)
                require(comments.isNotEmpty()) { "此文件没有可播放的弹幕" }
                toast?.showInfo("弹幕已加载", "${item.name} · ${comments.size} 条")
                onLoaded(LoadedDanmaku(item.name, comments, file = item.handle))
            }, onDismiss = { importing = false })
        return
    }
    fun back() { if (form) form = false else onClose() }
    TvDialog(true, ::back, if (form) "按名称搜索" else "弹幕匹配", icon = TvIcons.Danmaku,
        width = 540.dp, content = {
            if (form) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = TvSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    TvTextField(query.title, { query = query.copy(title = it) }, "动画名", maxLength = 180,
                        modifier = Modifier.focusRequester(first), placeholder = "中文、日文或英文名")
                    Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
                        TvTextField(query.season, { query = query.copy(season = it) }, "季数（可选）", maxLength = 2,
                            containerModifier = Modifier.weight(1f), keyboardType = KeyboardType.Number)
                        TvTextField(query.episode, { query = query.copy(episode = it) }, "集数（可选）", maxLength = 5,
                            containerModifier = Modifier.weight(1f))
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = TvSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    Text("弹弹play开放弹幕网络", style = TvType.caption, color = TvColors.TextSecondary)
                    if (track != null) Text("当前 · " + track.name + "（" + track.comments.size + " 条）", color = TvColors.TextPrimary, style = TvType.body)
                    if (notice.isNotBlank()) Text(notice, style = TvType.body, color = if (failed) TvColors.Error else TvColors.TextPrimary)
                    if (candidates.isNotEmpty()) LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        itemsIndexed(candidates) { index, episode ->
                            TvMenuItem(TvIcons.Film, episode.label, modifier = Modifier.fillMaxWidth(),
                                focusRequester = listFocus.takeIf { index == 0 }, labelOverflow = TextOverflow.Ellipsis,
                                onClick = { request = Request.Load(episode) })
                        }
                    }
                    if (track != null) TvMenuItem(TvIcons.X, "关闭本片弹幕", onClick = { onLoaded(null) })
                }
            }
            LaunchedEffect(form, candidates, importing) {
                if (form || candidates.isEmpty()) first.requestFocus() else listFocus.requestFocus()
            }
        }, actions = {
            if (form) {
                TvActionButton(null, "返回", { form = false }, labelMode = TvLabelMode.Always)
                TvActionButton(TvIcons.Search, "搜索", {
                    candidates = emptyList(); afterLogin = null; form = false; request = Request.Search(query)
                }, enabled = query.title.trim().length >= 2, labelMode = TvLabelMode.Always)
            } else {
                val primaryLabel = when (afterLogin) {
                    is Request.Search -> "登录并搜索"
                    is Request.Load -> "登录并加载"
                    Request.Match -> "登录并匹配"
                    null -> "智能匹配"
                }
                TvActionButton(null, primaryLabel, {
                    if (afterLogin != null) login = true else { candidates = emptyList(); request = Request.Match }
                },
                    modifier = Modifier.focusRequester(first), enabled = request == null, labelMode = TvLabelMode.Always)
                TvActionButton(null, "按名称搜索", { request = null; afterLogin = null; form = true }, labelMode = TvLabelMode.Always)
                TvActionButton(null, "从文件导入", { request = null; importing = true }, labelMode = TvLabelMode.Always)
                TvActionButton(null, "关闭", onClose, labelMode = TvLabelMode.Always)
            }
        })
}
