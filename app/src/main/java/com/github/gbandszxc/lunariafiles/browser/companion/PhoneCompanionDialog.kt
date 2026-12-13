package com.github.gbandszxc.lunariafiles.browser.companion

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.gbandszxc.lunariafiles.ui.components.TvActionButton
import com.github.gbandszxc.lunariafiles.ui.components.TvActionTone
import com.github.gbandszxc.lunariafiles.ui.components.TvDialog
import com.github.gbandszxc.lunariafiles.ui.components.TvLabelMode
import com.github.gbandszxc.lunariafiles.ui.components.TvProgressBar
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedOption
import com.github.gbandszxc.lunariafiles.ui.components.TvSegmentedPill
import com.github.gbandszxc.lunariafiles.ui.components.TvSpinner
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvInputShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvRadius
import com.github.gbandszxc.lunariafiles.ui.theme.TvSizes
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass

private val QrImageSize = 210.dp
private val QrQuietZoneSize = 242.dp
private val CompanionDialogWidth = 680.dp

/**
 * TV 端手机扫码协同弹窗：
 * 展示高对比白底二维码、手动访问地址与 6 位配对码、多网卡切换、传包进度，并支持断开或后台保持连接。
 */
@Composable
internal fun PhoneCompanionDialog(
    visible: Boolean,
    snapshot: CompanionServerSnapshot,
    mode: CompanionMode,
    selectedIp: String?,
    onSelectIp: (String) -> Unit,
    onDisconnect: () -> Unit,
    onHideAndKeepAlive: () -> Unit,
) {
    if (!visible) return

    val activeIp = selectedIp
        ?.takeIf { ip -> snapshot.addresses.any { it.ip == ip } }
        ?: snapshot.addresses.firstOrNull()?.ip.orEmpty()
    val pairUrl = if (activeIp.isNotBlank()) snapshot.pairUrlFor(activeIp) else ""
    val manualBaseUrl = if (activeIp.isNotBlank()) snapshot.baseUrlFor(activeIp) else ""
    val qrBitmap = remember(pairUrl) {
        if (pairUrl.isNotBlank()) generateQrCodeBitmap(pairUrl, 340) else null
    }

    val title = when (mode) {
        CompanionMode.Full -> "手机扫码协同（零外网 · 零 App）"
        CompanionMode.WebViewUploadOnly -> "手机扫码上传 WebView 安装包"
    }
    val subtitle = when (mode) {
        CompanionMode.Full -> "用手机浏览器或微信扫码后可发送网址、直输文本、触控板遥控与传包升级"
        CompanionMode.WebViewUploadOnly -> "扫码在手机端选择 .apk / .apks / .apkm / .xapk 上传至电视校验安装"
    }

    val connected = snapshot.connectedClients > 0
    val hasMultipleNics = snapshot.addresses.size > 1
    val showKeepAliveLabel = connected && mode == CompanionMode.Full

    val disconnectFocus = remember { FocusRequester() }
    val primaryCloseFocus = remember { FocusRequester() }
    val nicFocus = remember { FocusRequester() }

    TvDialog(
        visible = true,
        onDismissRequest = onHideAndKeepAlive,
        title = title,
        icon = TvIcons.QrCode,
        width = CompanionDialogWidth,
        content = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.xl),
                verticalAlignment = Alignment.Top,
            ) {
                QrCodePanel(
                    hasNetwork = snapshot.addresses.isNotEmpty(),
                    qrBitmap = qrBitmap,
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
                ) {
                    Text(
                        text = subtitle,
                        color = TvColors.TextSecondary,
                        style = TvType.meta,
                    )

                    ConnectionStatusPill(connectedCount = snapshot.connectedClients)

                    ManualFallbackCard(
                        manualBaseUrl = manualBaseUrl,
                        pinCode = snapshot.pinCode,
                    )

                    if (hasMultipleNics) {
                        val activeNicIndex = snapshot.addresses
                            .indexOfFirst { it.ip == activeIp }
                            .coerceAtLeast(0)
                        Column(verticalArrangement = Arrangement.spacedBy(TvSpacing.xs)) {
                            Text(
                                text = "切换网卡地址",
                                color = TvColors.TextSecondary,
                                style = TvType.caption,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                            ) {
                                TvSegmentedPill(
                                    options = snapshot.addresses.mapIndexed { index, addr ->
                                        val nicLabel = when {
                                            addr.displayName.isBlank() -> addr.ip
                                            addr.displayName.contains(addr.ip) -> addr.displayName
                                            else -> "${addr.displayName} · ${addr.ip}"
                                        }
                                        TvSegmentedOption(
                                            label = nicLabel,
                                            selected = addr.ip == activeIp,
                                            onClick = { onSelectIp(addr.ip) },
                                            modifier = Modifier
                                                .then(if (index == activeNicIndex) Modifier.focusRequester(nicFocus) else Modifier)
                                                .focusProperties {
                                                    up = FocusRequester.Cancel
                                                    down = primaryCloseFocus
                                                    if (index == 0) left = FocusRequester.Cancel
                                                    if (index == snapshot.addresses.lastIndex) right = FocusRequester.Cancel
                                                },
                                        )
                                    },
                                )
                            }
                        }
                    }

                    snapshot.uploadProgressPercent?.let { percent ->
                        UploadProgressCard(
                            fileName = snapshot.uploadFileName,
                            percent = percent,
                        )
                    }

                    snapshot.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                        CompanionErrorBanner(message = message)
                    }
                }
            }
        },
        actions = {
            LaunchedEffect(Unit) {
                runCatching { primaryCloseFocus.requestFocus() }
            }
            TvActionButton(
                icon = TvIcons.X,
                label = "断开连接",
                onClick = onDisconnect,
                tone = if (connected) TvActionTone.Destructive else TvActionTone.Neutral,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(disconnectFocus)
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = primaryCloseFocus
                        up = if (hasMultipleNics) nicFocus else FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
            TvActionButton(
                icon = null,
                label = if (showKeepAliveLabel) "后台保持连接并关闭" else "关闭",
                onClick = onHideAndKeepAlive,
                tone = TvActionTone.Primary,
                labelMode = TvLabelMode.Always,
                modifier = Modifier
                    .focusRequester(primaryCloseFocus)
                    .focusProperties {
                        left = disconnectFocus
                        right = FocusRequester.Cancel
                        up = if (hasMultipleNics) nicFocus else FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        },
    )
}

@Composable
private fun QrCodePanel(
    hasNetwork: Boolean,
    qrBitmap: ImageBitmap?,
) {
    if (hasNetwork && qrBitmap != null) {
        Box(
            modifier = Modifier
                .size(QrQuietZoneSize)
                .background(Color.White, RoundedCornerShape(TvRadius.md))
                .padding(TvSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = qrBitmap,
                contentDescription = "手机扫码连接二维码",
                modifier = Modifier.size(QrImageSize),
                filterQuality = FilterQuality.None,
            )
        }
    } else {
        Column(
            modifier = Modifier
                .size(QrQuietZoneSize)
                .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassSunken, rimColor = TvColors.OutlineVariant)
                .padding(TvSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!hasNetwork) {
                Icon(
                    imageVector = TvIcons.AlertTriangle,
                    contentDescription = null,
                    tint = TvColors.Error,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.height(TvSpacing.md))
                Text(
                    text = "未检测到可用局域网 IP，请先连接 Wi-Fi 或有线网络",
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    textAlign = TextAlign.Center,
                )
            } else {
                TvSpinner(size = 28.dp)
                Spacer(Modifier.height(TvSpacing.md))
                Text(
                    text = "正在准备局域网配对服务…",
                    color = TvColors.TextSecondary,
                    style = TvType.meta,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ConnectionStatusPill(connectedCount: Int) {
    val connected = connectedCount > 0
    val statusText = if (connected) "手机已连接 ($connectedCount)" else "等待手机扫码连接"
    val contentColor = if (connected) TvColors.Accent else TvColors.TextSecondary

    Row(
        modifier = Modifier
            .tvLiquidGlass(
                shape = TvPillShape,
                tint = if (connected) TvColors.AccentSoft else TvColors.GlassItem,
                drawRim = true,
                rimWidth = 0.75.dp,
                rimColor = if (connected) TvColors.Accent.copy(alpha = 0.35f) else TvColors.OutlineVariant,
            )
            .padding(horizontal = TvSpacing.md, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (connected) TvColors.Accent else TvColors.TextMuted),
        )
        Icon(
            imageVector = TvIcons.Smartphone,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = statusText,
            color = contentColor,
            style = TvType.caption,
            maxLines = 1,
        )
    }
}

@Composable
private fun ManualFallbackCard(
    manualBaseUrl: String,
    pinCode: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvLiquidGlass(TvPanelShape, tint = TvColors.GlassSunken, rimColor = TvColors.OutlineVariant)
            .padding(TvSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "手动访问地址",
                color = TvColors.TextSecondary,
                style = TvType.caption,
            )
            Text(
                text = manualBaseUrl.ifBlank { "暂不可用" },
                color = TvColors.TextPrimary,
                style = TvType.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "6 位配对码",
                color = TvColors.TextSecondary,
                style = TvType.caption,
            )
            Box(
                modifier = Modifier
                    .background(TvColors.Surface, TvInputShape)
                    .padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
            ) {
                Text(
                    text = formatSpacedPin(pinCode),
                    color = TvColors.Focus,
                    style = TvType.sectionTitle.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun UploadProgressCard(
    fileName: String?,
    percent: Int,
) {
    val clampedPercent = percent.coerceIn(0, 100)
    val fraction = clampedPercent / 100f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvLiquidGlass(TvInputShape, tint = TvColors.GlassItem, rimColor = TvColors.OutlineVariant)
            .padding(TvSpacing.md),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Text(
            text = "正在接收：${fileName ?: "安装包"} ($clampedPercent%)",
            color = TvColors.TextPrimary,
            style = TvType.meta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TvProgressBar(
            progress = fraction,
            modifier = Modifier.progressSemantics(fraction),
        )
    }
}

@Composable
private fun CompanionErrorBanner(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvLiquidGlass(TvInputShape, tint = TvColors.GlassRed, rimColor = TvColors.GlassRedRim)
            .padding(horizontal = TvSpacing.md, vertical = TvSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Icon(
            imageVector = TvIcons.AlertTriangle,
            contentDescription = null,
            tint = TvColors.Error,
            modifier = Modifier.size(TvSizes.icon),
        )
        Text(
            text = message,
            color = TvColors.Error,
            style = TvType.meta,
        )
    }
}

private fun formatSpacedPin(pin: String): String {
    val digits = pin.trim()
    if (digits.isEmpty()) return "- - - - - -"
    return digits.toCharArray().joinToString(" ")
}
