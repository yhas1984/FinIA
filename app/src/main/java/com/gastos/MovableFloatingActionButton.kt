package com.gastos

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import android.provider.Settings
import com.gastos.repository.FloatingButtonEdge
import com.gastos.repository.FloatingButtonPosition
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal data class FloatingButtonBounds(
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float
) {
    fun clamp(offset: Offset): Offset = Offset(
        x = offset.x.coerceIn(left, right),
        y = offset.y.coerceIn(top, bottom)
    )
}

internal fun positionToOffset(
    position: FloatingButtonPosition,
    bounds: FloatingButtonBounds
): Offset {
    val normalized = position.normalized()
    val yRange = (bounds.bottom - bounds.top).coerceAtLeast(0f)
    return Offset(
        x = if (normalized.edge == FloatingButtonEdge.LEFT) bounds.left else bounds.right,
        y = bounds.top + yRange * normalized.verticalFraction
    )
}

internal fun offsetToPosition(
    offset: Offset,
    bounds: FloatingButtonBounds
): FloatingButtonPosition {
    val clamped = bounds.clamp(offset)
    val edge = if (
        clamped.x <= (bounds.left + bounds.right) / 2f
    ) FloatingButtonEdge.LEFT else FloatingButtonEdge.RIGHT
    val yRange = bounds.bottom - bounds.top
    val fraction = if (yRange > 0f) (clamped.y - bounds.top) / yRange else 1f
    return FloatingButtonPosition(edge, fraction).normalized()
}

internal fun focusHaloColor(isDark: Boolean, surface: Color, onPrimaryContainer: Color): Color =
    if (isDark) onPrimaryContainer else surface

internal fun calculateFloatingButtonBounds(
    containerSize: IntSize,
    buttonSize: IntSize,
    gutterPx: Float,
    topGuardPx: Float,
    bottomPaddingPx: Float,
    safeLeftPx: Float,
    safeRightPx: Float
): FloatingButtonBounds {
    val left = safeLeftPx + gutterPx
    val right = containerSize.width - buttonSize.width - safeRightPx - gutterPx
    val bottom = containerSize.height - buttonSize.height - bottomPaddingPx - gutterPx
    return FloatingButtonBounds(
        left = left,
        right = right.coerceAtLeast(left),
        top = topGuardPx,
        bottom = bottom.coerceAtLeast(topGuardPx)
    )
}

@Composable
internal fun MovableFloatingActionButton(
    id: String,
    position: FloatingButtonPosition,
    bottomContentPadding: Dp,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    onPositionChanged: (FloatingButtonPosition) -> Unit,
    onDragStarted: () -> Unit = {},
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    pressedOverlayColor: Color = Color.Black.copy(alpha = 0.10f),
    elevation: Dp = 4.dp,
    border: BorderStroke? = null
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val safeTopPx = WindowInsets.safeDrawing.getTop(density).toFloat()
    val safeLeftPx = WindowInsets.safeDrawing.getLeft(density, layoutDirection).toFloat()
    val safeRightPx = WindowInsets.safeDrawing.getRight(density, layoutDirection).toFloat()
    val gutterPx = with(density) { 16.dp.toPx() }
    val topGuardPx = safeTopPx + with(density) { 64.dp.toPx() } + gutterPx
    val bottomPaddingPx = with(density) { bottomContentPadding.toPx() }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var buttonSize by remember { mutableStateOf(IntSize.Zero) }
    var targetOffset by remember(id) { mutableStateOf(Offset.Zero) }
    var isDragging by remember(id) { mutableStateOf(false) }
    var isSettling by remember(id) { mutableStateOf(false) }
    var isPositionReady by remember(id) { mutableStateOf(false) }
    var isPressed by remember(id) { mutableStateOf(false) }
    var hasFocus by remember(id) { mutableStateOf(false) }
    var pendingPosition by remember(id) { mutableStateOf<FloatingButtonPosition?>(null) }
    val context = LocalContext.current
    val animationsEnabled = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val buttonShape = shape
    val focusInnerColor = MaterialTheme.colorScheme.primary
    val focusOuterColor = focusHaloColor(
        isDark = isDark,
        surface = MaterialTheme.colorScheme.surface,
        onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    )
    val resolvedElevation = when {
        isDark -> 0.dp
        isDragging -> 10.dp
        isPressed -> 2.dp
        else -> elevation
    }
    val animatedElevation by animateDpAsState(
        targetValue = resolvedElevation,
        animationSpec = if (animationsEnabled) tween(durationMillis = 120) else snap(),
        label = "floatingButtonElevation"
    )
    val guideAlpha by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = if (animationsEnabled) tween(durationMillis = 120) else snap(),
        label = "floatingButtonGuide"
    )

    val bounds = remember(
        containerSize,
        buttonSize,
        gutterPx,
        topGuardPx,
        bottomPaddingPx,
        safeLeftPx,
        safeRightPx
    ) {
        calculateFloatingButtonBounds(
            containerSize = containerSize,
            buttonSize = buttonSize,
            gutterPx = gutterPx,
            topGuardPx = topGuardPx,
            bottomPaddingPx = bottomPaddingPx,
            safeLeftPx = safeLeftPx,
            safeRightPx = safeRightPx
        )
    }

    LaunchedEffect(id, position, bounds, containerSize, buttonSize, isDragging) {
        if (!isDragging && containerSize != IntSize.Zero && buttonSize != IntSize.Zero) {
            val restoredPosition = position.normalized()
            val pending = pendingPosition
            if (pending != null) {
                if (restoredPosition == pending) pendingPosition = null
            }
            val effectivePosition = pending ?: restoredPosition
            val restoredOffset = positionToOffset(effectivePosition, bounds)
            if (!isPositionReady || (restoredOffset - targetOffset).getDistance() > 1f) {
                isSettling = false
                targetOffset = restoredOffset
            }
            isPositionReady = true
        }
    }

    // Si el repositorio no confirma una escritura (o un reset externo la
    // sustituye), abandonamos la posición pendiente y aplicamos el último
    // valor recibido. En producción el SettingsViewModel actualiza el estado
    // de forma optimista, por lo que este fallback no suele activarse.
    LaunchedEffect(id, pendingPosition, position, bounds) {
        val pending = pendingPosition ?: return@LaunchedEffect
        delay(2_000)
        if (pendingPosition == pending && !isDragging) {
            pendingPosition = null
            isSettling = false
            targetOffset = positionToOffset(position.normalized(), bounds)
        }
    }

    val animatedOffset by animateValueAsState(
        targetValue = targetOffset,
        typeConverter = Offset.VectorConverter,
        animationSpec = if (isDragging || !isSettling || !animationsEnabled) {
            snap()
        } else {
            spring(dampingRatio = 0.72f)
        },
        label = "floatingButtonPosition"
    )
    val buttonAlpha by animateFloatAsState(
        targetValue = if (isPositionReady) 1f else 0f,
        animationSpec = if (animationsEnabled) tween(durationMillis = 150) else snap(),
        label = "floatingButtonAlpha"
    )
    val scale by animateFloatAsState(
        targetValue = when {
            isDragging -> 1.06f
            isPressed -> 0.92f
            else -> 1f
        },
        animationSpec = when {
            !animationsEnabled -> snap()
            isDragging -> tween(durationMillis = 120)
            else -> tween(durationMillis = 100)
        },
        label = "floatingButtonScale"
    )
    val previewEdge = offsetToPosition(targetOffset, bounds).edge
    val edgeStateDescription = stringResource(
        if (previewEdge == FloatingButtonEdge.LEFT) {
            R.string.floating_button_state_left
        } else {
            R.string.floating_button_state_right
        }
    )
    val moveLeftLabel = stringResource(R.string.floating_button_move_left)
    val moveRightLabel = stringResource(R.string.floating_button_move_right)
    val resetPositionLabel = stringResource(R.string.floating_button_reset_position)

    fun snapAndPersist(edge: FloatingButtonEdge? = null) {
        val calculated = offsetToPosition(targetOffset, bounds)
        val snapped = calculated.copy(edge = edge ?: calculated.edge).normalized()
        isSettling = true
        targetOffset = positionToOffset(snapped, bounds)
        pendingPosition = snapped
        onPositionChanged(snapped)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        if (isDragging) {
            Box(
                modifier = Modifier
                    .align(
                        if (previewEdge == FloatingButtonEdge.LEFT) {
                            Alignment.CenterStart
                        } else {
                            Alignment.CenterEnd
                        }
                    )
                    .fillMaxHeight(0.40f)
                    .width(4.dp)
                    .padding(
                        start = if (previewEdge == FloatingButtonEdge.LEFT) 10.dp else 0.dp,
                        end = if (previewEdge == FloatingButtonEdge.RIGHT) 10.dp else 0.dp
                    )
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.70f * guideAlpha),
                        RoundedCornerShape(99.dp)
                    )
            )
        }

        Surface(
            modifier = Modifier
                .size(56.dp)
                .onSizeChanged { buttonSize = it }
                // Una sola sombra, en graphicsLayer para que escale con el disco.
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = buttonAlpha
                    shadowElevation = animatedElevation.toPx()
                    this.shape = buttonShape
                    clip = false
                }
                .offset {
                    IntOffset(animatedOffset.x.roundToInt(), animatedOffset.y.roundToInt())
                }
                .drawBehind {
                    if (!hasFocus) return@drawBehind
                    val gap = 2.dp.toPx()
                    val ring = 2.dp.toPx()
                    // Aro interior primary + halo exterior surface, separados del FAB por 2 dp.
                    val innerOutline = buttonShape.createOutline(
                        Size(size.width + gap * 2f, size.height + gap * 2f),
                        layoutDirection,
                        this
                    )
                    translate(-gap, -gap) {
                        drawOutlinePath(innerOutline, focusInnerColor, ring)
                    }
                    val outerOutline = buttonShape.createOutline(
                        Size(
                            size.width + (gap + ring) * 2f,
                            size.height + (gap + ring) * 2f
                        ),
                        layoutDirection,
                        this
                    )
                    translate(-(gap + ring), -(gap + ring)) {
                        drawOutlinePath(outerOutline, focusOuterColor, ring)
                    }
                }
                .border(
                    border = if (hasFocus) {
                        BorderStroke(0.dp, Color.Transparent)
                    } else {
                        border ?: BorderStroke(0.dp, Color.Transparent)
                    },
                    shape = buttonShape
                )
                .semantics(mergeDescendants = true) {
                    this.contentDescription = contentDescription
                    role = Role.Button
                    stateDescription = edgeStateDescription
                    onClick(label = contentDescription) {
                        onClick()
                        true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction(moveLeftLabel) {
                            snapAndPersist(FloatingButtonEdge.LEFT)
                            true
                        },
                        CustomAccessibilityAction(moveRightLabel) {
                            snapAndPersist(FloatingButtonEdge.RIGHT)
                            true
                        },
                        CustomAccessibilityAction(resetPositionLabel) {
                            isSettling = true
                            val defaultPosition = FloatingButtonPosition()
                            targetOffset = positionToOffset(defaultPosition, bounds)
                            pendingPosition = defaultPosition
                            onPositionChanged(defaultPosition)
                            true
                        }
                    )
                }
                .onFocusChanged { hasFocus = it.isFocused }
                .focusable()
                .onKeyEvent { event ->
                    val activates = event.type == KeyEventType.KeyUp && event.key in setOf(
                        Key.Enter,
                        Key.NumPadEnter,
                        Key.DirectionCenter,
                        Key.Spacebar
                    )
                    if (activates) {
                        onClick()
                        true
                    } else {
                        false
                    }
                }
                .pointerInput(id, onClick) {
                    detectTapGestures(
                        onPress = {
                            isPressed = true
                            try {
                                tryAwaitRelease()
                            } finally {
                                isPressed = false
                            }
                        },
                        onTap = { onClick() }
                    )
                }
                .pointerInput(id, bounds) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            onDragStarted()
                            isDragging = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            targetOffset = bounds.clamp(targetOffset + dragAmount)
                        },
                        onDragEnd = {
                            isDragging = false
                            snapAndPersist()
                        },
                        onDragCancel = {
                            isDragging = false
                            targetOffset = positionToOffset(
                                pendingPosition ?: position.normalized(),
                                bounds
                            )
                        }
                    )
                },
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            shadowElevation = 0.dp,
            tonalElevation = 0.dp
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (isPressed) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .clip(shape)
                            .background(pressedOverlayColor)
                    )
                }
                Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        }
    }
}

private fun Outline.toPath(): Path = when (this) {
    is Outline.Generic -> path
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Rectangle -> Path().apply { addRect(rect) }
}

private fun DrawScope.drawOutlinePath(outline: Outline, color: Color, strokeWidth: Float) {
    drawPath(outline.toPath(), color = color, style = Stroke(strokeWidth))
}
