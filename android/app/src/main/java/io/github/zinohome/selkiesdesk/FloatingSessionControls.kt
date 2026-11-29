package io.github.zinohome.selkiesdesk

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private enum class Edge { LEFT, TOP, RIGHT, BOTTOM }

private fun nearestEdge(point: Offset, width: Float, height: Float): Edge =
    listOf(point.x, point.y, width - point.x, height - point.y)
        .withIndex().minBy { it.value }.index.let(Edge.entries::get)

@Composable
internal fun FloatingSessionControls(
    fullscreen: Boolean,
    position: Pair<Float, Float>,
    savePosition: (Pair<Float, Float>) -> Unit,
    reconnectEnabled: Boolean,
    reconnect: () -> Unit,
    toggleFullscreen: () -> Unit,
    showControls: () -> Unit,
    close: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    val savePositionNow by rememberUpdatedState(savePosition)
    BackHandler(enabled = expanded) { expanded = false }

    BoxWithConstraints(Modifier.fillMaxSize().displayCutoutPadding().padding(8.dp)) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        if (width <= 0 || height <= 0) return@BoxWithConstraints
        val ballSize = with(density) { FLOATING_BALL_SIZE.dp.toPx() }
        val edge = nearestEdge(Offset(position.first * width, position.second * height), width, height)
        val (x, y) = clampFloatingBall(
            drag?.x ?: position.first * width, drag?.y ?: position.second * height, width, height, ballSize
        )
        val center = Offset(x, y)
        val latestCenter by rememberUpdatedState(center)
        val colors = MaterialTheme.colorScheme
        FilledIconButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.atCenter(center, ballSize).size(FLOATING_BALL_SIZE.dp)
                .pointerInput(width, height) {
                    detectDragGestures(
                        onDragStart = {
                            expanded = false
                            drag = latestCenter
                        },
                        onDragEnd = {
                            drag?.let { point ->
                                val (boundedX, boundedY) = clampFloatingBall(point.x, point.y, width, height, ballSize)
                                val snapped = when (nearestEdge(Offset(boundedX, boundedY), width, height)) {
                                    Edge.LEFT -> 0f to boundedY / height
                                    Edge.TOP -> boundedX / width to 0f
                                    Edge.RIGHT -> 1f to boundedY / height
                                    Edge.BOTTOM -> boundedX / width to 1f
                                }
                                savePositionNow(snapped)
                            }
                            drag = null
                        },
                        onDragCancel = { drag = null }
                    ) { change, amount ->
                        change.consume()
                        drag = (drag ?: latestCenter) + amount
                    }
                },
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.surfaceContainerHighest.copy(alpha = 0.88f),
                contentColor = colors.onSurface
            )
        ) {
            Icon(painterResource(R.drawable.ic_more), deskString(if (fullscreen) "全屏会话操作" else "会话辅助球"))
        }

        if (expanded) {
            val actions = buildList {
                if (!fullscreen) add(BallAction("显示工具栏", R.drawable.ic_connections, true, showControls))
                add(BallAction(if (fullscreen) "退出全屏" else "全屏", R.drawable.ic_fullscreen, true, toggleFullscreen))
                add(BallAction("重连", R.drawable.ic_refresh, reconnectEnabled, reconnect))
                add(BallAction("断开", R.drawable.ic_disconnect, true, close))
            }
            val actionSize = with(density) { 48.dp.toPx() }
            val vertical = edge == Edge.LEFT || edge == Edge.RIGHT
            val span = if (vertical) height else width
            val spacing = minOf(with(density) { 52.dp.toPx() }, (span - actionSize).coerceAtLeast(0f) / (actions.size - 1))
            val halfSpan = (actions.size - 1) * spacing / 2
            val gutter = minOf(span / 2, halfSpan + actionSize / 2)
            val axis = (if (vertical) y else x).coerceIn(gutter, span - gutter)
            actions.forEachIndexed { index, action ->
                val along = axis - halfSpan + spacing * index
                val inset = with(density) { (72 - 10 * kotlin.math.abs(index - (actions.lastIndex / 2f))).dp.toPx() }
                val target = when (edge) {
                    Edge.LEFT -> Offset(x + inset, along)
                    Edge.TOP -> Offset(along, y + inset)
                    Edge.RIGHT -> Offset(x - inset, along)
                    Edge.BOTTOM -> Offset(along, y - inset)
                }
                val (actionX, actionY) = clampFloatingBall(target.x, target.y, width, height, actionSize)
                FilledIconButton(
                    onClick = {
                        expanded = false
                        action.run()
                    },
                    enabled = action.enabled,
                    modifier = Modifier.atCenter(Offset(actionX, actionY), actionSize).size(48.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer
                    )
                ) {
                    Icon(painterResource(action.icon), deskString(action.label))
                }
            }
        }
    }
}

private data class BallAction(val label: String, val icon: Int, val enabled: Boolean, val run: () -> Unit)

private fun Modifier.atCenter(center: Offset, size: Float): Modifier = offset {
    IntOffset((center.x - size / 2).roundToInt(), (center.y - size / 2).roundToInt())
}
