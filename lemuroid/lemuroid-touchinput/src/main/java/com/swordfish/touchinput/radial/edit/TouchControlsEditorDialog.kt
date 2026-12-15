package com.swordfish.touchinput.radial.edit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swordfish.touchinput.controller.R
import com.swordfish.touchinput.radial.settings.TouchControllerSettingsManager

private val EDIT_DIALOG_MAX_HEIGHT = 420.dp

/**
 * Editor of the touch controls.
 *
 * It is deliberately **not** a `Dialog`: a Dialog is a separate full screen window, which covered
 * the whole virtual pad and made it impossible to select or drag a button. This composable is
 * rendered inside the game window, anchored to the top, so the pad at the bottom stays visible and
 * touchable. Only the panel itself handles pointer input; the transparent area around it lets
 * touches reach the pad.
 *
 * It only renders, every change is committed through [onSettingsChange].
 */
@Composable
fun TouchControlsEditorDialog(
    settings: TouchControllerSettingsManager.Settings,
    allowRotation: Boolean,
    selectedId: String?,
    onSettingsChange: (TouchControllerSettingsManager.Settings) -> Unit,
    onResetAll: () -> Unit,
    onDone: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Card(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
                    .heightIn(max = EDIT_DIALOG_MAX_HEIGHT)
                    // Swallow every pointer event inside the panel so tapping a slider cannot also
                    // select or drag a pad button that happens to sit underneath.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.touch_customize_hint),
                    style = MaterialTheme.typography.bodySmall,
                )

                TouchEditSlider(
                    label = stringResource(R.string.touch_customize_scale),
                    value = settings.scale,
                    onValueChange = { onSettingsChange(settings.copy(scale = it)) },
                )
                TouchEditSlider(
                    label = stringResource(R.string.touch_customize_margin_horizontal),
                    value = settings.marginX,
                    onValueChange = { onSettingsChange(settings.copy(marginX = it)) },
                )
                TouchEditSlider(
                    label = stringResource(R.string.touch_customize_margin_vertical),
                    value = settings.marginY,
                    onValueChange = { onSettingsChange(settings.copy(marginY = it)) },
                )
                if (allowRotation) {
                    TouchEditSlider(
                        label = stringResource(R.string.touch_customize_rotate),
                        value = settings.rotation,
                        onValueChange = { onSettingsChange(settings.copy(rotation = it)) },
                    )
                }

                TouchEditSelectedSection(
                    settings = settings,
                    selectedId = selectedId,
                    onSettingsChange = onSettingsChange,
                )

                TouchEditAddSection(
                    settings = settings,
                    onSettingsChange = onSettingsChange,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    TextButton(onClick = onResetAll) {
                        Text(text = stringResource(R.string.touch_customize_button_reset))
                    }
                    TextButton(onClick = onDone) {
                        Text(text = stringResource(R.string.touch_customize_button_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun TouchEditSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Text(text = label, style = MaterialTheme.typography.labelMedium)
        Slider(value = value, onValueChange = onValueChange)
    }
}

@Composable
private fun TouchEditSelectedSection(
    settings: TouchControllerSettingsManager.Settings,
    selectedId: String?,
    onSettingsChange: (TouchControllerSettingsManager.Settings) -> Unit,
) {
    if (selectedId == null) {
        Text(
            text = stringResource(R.string.touch_customize_no_selection),
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }

    Text(
        text = touchEditNodeTitle(selectedId),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )

    val turboKeys = TouchEditIds.keyIds(selectedId)
    if (turboKeys.isNotEmpty()) {
        Text(
            text = stringResource(R.string.touch_customize_turbo),
            style = MaterialTheme.typography.labelMedium,
        )
        turboKeys.forEach { key ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = touchEditKeyLabel(key),
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = key in settings.turboKeys,
                    onCheckedChange = { enabled ->
                        val updatedKeys =
                            if (enabled) {
                                settings.turboKeys + key
                            } else {
                                settings.turboKeys - key
                            }
                        onSettingsChange(settings.copy(turboKeys = updatedKeys))
                    },
                )
            }
        }
    }

    val isExtra = TouchEditIds.isExtra(selectedId)
    val hasOffset = settings.offsets.containsKey(selectedId)
    if (isExtra) {
        TextButton(
            onClick = {
                onSettingsChange(
                    settings.copy(
                        extraButtons = settings.extraButtons.filterNot { TouchEditIds.extra(it.key) == selectedId },
                    ),
                )
            },
        ) {
            Text(text = stringResource(R.string.touch_customize_delete))
        }
    } else if (hasOffset) {
        TextButton(
            onClick = { onSettingsChange(settings.copy(offsets = settings.offsets - selectedId)) },
        ) {
            Text(text = stringResource(R.string.touch_customize_reset_position))
        }
    }
}

@Composable
private fun TouchEditAddSection(
    settings: TouchControllerSettingsManager.Settings,
    onSettingsChange: (TouchControllerSettingsManager.Settings) -> Unit,
) {
    Text(
        text = stringResource(R.string.touch_customize_add),
        style = MaterialTheme.typography.labelMedium,
    )

    val candidates =
        TOUCH_EDIT_ADDABLE_KEYS.filter { key ->
            settings.extraButtons.none { it.key == key }
        }

    if (candidates.isEmpty()) return

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        candidates.forEach { key ->
            FilterChip(
                selected = false,
                onClick = {
                    val newButton = TouchControllerSettingsManager.ExtraButton(key = key)
                    onSettingsChange(settings.copy(extraButtons = settings.extraButtons + newButton))
                },
                label = { Text(text = touchEditKeyLabel(key)) },
            )
        }
    }
}

@Composable
private fun touchEditNodeTitle(id: String): String =
    when (TouchEditIds.nodeKind(id)) {
        TouchEditNodeKind.DIRECTION -> stringResource(R.string.touch_customize_node_dpad)
        TouchEditNodeKind.ANALOG -> stringResource(R.string.touch_customize_node_analog)
        else -> TouchEditIds.keyIds(id).joinToString("+") { touchEditKeyLabel(it) }
    }
