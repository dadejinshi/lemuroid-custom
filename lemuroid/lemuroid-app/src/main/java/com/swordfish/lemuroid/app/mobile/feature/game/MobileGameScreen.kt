package com.swordfish.lemuroid.app.mobile.feature.game

import android.graphics.RectF
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.viewinterop.AndroidView
import androidx.constraintlayout.compose.ConstraintLayout
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelTouchControls.Companion.MENU_LOADING_ANIMATION_MILLIS
import com.swordfish.lemuroid.app.shared.settings.HapticFeedbackMode
import com.swordfish.lemuroid.lib.controller.ControllerConfig
import com.swordfish.touchinput.controller.R
import com.swordfish.touchinput.radial.LemuroidPadTheme
import com.swordfish.touchinput.radial.LocalLemuroidPadTheme
import com.swordfish.touchinput.radial.edit.LemuroidExtraTouchButtons
import com.swordfish.touchinput.radial.edit.LocalTouchEditState
import com.swordfish.touchinput.radial.edit.TouchControlsEditorDialog
import com.swordfish.touchinput.radial.edit.TouchEditIds
import com.swordfish.touchinput.radial.edit.TouchEditState
import com.swordfish.touchinput.radial.sensors.TiltConfiguration
import com.swordfish.touchinput.radial.settings.TouchControllerSettingsManager
import com.swordfish.touchinput.radial.ui.GlassSurface
import com.swordfish.touchinput.radial.ui.LemuroidButtonPressFeedback
import gg.padkit.PadKit
import gg.padkit.config.HapticFeedbackType
import gg.padkit.inputstate.InputState

private const val TRACE_TAG = "TouchEditTrace"

/**
 * Keeps the state of the touch controls editor: the settings being edited (draft), the selected
 * node and all the callbacks used by the editor dialog and by the pads while dragging.
 */
private class TouchEditSession(
    private val viewModel: BaseGameScreenViewModel,
    private val storedSettings: State<TouchControllerSettingsManager.Settings?>,
    private val density: Density,
) {
    var draft by mutableStateOf<TouchControllerSettingsManager.Settings?>(null)
        private set

    var selectedId by mutableStateOf<String?>(null)
        private set

    /** Laid out bounds of every editable node, keyed by node id. Not snapshot state on purpose. */
    private val nodeBounds = mutableMapOf<String, Rect>()

    /** Size of the whole touch area in px, used to keep dragged nodes on screen. */
    private var screenSize: androidx.compose.ui.geometry.Size? = null

    fun onNodeBoundsChanged(
        id: String,
        bounds: Rect,
    ) {
        nodeBounds[id] = bounds
    }

    fun setScreenSize(size: androidx.compose.ui.geometry.Size) {
        screenSize = size
    }

    val settings: TouchControllerSettingsManager.Settings
        get() = draft ?: storedSettings.value ?: TouchControllerSettingsManager.Settings()

    /**
     * A stored value which differs from the draft means the settings were replaced from outside
     * (reset, different orientation...), so the draft must be dropped.
     */
    fun onStoredSettingsChanged(stored: TouchControllerSettingsManager.Settings?) {
        Log.i(
            TRACE_TAG,
            "storedSettingsChanged offsets=${describeOffsets(stored?.offsets ?: emptyMap())} " +
                "draftOffsets=${describeOffsets(draft?.offsets ?: emptyMap())} " +
                "willDropDraft=${draft != null && draft != stored}",
        )
        if (draft != null && draft != stored) {
            draft = null
        }
    }

    fun editState(enabled: Boolean): TouchEditState {
        return TouchEditState(
            enabled = enabled,
            selectedId = selectedId,
            offsets = settings.offsets,
            onSelect = { id -> selectedId = if (selectedId == id) null else id },
            onDrag = ::dragNode,
            onDragEnd = ::commitDraft,
            onBoundsChanged = ::onNodeBoundsChanged,
        )
    }

    fun commit(updated: TouchControllerSettingsManager.Settings) {
        draft = updated
        // A selected button which was just deleted must not stay selected.
        selectedId =
            selectedId?.let { id ->
                val stillExists =
                    !TouchEditIds.isExtra(id) ||
                        updated.extraButtons.any { TouchEditIds.extra(it.key) == id }
                if (stillExists) id else null
            }
        viewModel.updateTouchControllerSettings(updated)
    }

    fun commitDraft() {
        draft?.let {
            Log.i(TRACE_TAG, "commitDraft offsets=${describeOffsets(it.offsets)}")
            viewModel.updateTouchControllerSettings(it)
        }
    }

    fun onEditorClosed() {
        selectedId = null
    }

    fun resetAll() {
        draft = null
        selectedId = null
        viewModel.resetTouchControls()
    }

    private fun dragNode(
        id: String,
        dxPx: Float,
        dyPx: Float,
    ) {
        if (!dxPx.isFinite() || !dyPx.isFinite()) return

        // Keep at least MIN_VISIBLE_RATIO of the node inside the touch area, so a node can never
        // be dragged somewhere it cannot be found again (spec §4.3 item 5, acceptance E1-07).
        var dx = dxPx
        var dy = dyPx
        val bounds = nodeBounds[id]
        val area = screenSize
        if (bounds != null && area != null) {
            val minDx = MIN_VISIBLE_RATIO * bounds.width - bounds.right
            val maxDx = area.width - bounds.left - MIN_VISIBLE_RATIO * bounds.width
            val minDy = MIN_VISIBLE_RATIO * bounds.height - bounds.bottom
            val maxDy = area.height - bounds.top - MIN_VISIBLE_RATIO * bounds.height
            dx = if (minDx <= maxDx) dx.coerceIn(minDx, maxDx) else 0f
            dy = if (minDy <= maxDy) dy.coerceIn(minDy, maxDy) else 0f
        }

        val dxDp = with(density) { dx.toDp().value }
        val dyDp = with(density) { dy.toDp().value }
        val current = settings
        val previous = current.offsets[id] ?: TouchControllerSettingsManager.KeyOffset()
        val updated =
            TouchControllerSettingsManager.KeyOffset(
                x = previous.x + dxDp,
                y = previous.y + dyDp,
            )
        draft = current.copy(offsets = current.offsets + (id to updated))
        Log.i(
            TRACE_TAG,
            "dragNode id=$id dpx=${dxPx}/${dyPx} clamped=$dx/$dy dp=$dxDp/$dyDp " +
                "offset=${updated.x},${updated.y} " +
                "draftOffsets=${describeOffsets(draft?.offsets ?: emptyMap())}",
        )
    }

    private fun describeOffsets(offsets: Map<String, TouchControllerSettingsManager.KeyOffset>): String =
        offsets.entries.joinToString(",") { "${it.key}=${it.value.x}/${it.value.y}" }

    fun moveExtra(
        key: Int,
        dxNorm: Float,
        dyNorm: Float,
    ) {
        val current = settings
        draft =
            current.copy(
                extraButtons =
                    current.extraButtons.map { button ->
                        if (button.key == key) {
                            button.copy(
                                x = (button.x + dxNorm).coerceIn(MIN_EXTRA_POSITION, MAX_EXTRA_POSITION),
                                y = (button.y + dyNorm).coerceIn(MIN_EXTRA_POSITION, MAX_EXTRA_POSITION),
                            )
                        } else {
                            button
                        }
                    },
            )
    }

    companion object {
        private const val MIN_EXTRA_POSITION = 0.05f
        private const val MAX_EXTRA_POSITION = 0.95f

        /** How much of a dragged node must stay inside the touch area. */
        private const val MIN_VISIBLE_RATIO = 0.25f
    }
}

@Composable
fun MobileGameScreen(viewModel: BaseGameScreenViewModel) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isLandscape = constraints.maxWidth > constraints.maxHeight

        LaunchedEffect(isLandscape) {
            val orientation =
                if (isLandscape) {
                    TouchControllerSettingsManager.Orientation.LANDSCAPE
                } else {
                    TouchControllerSettingsManager.Orientation.PORTRAIT
                }
            viewModel.onScreenOrientationChanged(orientation)
        }

        val controllerConfigState = viewModel.getTouchControllerConfig().collectAsState(null)
        val touchControlsVisibleState = viewModel.isTouchControllerVisible().collectAsState(false)
        val touchControllerSettingsState =
            viewModel
                .getTouchControlsSettings(LocalDensity.current, WindowInsets.displayCutout)
                .collectAsState(null)

        val touchControllerSettings = touchControllerSettingsState.value
        val currentControllerConfig = controllerConfigState.value

        val tiltConfiguration = viewModel.getTiltConfiguration().collectAsState(TiltConfiguration.Disabled)
        val tiltSimulatedStates = viewModel.getSimulatedTiltEvents().collectAsState(InputState())
        val tiltSimulatedControls = remember { derivedStateOf { tiltConfiguration.value.controlIds() } }

        val touchGamePads = currentControllerConfig?.getTouchControllerConfig()
        val leftGamePad = touchGamePads?.leftComposable
        val rightGamePad = touchGamePads?.rightComposable

        val hapticFeedbackMode =
            viewModel
                .getTouchHapticFeedbackMode()
                .collectAsState(HapticFeedbackMode.NONE)

        val padHapticFeedback =
            when (hapticFeedbackMode.value) {
                HapticFeedbackMode.NONE -> HapticFeedbackType.NONE
                HapticFeedbackMode.PRESS -> HapticFeedbackType.PRESS
                HapticFeedbackMode.PRESS_RELEASE -> HapticFeedbackType.PRESS_RELEASE
            }

        val editShown = viewModel.isEditControlShown().collectAsState(false)
        val density = LocalDensity.current
        val editSession =
            remember(density, viewModel) {
                TouchEditSession(viewModel, touchControllerSettingsState, density)
            }
        LaunchedEffect(touchControllerSettings) {
            editSession.onStoredSettingsChanged(touchControllerSettings)
        }
        LaunchedEffect(constraints.maxWidth, constraints.maxHeight) {
            editSession.setScreenSize(
                androidx.compose.ui.geometry.Size(
                    constraints.maxWidth.toFloat(),
                    constraints.maxHeight.toFloat(),
                ),
            )
        }
        LaunchedEffect(editShown.value) {
            if (!editShown.value) {
                editSession.onEditorClosed()
            }
        }

        val isVisible =
            touchControllerSettings != null &&
                currentControllerConfig != null &&
                touchControlsVisibleState.value

        CompositionLocalProvider(
            LocalTouchEditState provides editSession.editState(editShown.value),
        ) {
            PadKit(
                modifier = Modifier.fillMaxSize(),
                onInputEvents = { events ->
                    if (!editShown.value) {
                        viewModel.handleVirtualInputEvent(events)
                    }
                },
                hapticFeedbackType = padHapticFeedback,
                simulatedState = tiltSimulatedStates,
                simulatedControlIds = tiltSimulatedControls,
            ) {
                val localContext = LocalContext.current
                val lifecycle = LocalLifecycleOwner.current

                val fullScreenPosition = remember { mutableStateOf<Rect?>(null) }
                val viewportPosition = remember { mutableStateOf<Rect?>(null) }

                AndroidView(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { fullScreenPosition.value = it.boundsInRoot() },
                    factory = {
                        viewModel.createRetroView(localContext, lifecycle)
                    },
                )

                val fullPos = fullScreenPosition.value
                val viewPos = viewportPosition.value

                LaunchedEffect(fullPos, viewPos) {
                    val gameView = viewModel.retroGameView.retroGameViewFlow()
                    if (fullPos == null || viewPos == null) return@LaunchedEffect
                    val viewport =
                        RectF(
                            (viewPos.left - fullPos.left) / fullPos.width,
                            (viewPos.top - fullPos.top) / fullPos.height,
                            (viewPos.right - fullPos.left) / fullPos.width,
                            (viewPos.bottom - fullPos.top) / fullPos.height,
                        )
                    gameView.viewport = viewport
                }

                ConstraintLayout(
                    modifier = Modifier.fillMaxSize(),
                    constraintSet =
                        GameScreenLayout.buildConstraintSet(
                            isLandscape,
                            currentControllerConfig?.allowTouchOverlay ?: true,
                        ),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .layoutId(GameScreenLayout.CONSTRAINTS_GAME_VIEW)
                                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
                                .onGloballyPositioned { viewportPosition.value = it.boundsInRoot() },
                    )

                    if (isVisible) {
                        CompositionLocalProvider(LocalLemuroidPadTheme provides LemuroidPadTheme()) {
                            if (!isLandscape) {
                                PadContainer(
                                    modifier = Modifier.layoutId(GameScreenLayout.CONSTRAINTS_BOTTOM_CONTAINER),
                                )
                            } else if (!currentControllerConfig.allowTouchOverlay) {
                                PadContainer(
                                    modifier = Modifier.layoutId(GameScreenLayout.CONSTRAINTS_LEFT_CONTAINER),
                                )
                                PadContainer(
                                    modifier = Modifier.layoutId(GameScreenLayout.CONSTRAINTS_RIGHT_CONTAINER),
                                )
                            }

                            leftGamePad?.invoke(
                                this,
                                Modifier.layoutId(GameScreenLayout.CONSTRAINTS_LEFT_PAD),
                                editSession.settings,
                            )
                            rightGamePad?.invoke(
                                this,
                                Modifier.layoutId(GameScreenLayout.CONSTRAINTS_RIGHT_PAD),
                                editSession.settings,
                            )

                            GameScreenRunningCentralMenu(
                                modifier = Modifier.layoutId(GameScreenLayout.CONSTRAINTS_GAME_CONTAINER),
                                controllerConfig = currentControllerConfig,
                                editSession = editSession,
                                editShown = editShown.value,
                                viewModel = viewModel,
                            )
                        }
                    }
                }

                if (isVisible) {
                    CompositionLocalProvider(LocalLemuroidPadTheme provides LemuroidPadTheme()) {
                        LemuroidExtraTouchButtons(
                            settings = editSession.settings,
                            onMoveExtra = { key, dxNorm, dyNorm ->
                                editSession.moveExtra(key, dxNorm, dyNorm)
                            },
                        )
                    }
                }
            }
        }

        val isLoading =
            viewModel.loadingState
                .collectAsState(true)
                .value

        if (isLoading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun PadContainer(modifier: Modifier = Modifier) {
    val theme = LocalLemuroidPadTheme.current
    GlassSurface(
        modifier = modifier,
        cornerRadius = theme.level0CornerRadius,
        fillColor = theme.level0Fill,
        shadowColor = theme.level0Shadow,
        shadowWidth = theme.level0ShadowWidth,
    )
}

@Composable
private fun GameScreenRunningCentralMenu(
    modifier: Modifier = Modifier,
    viewModel: BaseGameScreenViewModel,
    controllerConfig: ControllerConfig,
    editSession: TouchEditSession,
    editShown: Boolean,
) {
    val menuPressed = viewModel.isMenuPressed().collectAsState(false)
    Box(
        modifier = modifier.wrapContentSize(),
        contentAlignment = Alignment.Center,
    ) {
        LemuroidButtonPressFeedback(
            pressed = menuPressed.value,
            animationDurationMillis = MENU_LOADING_ANIMATION_MILLIS,
            icon = R.drawable.button_menu,
        )
        if (editShown) {
            TouchControlsEditorDialog(
                settings = editSession.settings,
                allowRotation = controllerConfig.allowTouchRotation,
                selectedId = editSession.selectedId,
                onSettingsChange = { editSession.commit(it) },
                onResetAll = { editSession.resetAll() },
                onDone = { viewModel.showEditControls(false) },
            )
        }
    }
}
