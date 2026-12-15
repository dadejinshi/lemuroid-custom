package com.swordfish.touchinput.radial.edit

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.swordfish.touchinput.radial.controls.LemuroidControlButton
import com.swordfish.touchinput.radial.settings.TouchControllerSettingsManager
import gg.padkit.PadKitScope
import gg.padkit.ids.Id
import kotlin.math.roundToInt

private val EXTRA_BUTTON_SIZE = 64.dp

/**
 * Draws the buttons added by the user on top of the default layout. It has to be placed inside
 * the PadKit content so that every button registers its own input handler. Positions are stored
 * as normalized coordinates, so they follow the screen size whatever the orientation is.
 */
@Composable
fun PadKitScope.LemuroidExtraTouchButtons(
    settings: TouchControllerSettingsManager.Settings,
    onMoveExtra: (key: Int, dxNorm: Float, dyNorm: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (settings.extraButtons.isEmpty()) return

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val areaWidth = constraints.maxWidth.toFloat()
        val areaHeight = constraints.maxHeight.toFloat()
        val scale =
            lerp(
                TouchControllerSettingsManager.MIN_SCALE,
                TouchControllerSettingsManager.MAX_SCALE,
                settings.scale,
            )
        val buttonSize = EXTRA_BUTTON_SIZE * scale

        val baseEditState = LocalTouchEditState.current
        val editState =
            baseEditState.copy(
                onDrag = { id, dxPx, dyPx ->
                    val extraKey = TouchEditIds.extraKey(id)
                    if (extraKey != null && areaWidth > 0f && areaHeight > 0f) {
                        onMoveExtra(extraKey, dxPx / areaWidth, dyPx / areaHeight)
                    } else {
                        baseEditState.onDrag(id, dxPx, dyPx)
                    }
                },
            )

        CompositionLocalProvider(LocalTouchEditState provides editState) {
            settings.extraButtons.forEach { button ->
                val id = TouchEditIds.extra(button.key)
                LemuroidControlButton(
                    modifier =
                        Modifier
                            .offset {
                                IntOffset(
                                    x = (button.x * areaWidth - buttonSize.toPx() / 2f).roundToInt(),
                                    y = (button.y * areaHeight - buttonSize.toPx() / 2f).roundToInt(),
                                )
                            }
                            .size(buttonSize)
                            .touchEditNode(id),
                    id = Id.Key(button.key),
                    label = touchEditKeyLabel(button.key),
                )
            }
        }
    }
}
