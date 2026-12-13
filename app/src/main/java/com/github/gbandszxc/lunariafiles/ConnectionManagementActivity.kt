package com.github.gbandszxc.lunariafiles

import com.github.gbandszxc.lunariafiles.plugins.PluginActions
import com.github.gbandszxc.lunariafiles.plugins.PluginSurface
import com.github.gbandszxc.lunariafiles.plugins.externalEnabledPlugins

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.github.gbandszxc.lunariafiles.data.SmbConnectionInfo
import com.github.gbandszxc.lunariafiles.data.displayTarget
import com.github.gbandszxc.lunariafiles.data.isAnonymousCredentials
import com.github.gbandszxc.lunariafiles.data.persistence.DisplaySettingsRepository
import com.github.gbandszxc.lunariafiles.data.persistence.SmbConnectionRepository
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.onTvMenuKey
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvTextField
import com.github.gbandszxc.lunariafiles.ui.components.TvToggle
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvBackdrop
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import java.util.UUID
import kotlinx.coroutines.launch

private val ConnectionRowMinHeight = 62.dp
private val ConnectionIconSize = 20.dp
private val ConnectionTargetStyle = TvType.meta

@Stable
private class SmbFormState(existing: SmbConnectionInfo?) {
    var name by mutableStateOf(existing?.name.orEmpty())
    var host by mutableStateOf(existing?.host.orEmpty())
    var port by mutableStateOf(existing?.port?.toString() ?: "445")
    var share by mutableStateOf(existing?.share.orEmpty())
    var user by mutableStateOf(existing?.username.orEmpty())
    var password by mutableStateOf(existing?.password.orEmpty())
    var domain by mutableStateOf(existing?.domain.orEmpty())
    var anonymous by mutableStateOf(existing?.isAnonymousCredentials ?: false)

    val isNew: Boolean = existing == null
    val canSave: Boolean get() = host.isNotBlank()

    fun toConnection(existing: SmbConnectionInfo?): SmbConnectionInfo =
        SmbConnectionInfo(
            existing?.id ?: UUID.randomUUID().toString(),
            name.ifBlank { host },
            host,
            port.toIntOrNull() ?: 445,
            share,
            if (anonymous) "" else user,
            if (anonymous) "" else password,
            domain.ifBlank { null },
        )
}

class ConnectionManagementActivity : ComponentActivity() {
    private val connectionsStore by lazy { SmbConnectionRepository(applicationContext) }
    private val displaySettings by lazy { DisplaySettingsRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvTheme {
                val connections by connectionsStore.all.collectAsState(initial = emptyList())
                val fontScale: Float? by displaySettings.fontScale.collectAsState(initial = null)
                TvDisplayScale(fontScale = fontScale) {
                    BackHandler { finish() }
                    ConnectionManagementScreen(
                        connections = connections,
                        onBack = ::finish,
                        onSave = { info -> lifecycleScope.launch { connectionsStore.save(info) } },
                        onDelete = { id -> lifecycleScope.launch { connectionsStore.delete(id) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionManagementScreen(
    connections: List<SmbConnectionInfo>,
    onBack: () -> Unit,
    onSave: (SmbConnectionInfo) -> Unit,
    onDelete: (String) -> Unit,
) {
    var editing by remember { mutableStateOf<SmbConnectionInfo?>(null) }
    var adding by remember { mutableStateOf(false) }
    var choosingProtocol by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SmbConnectionInfo?>(null) }
    val protocolSmbFocus = remember { FocusRequester() }
    val protocolCancelFocus = remember { FocusRequester() }
    val cancelActionFocus = remember { FocusRequester() }
    val saveActionFocus = remember { FocusRequester() }
    val lastFieldFocus = remember { FocusRequester() }
    val formState = remember(editing, adding) {
        if (adding || editing != null) SmbFormState(editing) else null
    }
    val showingForm = adding || editing != null

    Column(
        Modifier
            .fillMaxSize()
            .onTvMenuKey { if (!showingForm) choosingProtocol = true }
            .tvBackdrop()
            .padding(TvSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 顶栏彻底去除外层玻璃大框，消除与两侧圆形/胶囊按钮的圆角冲突
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
        ) {
            TvActionButton(
                icon = TvIcons.ArrowLeft,
                label = "返回",
                onClick = onBack,
            )
            Text(
                text = "连接管理",
                color = TvColors.TextPrimary,
                style = TvType.pageTitle,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            TvActionButton(
                icon = TvIcons.Plus,
                label = "添加网络地址",
                onClick = { choosingProtocol = true },
                tone = TvActionTone.Primary,
                labelMode = TvLabelMode.Always,
            )
            PluginActions(externalEnabledPlugins(PluginSurface.Network), PluginSurface.Network)
        }
        if (connections.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "当前暂无网络连接",
                    modifier = Modifier
                        .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel, elevationShadow = true)
                        .padding(horizontal = TvSpacing.xxl, vertical = TvSpacing.lg),
                    color = TvColors.TextSecondary,
                    style = TvType.sectionTitle,
                )
            }
        } else {
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                connections.forEach { connection ->
                    ConnectionRow(
                        connection = connection,
                        onEdit = { editing = connection },
                        onDelete = { deleting = connection },
                    )
                }
            }
        }
    }
    if (choosingProtocol || showingForm) {
        TvDialog(
            visible = true,
            onDismissRequest = {
                choosingProtocol = false
                adding = false
                editing = null
            },
            title = when {
                choosingProtocol -> "添加网络地址"
                editing == null -> "新增 SMB"
                else -> "编辑 SMB"
            },
            icon = if (choosingProtocol) TvIcons.Link else TvIcons.Server,
            width = if (choosingProtocol) 460.dp else 500.dp,
            modifier = if (choosingProtocol) Modifier else Modifier.testTag("connection-dialog"),
            content = {
                if (choosingProtocol) {
                    LaunchedEffect(Unit) {
                        withFrameNanos { }
                        runCatching { protocolSmbFocus.requestFocus() }
                    }
                    Text(
                        text = "选择网络协议。当前仅支持 SMB。",
                        color = TvColors.TextSecondary,
                        style = TvType.body,
                    )
                    Spacer(Modifier.height(TvSpacing.md))
                    TvActionButton(
                        icon = TvIcons.Server,
                        label = "SMB",
                        onClick = {
                            choosingProtocol = false
                            adding = true
                        },
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(protocolSmbFocus)
                            .focusProperties {
                                down = FocusRequester.Cancel
                                right = protocolCancelFocus
                            },
                    )
                } else {
                    formState?.let { state ->
                        SmbConnectionForm(
                            state = state,
                            cancelActionFocus = cancelActionFocus,
                            lastFieldFocus = lastFieldFocus,
                        )
                    }
                }
            },
            actions = {
                if (choosingProtocol) {
                    TvActionButton(
                        icon = TvIcons.X,
                        label = "取消",
                        onClick = { choosingProtocol = false },
                        labelMode = TvLabelMode.Always,
                        modifier = Modifier
                            .focusRequester(protocolCancelFocus)
                            .focusProperties {
                                up = protocolSmbFocus
                                left = protocolSmbFocus
                            },
                    )
                } else {
                    formState?.let { state ->
                        TvActionButton(
                            icon = TvIcons.X,
                            label = "取消",
                            onClick = {
                                adding = false
                                editing = null
                            },
                            labelMode = TvLabelMode.Always,
                            modifier = Modifier
                                .focusRequester(cancelActionFocus)
                                .focusProperties {
                                    up = lastFieldFocus
                                    left = FocusRequester.Cancel
                                    right = saveActionFocus
                                },
                        )
                        TvActionButton(
                            icon = TvIcons.Save,
                            label = "保存",
                            onClick = {
                                onSave(state.toConnection(editing))
                                adding = false
                                editing = null
                            },
                            labelMode = TvLabelMode.Always,
                            modifier = Modifier
                                .focusRequester(saveActionFocus)
                                .focusProperties {
                                    up = lastFieldFocus
                                    left = cancelActionFocus
                                    right = FocusRequester.Cancel
                                },
                            enabled = state.canSave,
                            tone = TvActionTone.Primary,
                        )
                    }
                }
            },
        )
    }
    deleting?.let { connection ->
        TvDialog(
            visible = true,
            onDismissRequest = { deleting = null },
            title = "删除连接",
            icon = TvIcons.Trash2,
            width = 460.dp,
            content = {
                Text(
                    text = "将删除“${connection.name}”，此操作无法撤销。",
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                )
            },
            actions = {
                TvActionButton(
                    icon = TvIcons.X,
                    label = "取消",
                    onClick = { deleting = null },
                    labelMode = TvLabelMode.Always,
                )
                TvActionButton(
                    icon = TvIcons.Trash2,
                    label = "删除",
                    onClick = {
                        onDelete(connection.id)
                        deleting = null
                    },
                    tone = TvActionTone.Destructive,
                    labelMode = TvLabelMode.Always,
                )
            },
        )
    }
}

@Composable
private fun ConnectionRow(
    connection: SmbConnectionInfo,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = ConnectionRowMinHeight)
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassPanel, elevationShadow = true)
            .clip(TvPanelShape)
            .padding(horizontal = TvSpacing.lg, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
    ) {
        Icon(
            imageVector = TvIcons.Server,
            contentDescription = null,
            tint = TvColors.Accent,
            modifier = Modifier.size(ConnectionIconSize),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = connection.name,
                color = TvColors.TextPrimary,
                style = TvType.rowTitle,
                maxLines = 1,
            )
            Text(
                text = connection.displayTarget(includePort = true),
                color = TvColors.TextSecondary,
                style = ConnectionTargetStyle,
                maxLines = 1,
            )
        }
        TvActionButton(
            icon = TvIcons.Pencil,
            label = "编辑",
            onClick = onEdit,
        )
        TvActionButton(
            icon = TvIcons.Trash2,
            label = "删除",
            onClick = onDelete,
            tone = TvActionTone.Destructive,
        )
    }
}

@Composable
private fun SmbConnectionForm(
    state: SmbFormState,
    cancelActionFocus: FocusRequester,
    lastFieldFocus: FocusRequester,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val fieldRequesters = remember { List(8) { BringIntoViewRequester() } }
    val focusRequesters = remember { List(8) { FocusRequester() } }
    val visibleNodes = buildList {
        addAll(0..4)
        if (!state.anonymous) addAll(5..6)
        add(7)
    }
    fun requesterFor(node: Int): FocusRequester =
        if (node == 7) lastFieldFocus else focusRequesters[node]
    val view = LocalView.current
    var initialFocusSettled by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val action = object : Runnable {
            private var attempts = 0
            override fun run() {
                if (initialFocusSettled) return
                if (runCatching { focusRequesters[0].requestFocus() }.getOrDefault(false)) {
                    initialFocusSettled = true
                    return
                }
                if (++attempts < 20) view.postDelayed(this, 32)
            }
        }
        view.post(action)
        onDispose { view.removeCallbacks(action) }
    }
    fun Modifier.formFocus(node: Int, downOverride: FocusRequester? = null): Modifier {
        val position = visibleNodes.indexOf(node)
        return focusRequester(requesterFor(node))
            .focusProperties {
                // 左右键保留给光标，到行首或行尾时也不跳到相邻字段。
                if (node != 4) {
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                if (position > 0) up = requesterFor(visibleNodes[position - 1])
                when {
                    downOverride != null -> down = downOverride
                    position < visibleNodes.lastIndex -> down = requesterFor(visibleNodes[position + 1])
                }
            }
            .bringIntoViewRequester(fieldRequesters[node])
            .onFocusChanged {
                if (it.isFocused) scope.launch { fieldRequesters[node].bringIntoView() }
            }
    }

    fun Modifier.formKeys(): Modifier = onPreviewKeyEvent { event ->
        when (event.key) {
            Key.DirectionUp, Key.DirectionDown -> {
                if (event.type == KeyEventType.KeyUp) {
                    focusManager.moveFocus(
                        if (event.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down,
                    )
                }
                true
            }
            else -> false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (state.isNew) {
                "主机必填；共享目录留空时展示服务器全部共享；用户名和密码均留空时匿名连接。"
            } else {
                "修改连接信息；共享目录留空时展示服务器全部共享；用户名和密码均留空时匿名连接。"
            },
            color = TvColors.TextSecondary,
            style = TvType.caption,
        )
        TvTextField(
            value = state.name,
            onValueChange = { state.name = it },
            label = "名称",
            containerModifier = Modifier.fillMaxWidth().formKeys(),
            modifier = Modifier.formFocus(0),
            inlineLabel = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
            TvTextField(
                value = state.host,
                onValueChange = { state.host = it },
                label = "主机",
                containerModifier = Modifier.weight(1f).formKeys(),
                modifier = Modifier.formFocus(1),
                inlineLabel = true,
            )
            TvTextField(
                value = state.port,
                onValueChange = { state.port = it },
                label = "端口",
                containerModifier = Modifier.width(112.dp).formKeys(),
                modifier = Modifier.formFocus(2),
                keyboardType = KeyboardType.Number,
                inlineLabel = true,
            )
        }
        TvTextField(
            value = state.share,
            onValueChange = { state.share = it },
            label = "共享目录（可选）",
            containerModifier = Modifier.fillMaxWidth().formKeys(),
            modifier = Modifier.formFocus(3),
            inlineLabel = true,
        )
        TvToggle(
            checked = state.anonymous,
            onCheckedChange = { state.anonymous = it },
            label = "匿名访问",
            modifier = Modifier
                .fillMaxWidth()
                .formFocus(4)
                .formKeys()
                .testTag("smb-anonymous-toggle"),
        )
        if (!state.anonymous) {
            Row(horizontalArrangement = Arrangement.spacedBy(TvSpacing.md)) {
                TvTextField(
                    value = state.user,
                    onValueChange = { state.user = it },
                    label = "用户名",
                    containerModifier = Modifier.weight(1f).formKeys(),
                    modifier = Modifier.formFocus(5),
                    inlineLabel = true,
                )
                TvTextField(
                    value = state.password,
                    onValueChange = { state.password = it },
                    label = "密码",
                    containerModifier = Modifier.weight(1f).formKeys(),
                    modifier = Modifier.formFocus(6),
                    keyboardType = KeyboardType.Password,
                    inlineLabel = true,
                )
            }
        }
        TvTextField(
            value = state.domain,
            onValueChange = { state.domain = it },
            label = "域（可选）",
            containerModifier = Modifier.fillMaxWidth().formKeys(),
            modifier = Modifier.formFocus(7, downOverride = cancelActionFocus),
            imeAction = ImeAction.Done,
            inlineLabel = true,
        )
    }
}
