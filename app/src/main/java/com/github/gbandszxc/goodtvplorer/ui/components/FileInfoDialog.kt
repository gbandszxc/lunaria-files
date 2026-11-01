package com.github.gbandszxc.goodtvplorer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.gbandszxc.goodtvplorer.domain.FileInfoModel
import com.github.gbandszxc.goodtvplorer.domain.FileProperty
import com.github.gbandszxc.goodtvplorer.ui.theme.TvColors
import com.github.gbandszxc.goodtvplorer.ui.theme.TvIcons
import com.github.gbandszxc.goodtvplorer.ui.theme.TvRadius
import com.github.gbandszxc.goodtvplorer.ui.theme.TvSpacing
import com.github.gbandszxc.goodtvplorer.ui.theme.TvType

@Composable
fun FileInfoDialog(
    visible: Boolean,
    info: FileInfoModel?,
    onDismissRequest: () -> Unit,
    loading: Boolean = false,
) {
    if (!visible || info == null) return
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(visible) {
        closeFocus.requestFocus()
    }

    TvDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        title = "文件信息",
        icon = TvIcons.Info,
        width = 560.dp,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.md),
            ) {
                PropertyCard("基本信息", info.basicProperties)

                if (loading) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(TvRadius.md))
                            .background(TvColors.Surface)
                            .border(1.dp, TvColors.OutlineVariant, RoundedCornerShape(TvRadius.md))
                            .padding(TvSpacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvSpacing.md),
                    ) {
                        TvSpinner(size = 24.dp)
                        Text(
                            text = "正在读取媒体元信息…",
                            color = TvColors.TextSecondary,
                            style = TvType.body,
                        )
                    }
                } else if (info.mediaProperties.isNotEmpty()) {
                    PropertyCard("媒体元信息", info.mediaProperties)
                }
            }
        },
        actions = {
            TvActionButton(
                icon = null,
                label = "关闭",
                onClick = onDismissRequest,
                labelMode = TvLabelMode.Always,
                tone = TvActionTone.Primary,
                modifier = Modifier.focusRequester(closeFocus),
            )
        },
    )
}

@Composable
private fun PropertyCard(title: String, properties: List<FileProperty>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TvRadius.md))
            .background(TvColors.Surface)
            .border(1.dp, TvColors.OutlineVariant, RoundedCornerShape(TvRadius.md))
            .padding(TvSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(TvSpacing.sm),
    ) {
        Text(
            text = title,
            color = TvColors.Accent,
            style = TvType.label.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(TvSpacing.xs))
        properties.forEach { prop ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                // 单行值与标签垂直居中；多行值（长路径）时标签随内容整体居中，避免中英文字形行高差导致的基线错位。
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = prop.label,
                    color = TvColors.TextSecondary,
                    style = TvType.body,
                    maxLines = 1,
                    modifier = Modifier.width(112.dp),
                )
                Text(
                    text = prop.value,
                    color = TvColors.TextPrimary,
                    style = TvType.body,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
