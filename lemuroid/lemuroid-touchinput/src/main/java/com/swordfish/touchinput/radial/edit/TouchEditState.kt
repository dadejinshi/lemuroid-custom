package com.swordfish.touchinput.radial.edit

import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.swordfish.touchinput.radial.settings.TouchControllerSettingsManager
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Kind of on screen node currently selected in the touch controls editor.
 */
enum class TouchEditNodeKind {
    SINGLE_KEY,
    KEY_GROUP,
    DIRECTION,
    ANALOG,
    EXTRA_KEY,
}

/**
 * Stable identifiers of the draggable on screen nodes. The same identifier is used as key of the
 * persisted offsets, so it must stay stable across releases.
 */
object TouchEditIds {
    fun key(key: Int): String = "k$key"

    fun keyGroup(keys: List<Int>): String = "g" + keys.joinToString("-")

    fun direction(motionSource: Int): String = "d$motionSource"

    fun analog(motionSource: Int): String = "a$motionSource"

    fun extra(key: Int): String = "e$key"

    fun isExtra(id: String): Boolean = id.startsWith(EXTRA_PREFIX)

    fun extraKey(id: String): Int? =
        if (isExtra(id)) {
            id.substring(1).toIntOrNull()
        } else {
            null
        }

    fun nodeKind(id: String): TouchEditNodeKind =
        when {
            isExtra(id) -> TouchEditNodeKind.EXTRA_KEY
            id.startsWith(GROUP_PREFIX) -> TouchEditNodeKind.KEY_GROUP
            id.startsWith(KEY_PREFIX) -> TouchEditNodeKind.SINGLE_KEY
            id.startsWith(DIRECTION_PREFIX) -> TouchEditNodeKind.DIRECTION
            else -> TouchEditNodeKind.ANALOG
        }

    /** Digital keys of a node. Those are the keys that can be turned into turbo keys. */
    fun keyIds(id: String): List<Int> =
        when (nodeKind(id)) {
            TouchEditNodeKind.EXTRA_KEY -> listOfNotNull(extraKey(id))
            TouchEditNodeKind.SINGLE_KEY -> listOfNotNull(id.substring(1).toIntOrNull())
            TouchEditNodeKind.KEY_GROUP ->
                id.substring(1)
                    .split(GROUP_SEPARATOR)
                    .mapNotNull { it.toIntOrNull() }
            else -> emptyList()
        }

    private const val EXTRA_PREFIX = "e"
    private const val GROUP_PREFIX = "g"
    private const val KEY_PREFIX = "k"
    private const val DIRECTION_PREFIX = "d"
    private const val GROUP_SEPARATOR = "-"
}

/** All the digital keys the user can add on top of the default layout. */
val TOUCH_EDIT_ADDABLE_KEYS: List<Int> =
    listOf(
        KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_BUTTON_L1,
        KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_L2,
        KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_START,
        KeyEvent.KEYCODE_BUTTON_SELECT,
    )

/** Human readable label of a digital key, shared by the editor and the added buttons. */
fun touchEditKeyLabel(key: Int): String =
    when (key) {
        KeyEvent.KEYCODE_BUTTON_A -> "A"
        KeyEvent.KEYCODE_BUTTON_B -> "B"
        KeyEvent.KEYCODE_BUTTON_C -> "C"
        KeyEvent.KEYCODE_BUTTON_X -> "X"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y"
        KeyEvent.KEYCODE_BUTTON_Z -> "Z"
        KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "R2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_BUTTON_START -> "Start"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
        KeyEvent.KEYCODE_BUTTON_MODE -> "Menu"
        else -> "K$key"
    }

/**
 * Mutable state of the touch controls editor. It is provided to the whole pad hierarchy so every
 * control can apply its own offset and take part to the selection/drag gestures.
 */
data class TouchEditState(
    val enabled: Boolean = false,
    val selectedId: String? = null,
    val offsets: Map<String, TouchControllerSettingsManager.KeyOffset> = emptyMap(),
    val onSelect: (String?) -> Unit = {},
    val onDrag: (id: String, dxPx: Float, dyPx: Float) -> Unit = { _, _, _ -> },
    val onDragEnd: () -> Unit = {},
    /** Reports the laid out bounds of every node so the owner can clamp the drag inside the screen. */
    val onBoundsChanged: (id: String, bounds: Rect) -> Unit = { _, _ -> },
)

val LocalTouchEditState =
    staticCompositionLocalOf { TouchEditState() }

private val SELECTION_COLOR = Color(0xFFFFC107)

/** Tag of the drag-chain instrumentation required by the spec (§3.2 phase 1). */
private const val TAG = "TouchEditTrace"

/** Monotonic id so every log line emitted during a single drag can be correlated. */
private val DRAG_TRACE = AtomicInteger()

/**
 * Applies the persisted offset of a node and, while the editor is open, its selection highlight
 * together with the tap to select / drag to move gestures.
 */
@Composable
fun Modifier.touchEditNode(id: String): Modifier {
    val editState = LocalTouchEditState.current
    val latestEditState = rememberUpdatedState(editState)
    val density = LocalDensity.current
    val offset = editState.offsets[id]
    // Only logs when the value actually changes, otherwise recomposition would flood logcat.
    remember(offset, id) {
        Log.i(TAG, "render id=$id offset=${offset?.let { "${it.x},${it.y}" } ?: "none"}")
    }

    val positionModifier =
        if (offset != null) {
            Modifier.offset {
                IntOffset(
                    x = with(density) { offset.x.dp.toPx() }.roundToInt(),
                    y = with(density) { offset.y.dp.toPx() }.roundToInt(),
                )
            }
        } else {
            Modifier
        }

    if (!editState.enabled) {
        return this.then(positionModifier)
    }

    val selected = editState.selectedId == id

    return this
        .then(positionModifier)
        .then(if (selected) Modifier.touchEditSelectionHighlight() else Modifier)
        // Probe: proves whether this modifier is attached to a real laid out node and records
        // where the node actually is. Needed to tell "no layout" from "gesture eaten".
        .onGloballyPositioned { coords ->
            val rect = coords.boundsInRoot()
            latestEditState.value.onBoundsChanged(id, rect)
            Log.i(TAG, "bounds id=$id rect=$rect sizePx=${rect.width}x${rect.height}")
        }
        // A single gesture detector owns both tap and drag: two competing detectors on the same
        // node let detectTapGestures consume the down change, which cancels the drag detector.
        .pointerInput(id) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                var dragging = false
                var accumulated = Offset.Zero
                var last = down.position
                var trace = -1
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    // Another handler (e.g. the editor panel on top) already owns this pointer.
                    if (change.isConsumed) {
                        Log.i(TAG, "trace=$trace gestureTakenByOther id=$id")
                        break
                    }
                    val delta = change.position - last
                    last = change.position
                    accumulated += delta
                    if (!dragging && accumulated.getDistance() > viewConfiguration.touchSlop) {
                        dragging = true
                        trace = DRAG_TRACE.incrementAndGet()
                        Log.i(TAG, "trace=$trace dragStart id=$id at=(${down.position.x},${down.position.y})")
                    }
                    if (dragging) {
                        change.consume()
                        Log.i(TAG, "trace=$trace dragDelta id=$id dx=${delta.x} dy=${delta.y}")
                        latestEditState.value.onDrag(id, delta.x, delta.y)
                    }
                }
                if (dragging) {
                    Log.i(TAG, "trace=$trace dragEnd id=$id")
                    latestEditState.value.onDragEnd()
                } else {
                    Log.i(TAG, "tap id=$id -> onSelect")
                    latestEditState.value.onSelect(id)
                }
            }
        }
}

private fun Modifier.touchEditSelectionHighlight(): Modifier =
    drawWithContent {
        drawContent()
        val stroke = SELECTION_STROKE_WIDTH.toPx()
        drawRoundRect(
            color = SELECTION_COLOR,
            topLeft = Offset(stroke, stroke),
            size = Size(maxOf(0f, size.width - 2 * stroke), maxOf(0f, size.height - 2 * stroke)),
            cornerRadius = CornerRadius(SELECTION_CORNER_RADIUS.toPx()),
            style = Stroke(width = stroke),
        )
    }

private val SELECTION_STROKE_WIDTH = 3.dp
private val SELECTION_CORNER_RADIUS = 10.dp
