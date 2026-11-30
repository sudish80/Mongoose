package dev.ollamobile.app.ui.components

import android.os.Build
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.Black
import dev.ollamobile.app.ui.theme.Blue
import dev.ollamobile.app.ui.theme.BlueLight
import dev.ollamobile.app.ui.theme.Border
import dev.ollamobile.app.ui.theme.Muted
import dev.ollamobile.app.ui.theme.Surface
import dev.ollamobile.app.ui.theme.White

/**
 * Blurred radial-gradient orbs behind content (UI spec §3).
 * One Canvas; movement via graphicsLayer lambda (no per-frame recomposition).
 * When [animate] is false the orbs are static.
 */
@Composable
fun OrbBackground(
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "orb")

    val o1x by transition.animateFloat(0f, 1f, tween(9000), RepeatMode.Reverse, label = "o1x")
    val o1y by transition.animateFloat(0f, 1f, tween(9000), RepeatMode.Reverse, label = "o1y")
    val o1s by transition.animateFloat(1f, 1.25f, tween(9000), RepeatMode.Reverse, label = "o1s")

    val o2x by transition.animateFloat(0f, 1f, tween(12000), RepeatMode.Reverse, label = "o2x")
    val o2y by transition.animateFloat(0f, 1f, tween(12000), RepeatMode.Reverse, label = "o2y")
    val o2s by transition.animateFloat(1f, 1.2f, tween(12000), RepeatMode.Reverse, label = "o2s")

    val o3x by transition.animateFloat(0f, 1f, tween(10000), RepeatMode.Reverse, label = "o3x")
    val o3y by transition.animateFloat(0f, 1f, tween(10000), RepeatMode.Reverse, label = "o3y")
    val o3s by transition.animateFloat(1f, 1.3f, tween(10000), RepeatMode.Reverse, label = "o3s")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Black),
    ) {
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize()) {
                val sx = if (animate) 1f else 1f
                val cx = { f: Float, o: Float, span: Float -> f + if (animate) o * span else 0f }

                val d1 = 230.dp.toPx()
                val d2 = 190.dp.toPx()
                val d3 = 150.dp.toPx()

                val c1 = Offset(cx((-70).dp.toPx(), o1x, 60.dp.toPx()), cx(70.dp.toPx(), o1y, 120.dp.toPx()))
                val c2 = Offset(cx(size.width + 60.dp.toPx(), -o2x, 70.dp.toPx()), cx(400.dp.toPx(), -o2y, 110.dp.toPx()))
                val c3 = Offset(cx(90.dp.toPx(), o3x, 90.dp.toPx()), cx(size.height - 60.dp.toPx(), -o3y, 60.dp.toPx()))

                val r1 = d1 / 2f * (if (animate) o1s else 1f) * sx
                val r2 = d2 / 2f * (if (animate) o2s else 1f) * sx
                val r3 = d3 / 2f * (if (animate) o3s else 1f) * sx

                drawCircle(
                    brush = ShaderBrush(RadialGradientShader(Offset.Zero, r1, listOf(Blue.copy(alpha = 0.50f), Color.Transparent))),
                    center = c1, radius = r1,
                )
                drawCircle(
                    brush = ShaderBrush(RadialGradientShader(Offset.Zero, r2, listOf(BlueLight.copy(alpha = 0.40f), Color.Transparent))),
                    center = c2, radius = r2,
                )
                drawCircle(
                    brush = ShaderBrush(RadialGradientShader(Offset.Zero, r3, listOf(Blue.copy(alpha = 0.45f), Color.Transparent))),
                    center = c3, radius = r3,
                )
            }.let { canvas ->
                if (Build.VERSION.SDK_INT >= 31) canvas.blur(38.dp) else canvas
            }
        }
        content()
    }
}

/**
 * AI orb: radial highlight (white → BlueLight → Blue → black) at 35%/30%,
 * breathing scale while active, expanding fading ring. Glow via blurred
 * backdrop circle.
 */
@Composable
fun AiOrb(
    size: Dp = 56.dp,
    active: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "ai-orb")
    val breathe by transition.animateFloat(1f, 1.1f, tween(3000), RepeatMode.Reverse, label = "breathe")
    val ringScale by transition.animateFloat(1f, 1.9f, tween(2400), RepeatMode.Restart, label = "ring")
    val ringAlpha by transition.animateFloat(0.9f, 0f, tween(2400), RepeatMode.Restart, label = "ringa")

    val glowRadius = if (size >= 56.dp) 28.dp else 14.dp

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        // Glow backdrop
        Box(
            Modifier
                .size(size + glowRadius * 2)
                .graphicsLayer { alpha = if (active) 0.55f else 0.25f }
                .background(Blue.copy(alpha = 0.18f), RoundedCornerShape((size + glowRadius * 2) / 2)),
        )

        Canvas(
            Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = if (active) breathe else 1f
                    scaleY = if (active) breathe else 1f
                },
        ) {
            val r = size.toPx() / 2f
            if (active) {
                drawCircle(
                    color = BlueLight.copy(alpha = ringAlpha),
                    radius = r * ringScale,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
            drawCircle(
                brush = ShaderBrush(
                    RadialGradientShader(
                        center = Offset(size.toPx() * 0.35f, size.toPx() * 0.30f),
                        radius = r * 1.6f,
                        colors = listOf(White.copy(alpha = 0.9f), BlueLight, Blue, Black),
                    ),
                ),
                radius = r,
            )
        }
    }
}

/** 8 dp BlueLight dot with an expanding ring while [active]. */
@Composable
fun StatusDot(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "status")
    val ring by transition.animateFloat(0f, 9f, tween(1800), RepeatMode.Restart, label = "ring")
    val ringAlpha by transition.animateFloat(0.7f, 0f, tween(1800), RepeatMode.Restart, label = "ringa")

    Box(modifier = modifier.size(8.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            if (active) {
                drawCircle(
                    color = BlueLight.copy(alpha = ringAlpha),
                    radius = 4.dp.toPx() + ring.dp.toPx(),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            drawCircle(color = BlueLight, radius = 4.dp.toPx())
        }
    }
}

/** 6 dp progress bar: Border track, sliding Blue→BlueLight→Blue fill. */
@Composable
fun AppProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
) {
    val fraction = progress.coerceIn(0f, 1f)
    val transition = rememberInfiniteTransition(label = "progress")
    val slide by transition.animateFloat(0f, 1f, tween(2000), RepeatMode.Restart, label = "slide")

    Box(
        modifier = modifier
            .heightIn(min = 6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Border),
    ) {
        if (fraction > 0f) {
            val widthFraction = 0.6f
            val offset = if (animate) slide * (1f + widthFraction) else 0.5f
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = (offset - widthFraction) * size.width
                        scaleX = widthFraction
                    }
                    .background(Brush.horizontalGradient(listOf(Blue, BlueLight, Blue))),
            )
        }
    }
}

/** Card: Surface @74% fill, 1 dp border, radius 14. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Border,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Surface)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(contentPadding),
    ) {
        content()
    }
}

/** Card with BlueLight border (LAN / accent). */
@Composable
fun AppCardAccent(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    AppCard(modifier = modifier, borderColor = BlueLight, content = content)
}

/** Muted label left, value right. */
@Composable
fun LabelValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueStyle: TextStyle = AppType.body,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        androidx.compose.material3.Text(label, style = AppType.caption)
        androidx.compose.material3.Text(
            value,
            style = valueStyle,
            textAlign = TextAlign.End,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

enum class ButtonVariant { PRIMARY, OUTLINED, INVERSE }

/** Screen header: title (22/700) + optional subtitle/status, action right. */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: @Composable (() -> Unit)? = null,
    action: @Composable (() -> Unit)? = null,
) {
    Box(modifier = modifier.fillMaxWidth().padding(top = 20.dp, start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Column(modifier = Modifier.align(Alignment.CenterStart)) {
            androidx.compose.material3.Text(title, style = AppType.screenTitle)
            if (subtitle != null) {
                Box(Modifier.padding(top = 2.dp)) { subtitle() }
            }
        }
        if (action != null) {
            Box(Modifier.align(Alignment.CenterEnd)) { action() }
        }
    }
}

/** Streaming cursor "▍" blinking while generating. */
@Composable
fun StreamingCursor(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "cursor")
    val alpha by transition.animateFloat(1f, 0f, tween(500), RepeatMode.Reverse, label = "cursor")
    if (visible) {
        androidx.compose.material3.Text(
            "▍",
            style = AppType.body.copy(color = BlueLight.copy(alpha = alpha)),
            modifier = modifier,
        )
    }
}

/**
 * App button: min height 44 dp, radius 10, horizontal padding 14.
 * Primary = Blue fill / white text; Outlined = 1 dp Blue border / white text;
 * Inverse = white fill / black text.
 */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.PRIMARY,
    enabled: Boolean = true,
    fillMaxWidth: Boolean = false,
) {
    val shape = RoundedCornerShape(10.dp)
    val background = when (variant) {
        ButtonVariant.PRIMARY -> if (enabled) Blue else Blue.copy(alpha = 0.4f)
        ButtonVariant.OUTLINED -> if (enabled) Color.Transparent else Color.Transparent
        ButtonVariant.INVERSE -> if (enabled) White else White.copy(alpha = 0.5f)
    }
    val textColor = when (variant) {
        ButtonVariant.PRIMARY -> White
        ButtonVariant.OUTLINED -> if (enabled) White else Muted
        ButtonVariant.INVERSE -> Black
    }
    val borderColor = if (variant == ButtonVariant.OUTLINED) (if (enabled) Blue else Border) else Color.Transparent

    Box(
        modifier = modifier
            .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(background)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Text(text, style = AppType.button.copy(color = textColor))
    }
}
