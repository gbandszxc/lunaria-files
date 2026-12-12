package com.github.gbandszxc.lunariafiles.ui.preview

import android.graphics.Bitmap
import android.graphics.Color as BitmapColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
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
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import com.github.gbandszxc.lunariafiles.ui.components.TvProgressBar
import com.github.gbandszxc.lunariafiles.ui.components.tvClickable
import com.github.gbandszxc.lunariafiles.ui.theme.LocalTvMotionEnabled
import com.github.gbandszxc.lunariafiles.ui.theme.TvColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFileKindColors
import com.github.gbandszxc.lunariafiles.ui.theme.TvFocusStyle
import com.github.gbandszxc.lunariafiles.ui.theme.TvIcons
import com.github.gbandszxc.lunariafiles.ui.theme.TvMotion
import com.github.gbandszxc.lunariafiles.ui.theme.TvPanelShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvPillShape
import com.github.gbandszxc.lunariafiles.ui.theme.TvSpacing
import com.github.gbandszxc.lunariafiles.ui.theme.TvType
import com.github.gbandszxc.lunariafiles.ui.theme.tvLiquidGlass
import com.github.gbandszxc.lunariafiles.ui.theme.tvLuminousFocus
import java.io.File
import kotlinx.coroutines.delay

private const val AudioAmbientEdgePx = 160
private const val AudioAmbientRadiusPx = 12

/** 仅随封面文件切换，进入全屏不再解码或重建背景。 */
@Composable
internal fun rememberAudioCover(cover: File?): Painter? {
    if (cover == null) return null
    return key(cover) {
        val painter = rememberAsyncImagePainter(model = cover)
        val status by painter.state.collectAsState()
        if (status is AsyncImagePainter.State.Success) painter else null
    }
}

@Composable
internal fun BoxScope.AudioAmbient(cover: File?, playing: Boolean, deep: Boolean) {
    if (cover == null) return
    val context = LocalContext.current
    val request = remember(context, cover) {
        ImageRequest.Builder(context)
            .data(cover)
            .size(AudioAmbientEdgePx, AudioAmbientEdgePx)
            .maxBitmapSize(Size(AudioAmbientEdgePx, AudioAmbientEdgePx))
            .scale(Scale.FIT)
            .allowHardware(false)
            .transformations(AudioAmbientBlur)
            .build()
    }
    val painter = key(request) { rememberAsyncImagePainter(model = request) }
    val status by painter.state.collectAsState()
    val motion = LocalTvMotionEnabled.current
    val opacity by animateFloatAsState(
        targetValue = if (status is AsyncImagePainter.State.Success) 1f else 0f,
        animationSpec = TvMotion.colorSpec(motion, durationMs = 360),
        label = "audio-ambient-opacity",
    )
    val scale = if (playing && motion) {
        rememberInfiniteTransition(label = "audio-ambient").animateFloat(
            initialValue = 1f,
            targetValue = 1.035f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 9_000), RepeatMode.Reverse),
            label = "audio-breath",
        )
    } else null
    Image(
        painter = painter,
        contentDescription = null,
        modifier = Modifier.matchParentSize().graphicsLayer {
            alpha = opacity
            scaleX = scale?.value ?: 1f
            scaleY = scaleX
        },
        contentScale = ContentScale.Crop,
    )
    Box(Modifier.matchParentSize().drawWithCache {
        val span = maxOf(size.width, size.height).coerceAtLeast(1f)
        val scrim = Brush.radialGradient(
            colors = listOf(
                TvColors.Background.copy(alpha = if (deep) 0.67f else 0.56f),
                TvColors.Background.copy(alpha = 0.90f),
            ),
            radius = span * 0.65f,
        )
        val upper = Brush.radialGradient(
            colors = listOf(TvColors.BackdropLight, Color.Transparent),
            center = Offset(size.width, 0f), radius = span * 0.62f,
        )
        val lower = Brush.radialGradient(
            colors = listOf(TvColors.BackdropLightSecondary, Color.Transparent),
            center = Offset(0f, size.height), radius = span * 0.58f,
        )
        onDrawBehind {
            drawRect(scrim)
            drawRect(upper)
            drawRect(lower)
        }
    })
}

@Composable
internal fun AudioCoverButton(
    painter: Painter?,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    var keyPressed by remember { mutableStateOf(false) }
    val touchPressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .aspectRatio(1f)
            .tvLuminousFocus(
                shape = TvPanelShape,
                focused = focused,
                pressed = touchPressed || keyPressed,
                style = TvFocusStyle.OpticalFrame,
                idleTint = TvColors.Surface,
                idleRimColor = TvColors.OutlineVariant,
                idleRimWidth = 0.75.dp,
                scaleOnFocus = 1.04f,
                elevationShadow = true,
            )
            .clip(TvPanelShape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .tvClickable(
                onClick = onOpen,
                interactionSource = interaction,
                onKeyPressChange = { keyPressed = it },
            )
            .semantics { contentDescription = "音频封面，按确认键查看全屏封面" },
    ) {
        AudioCoverImage(painter, ContentScale.Crop)
        if (focused) {
            Text(
                text = "全屏封面",
                style = TvType.caption,
                color = TvColors.TextPrimary,
                maxLines = 1,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(TvSpacing.md)
                    .tvLiquidGlass(TvPillShape, TvColors.GlassOverlay)
                    .padding(horizontal = TvSpacing.md, vertical = TvSpacing.xs),
            )
        }
    }
}

@Composable
private fun AudioCoverImage(painter: Painter?, scale: ContentScale) {
    if (painter != null) {
        Image(painter, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = scale)
    } else {
        val gradient = TvFileKindColors.AudioGradient
        Box(
            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(gradient.first, gradient.second))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = TvIcons.Disc,
                contentDescription = "暂无音频封面",
                tint = TvFileKindColors.AudioIcon,
                modifier = Modifier.size(80.dp),
            )
        }
    }
}

@Composable
internal fun AudioArtFrame(painter: Painter?, track: String, square: Boolean = false) {
    val ratio = if (square || painter == null) 1f else {
        val size = painter.intrinsicSize
        if (size.isSpecified && size.width > 0f && size.height > 0f) size.width / size.height else 1f
    }
    val motion = LocalTvMotionEnabled.current
    val entrance = remember(track, painter, motion) { Animatable(if (motion && painter != null) 0f else 1f) }
    LaunchedEffect(entrance) {
        if (entrance.value < 1f) entrance.animateTo(1f, TvMotion.color(580))
    }
    Box(
        Modifier.aspectRatio(ratio)
            .graphicsLayer {
                alpha = (entrance.value * 1.5f).coerceAtMost(1f)
                scaleX = 0.95f + 0.05f * alpha
                scaleY = scaleX
            }
            .tvLiquidGlass(TvPanelShape, Color.Transparent, rimWidth = 1.dp, elevationShadow = true)
            .clip(TvPanelShape)
            .drawWithCache {
                val span = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.42f
                val highlight = Brush.linearGradient(
                    colors = listOf(Color.Transparent, TvColors.FocusRing.copy(alpha = 0.13f), Color.Transparent),
                    start = Offset.Zero,
                    end = Offset(span, span * 0.28f),
                )
                onDrawWithContent {
                    drawContent()
                    val phase = entrance.value
                    if (phase > 0f && phase < 1f) {
                        val left = phase * (size.width + span * 2f) - span * 1.25f
                        translate(left = left) {
                            drawRect(brush = highlight, topLeft = Offset(-left, 0f), size = size)
                        }
                    }
                }
            },
    ) {
        AudioCoverImage(painter, if (square) ContentScale.Crop else ContentScale.Fit)
    }
}

@Composable
internal fun AudioCoverFullscreen(
    painter: Painter?,
    track: String,
    audio: AudioPlaybackState,
    actions: AudioPlayerActions,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var interaction by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(track, interaction) {
        visible = true
        delay(3_500)
        visible = false
    }
    val progressAlpha by animateFloatAsState(
        if (visible) 1f else 0f,
        animationSpec = TvMotion.colorSpec(LocalTvMotionEnabled.current, durationMs = 260),
        label = "audio-cover-progress",
    )
    Box(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                val ok = event.isAudioConfirm
                if (!ok && event.key != Key.DirectionLeft && event.key != Key.DirectionRight &&
                    event.key != Key.DirectionUp && event.key != Key.DirectionDown
                ) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    interaction++
                    if (event.nativeKeyEvent.repeatCount == 0) {
                        when {
                            event.key == Key.DirectionLeft -> actions.onPrevious()
                            event.key == Key.DirectionRight -> actions.onNext()
                        }
                    }
                } else if (ok && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                    actions.onTogglePlayPause()
                }
                true
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .semantics {
                contentDescription = "全屏封面，确认播放或暂停，左右切歌"
                onClick("退出全屏") {
                    onClose()
                    true
                }
            },
    ) {
        Box(
            Modifier.fillMaxSize().padding(start = TvSpacing.xl, end = TvSpacing.xl, top = TvSpacing.lg, bottom = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            AudioArtFrame(painter, track)
        }
        AudioFineProgress(
            audio = audio,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(start = TvSpacing.xl, end = TvSpacing.xl, bottom = TvSpacing.md)
                .graphicsLayer { alpha = progressAlpha },
        )
    }
}

@Composable
internal fun AudioFineProgress(audio: AudioPlaybackState, modifier: Modifier = Modifier) {
    val fill = remember { Brush.linearGradient(listOf(TvColors.Accent, TvColors.FocusBottom, TvColors.FocusRing)) }
    TvProgressBar(
        progress = if (audio.durationMs > 0L) audio.positionMs.toFloat() / audio.durationMs else 0f,
        modifier = modifier.height(3.dp).background(TvColors.Outline, TvPillShape),
        fill = fill,
    )
}

private object AudioAmbientBlur : Transformation() {
    override val cacheKey = "AudioAmbientBlur:2:$AudioAmbientRadiusPx"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        val scratch = IntArray(pixels.size)
        input.getPixels(pixels, 0, width, 0, 0, width, height)
        repeat(3) {
            blurAxis(pixels, scratch, lineLength = width, lineCount = height, stride = 1, lineStep = width)
            blurAxis(scratch, pixels, lineLength = height, lineCount = width, stride = width, lineStep = 1)
        }
        // 小图上压制过亮的专辑图，保留暗色封面的色相层次。只在 Coil 解码时计算一次。
        val peak = pixels.maxOf { pixel ->
            (54 * BitmapColor.red(pixel) + 183 * BitmapColor.green(pixel) + 19 * BitmapColor.blue(pixel)) / 256
        }
        if (peak > 138) {
            for (i in pixels.indices) {
                val color = pixels[i]
                pixels[i] = BitmapColor.argb(
                    BitmapColor.alpha(color),
                    BitmapColor.red(color) * 138 / peak,
                    BitmapColor.green(color) * 138 / peak,
                    BitmapColor.blue(color) * 138 / peak,
                )
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun blurAxis(
        source: IntArray,
        output: IntArray,
        lineLength: Int,
        lineCount: Int,
        stride: Int,
        lineStep: Int,
    ) {
        val radius = AudioAmbientRadiusPx
        val windowSize = radius * 2 + 1
        val last = lineLength - 1
        for (line in 0 until lineCount) {
            val start = line * lineStep
            var alpha = 0
            var red = 0
            var green = 0
            var blue = 0
            for (offset in -radius..radius) {
                val sample = source[start + offset.coerceIn(0, last) * stride]
                alpha += BitmapColor.alpha(sample)
                red += BitmapColor.red(sample)
                green += BitmapColor.green(sample)
                blue += BitmapColor.blue(sample)
            }
            for (position in 0 until lineLength) {
                output[start + position * stride] = BitmapColor.argb(
                    alpha / windowSize, red / windowSize, green / windowSize, blue / windowSize,
                )
                val entering = source[start + (position + radius + 1).coerceAtMost(last) * stride]
                val leaving = source[start + (position - radius).coerceAtLeast(0) * stride]
                alpha += BitmapColor.alpha(entering) - BitmapColor.alpha(leaving)
                red += BitmapColor.red(entering) - BitmapColor.red(leaving)
                green += BitmapColor.green(entering) - BitmapColor.green(leaving)
                blue += BitmapColor.blue(entering) - BitmapColor.blue(leaving)
            }
        }
    }
}
