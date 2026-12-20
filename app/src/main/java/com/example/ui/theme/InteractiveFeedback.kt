package com.example.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Global animated Indication for both desktop/mouse hover and Android touch press.
 * Renders:
 *  - Soft radiant hover glow + hairline border shimmer when hovered by cursor/mouse
 *  - Subtle focus halo for keyboard/D-pad navigation
 *  - Expanding radial ripple wave from exact touch/click coordinates on press
 */
data class MtsTactileIndication(
    private val accentColor: Color,
    private val isDark: Boolean
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode {
        return MtsTactileIndicationNode(
            interactionSource = interactionSource,
            accentColor = accentColor,
            isDark = isDark
        )
    }

    private class MtsTactileIndicationNode(
        private val interactionSource: InteractionSource,
        private val accentColor: Color,
        private val isDark: Boolean
    ) : Modifier.Node(), DrawModifierNode {

        private val hoverAlpha = Animatable(0f)
        private val focusAlpha = Animatable(0f)
        private val pressOverlayAlpha = Animatable(0f)
        private val rippleRadiusFraction = Animatable(0f)
        private val rippleAlpha = Animatable(0f)
        private var lastPressOffset: Offset? = null

        override fun onAttach() {
            coroutineScope.launch {
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is HoverInteraction.Enter -> {
                            launch { hoverAlpha.animateTo(1f, tween(durationMillis = 160)) }
                        }
                        is HoverInteraction.Exit -> {
                            launch { hoverAlpha.animateTo(0f, tween(durationMillis = 210)) }
                        }
                        is FocusInteraction.Focus -> {
                            launch { focusAlpha.animateTo(1f, tween(durationMillis = 160)) }
                        }
                        is FocusInteraction.Unfocus -> {
                            launch { focusAlpha.animateTo(0f, tween(durationMillis = 180)) }
                        }
                        is PressInteraction.Press -> {
                            lastPressOffset = interaction.pressPosition
                            launch { pressOverlayAlpha.animateTo(1f, tween(durationMillis = 90)) }
                            launch {
                                rippleRadiusFraction.snapTo(0.08f)
                                rippleAlpha.snapTo(1f)
                                launch {
                                    rippleRadiusFraction.animateTo(1.15f, tween(durationMillis = 360))
                                }
                                launch {
                                    rippleAlpha.animateTo(0f, tween(durationMillis = 420))
                                }
                            }
                        }
                        is PressInteraction.Release, is PressInteraction.Cancel -> {
                            launch { pressOverlayAlpha.animateTo(0f, tween(durationMillis = 220)) }
                        }
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()

            val h = hoverAlpha.value
            val f = focusAlpha.value
            val p = pressOverlayAlpha.value
            val rAlpha = rippleAlpha.value

            val highlightTint = if (isDark) Color.White else accentColor

            // Soft cursor hover sheen + hairline rim
            if (h > 0.005f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (if (isDark) 0.14f else 0.18f) * h),
                            highlightTint.copy(alpha = 0.08f * h)
                        )
                    )
                )
                val adaptiveRadius = minOf(size.minDimension / 2f, 14.dp.toPx())
                drawRoundRect(
                    color = highlightTint.copy(alpha = 0.24f * h),
                    cornerRadius = CornerRadius(adaptiveRadius, adaptiveRadius),
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }

            // Focus glow for keyboard/D-pad navigation
            if (f > 0.005f) {
                drawRect(color = highlightTint.copy(alpha = 0.12f * f))
            }

            // Held press feedback tint
            if (p > 0.005f) {
                drawRect(color = highlightTint.copy(alpha = 0.14f * p))
            }

            // Expanding radial ripple wave from exact pointer/touch point
            if (rAlpha > 0.005f) {
                val origin = lastPressOffset ?: Offset(size.width / 2f, size.height / 2f)
                val maxRadius = maxOf(
                    hypot(origin.x, origin.y),
                    hypot(size.width - origin.x, origin.y),
                    hypot(origin.x, size.height - origin.y),
                    hypot(size.width - origin.x, size.height - origin.y)
                ).coerceAtLeast(1f)
                val currentRadius = maxRadius * rippleRadiusFraction.value
                drawCircle(
                    color = highlightTint.copy(alpha = 0.26f * rAlpha),
                    radius = currentRadius,
                    center = origin
                )
            }
        }
    }
}

/**
 * Adds physical spring bounce feedback on both cursor hover (lift + slight zoom + hand cursor)
 * and finger/mouse press (crisp tactile squash).
 */
fun Modifier.tactileBounce(
    interactionSource: MutableInteractionSource,
    hoverScale: Float = 1.032f,
    pressScale: Float = 0.945f,
    hoverLift: Dp = (-2).dp
): Modifier = composed {
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val targetScale = when {
        isPressed -> pressScale
        isHovered -> hoverScale
        else -> 1f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tactile_scale"
    )
    val lift by animateDpAsState(
        targetValue = if (isHovered && !isPressed) hoverLift else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tactile_lift"
    )

    this
        .pointerHoverIcon(PointerIcon.Hand)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationY = lift.toPx()
        }
}
