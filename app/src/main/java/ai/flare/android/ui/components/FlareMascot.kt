package ai.flare.android.ui.components

import ai.flare.android.ui.theme.FlareColors
import ai.flare.android.voice.VoiceSessionState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Native Jetpack Compose Canvas port of Flare's orange flame-droplet mascot.
 *
 * Strictly zero-vibration: uses only a gentle halo opacity breath when listening
 * or working — no jitter, shake, or distracting bounce.
 */
@Composable
fun FlareMascot(
    state: VoiceSessionState,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier
) {
    val haloTarget = when (state) {
        VoiceSessionState.LISTENING -> FlareColors.FlameOrange
        VoiceSessionState.THINKING, VoiceSessionState.WORKING -> FlareColors.FlameCoral
        VoiceSessionState.AWAITING_APPROVAL -> FlareColors.HoldAmber
        VoiceSessionState.ERROR -> FlareColors.CutawayRed
        VoiceSessionState.IDLE, VoiceSessionState.SESSION_ENDED -> FlareColors.LandedGreen
    }
    val haloColor by animateColorAsState(targetValue = haloTarget, label = "flare_halo_color")

    val active = state == VoiceSessionState.LISTENING ||
        state == VoiceSessionState.THINKING ||
        state == VoiceSessionState.WORKING

    val infiniteTransition = rememberInfiniteTransition(label = "flare_calm_breath")
    val haloAlpha by infiniteTransition.animateFloat(
        initialValue = if (active) 0.14f else 0.06f,
        targetValue = if (active) 0.30f else 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "flare_halo_alpha"
    )

    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "Flare mascot status: ${state.label}" }
    ) {
        val w = this.size.width
        val h = this.size.height
        val cx = w * 0.5f
        val cy = h * 0.52f

        // Soft calm status halo
        drawCircle(
            color = haloColor.copy(alpha = haloAlpha),
            radius = w * 0.48f,
            center = Offset(cx, cy)
        )

        // Flame-droplet body path adapted from desktop DropBuddy
        val flamePath = Path().apply {
            moveTo(w * 0.50f, h * 0.12f)
            cubicTo(w * 0.50f, h * 0.12f, w * 0.80f, h * 0.36f, w * 0.80f, h * 0.61f)
            cubicTo(w * 0.80f, h * 0.78f, w * 0.67f, h * 0.89f, w * 0.50f, h * 0.89f)
            cubicTo(w * 0.33f, h * 0.89f, w * 0.20f, h * 0.78f, w * 0.20f, h * 0.61f)
            cubicTo(w * 0.20f, h * 0.44f, w * 0.34f, h * 0.32f, w * 0.42f, h * 0.21f)
            cubicTo(w * 0.46f, h * 0.16f, w * 0.50f, h * 0.12f, w * 0.50f, h * 0.12f)
            close()
        }

        val bodyBrush = Brush.verticalGradient(
            colors = if (state == VoiceSessionState.SESSION_ENDED) {
                listOf(Color(0xFFB56B4E), Color(0xFF7D4331))
            } else {
                listOf(FlareColors.FlameGold, FlareColors.FlameOrange, Color(0xFFE03A12))
            }
        )
        drawPath(path = flamePath, brush = bodyBrush)

        // Subtle crisp white rim
        drawPath(
            path = flamePath,
            color = Color.White.copy(alpha = 0.85f),
            style = Stroke(width = w * 0.032f)
        )

        // Expressive eyes
        val eyeColor = Color(0xFF1F110B)
        val eyeY = h * 0.59f
        val eyeRadius = w * 0.045f
        if (state == VoiceSessionState.SESSION_ENDED) {
            // Calm closed eyes when session ended
            drawLine(
                color = eyeColor,
                start = Offset(w * 0.37f, eyeY),
                end = Offset(w * 0.45f, eyeY),
                strokeWidth = w * 0.035f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = eyeColor,
                start = Offset(w * 0.55f, eyeY),
                end = Offset(w * 0.63f, eyeY),
                strokeWidth = w * 0.035f,
                cap = StrokeCap.Round
            )
        } else {
            drawCircle(color = eyeColor, radius = eyeRadius, center = Offset(w * 0.42f, eyeY))
            drawCircle(color = eyeColor, radius = eyeRadius, center = Offset(w * 0.58f, eyeY))
        }

        // Calm smile arc
        drawArc(
            color = eyeColor,
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(w * 0.43f, h * 0.63f),
            size = Size(w * 0.14f, h * 0.09f),
            style = Stroke(width = w * 0.032f, cap = StrokeCap.Round)
        )
    }
}
