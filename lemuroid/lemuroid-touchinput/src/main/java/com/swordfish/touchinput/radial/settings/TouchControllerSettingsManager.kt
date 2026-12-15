package com.swordfish.touchinput.radial.settings

import android.content.SharedPreferences
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.max
import androidx.core.content.edit
import com.swordfish.lemuroid.common.compose.pxToDp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber

class TouchControllerSettingsManager(private val sharedPreferences: SharedPreferences) {
    enum class Orientation {
        PORTRAIT,
        LANDSCAPE,
    }

    /** Per control offset in dp. Applied on top of the default layout position. */
    @Serializable
    data class KeyOffset(
        val x: Float = 0f,
        val y: Float = 0f,
    )

    /**
     * A button added by the user on top of the default layout. [x] and [y] are normalized
     * coordinates (0..1) of the button center relative to the whole touch controller area.
     */
    @Serializable
    data class ExtraButton(
        val key: Int = 0,
        val x: Float = DEFAULT_EXTRA_X,
        val y: Float = DEFAULT_EXTRA_Y,
    )

    /**
     * All the persisted settings of a single controller. Every field added after the first
     * release has a default value, so configurations written by older versions keep decoding
     * correctly.
     */
    @Serializable
    data class Settings(
        val scale: Float = DEFAULT_SCALE,
        val rotation: Float = DEFAULT_ROTATION,
        val marginX: Float = DEFAULT_MARGIN_X,
        val marginY: Float = DEFAULT_MARGIN_Y,
        val offsets: Map<String, KeyOffset> = emptyMap(),
        val extraButtons: List<ExtraButton> = emptyList(),
        val turboKeys: Set<Int> = emptySet(),
    )

    private fun computeInsetsPaddings(
        density: Density,
        insets: WindowInsets,
    ): PaddingValues {
        val result =
            PaddingValues(
                insets.getLeft(density, layoutDirection = LayoutDirection.Ltr).pxToDp(density),
                insets.getTop(density).pxToDp(density),
                insets.getRight(density, layoutDirection = LayoutDirection.Ltr).pxToDp(density),
                insets.getBottom(density).pxToDp(density),
            )
        return result
    }

    private val cachedSettings = mutableMapOf<String, MutableStateFlow<Settings?>>()

    /**
     * Reads the persisted settings of a single controller. Missing fields fall back to their
     * defaults and corrupted payloads fall back to null instead of crashing, so configurations
     * written by older (or newer) versions never break the game.
     */
    private fun loadStoredSettings(settingsKey: String): Settings? {
        val raw = sharedPreferences.getString(settingsKey, null) ?: return null
        return runCatching {
            settingsJson.decodeFromString(Settings.serializer(), raw)
        }.getOrNull()
    }

    private fun getOrCreateCachedSettings(settingsKey: String): MutableStateFlow<Settings?> {
        return cachedSettings.getOrPut(settingsKey) {
            MutableStateFlow(loadStoredSettings(settingsKey))
        }
    }

    /**
     * Emits the stored settings of a controller without requiring any layout information. Used
     * by consumers that only care about persisted values (e.g. the turbo keys).
     */
    fun observeStoredSettings(
        touchControllerID: TouchControllerID,
        orientation: Orientation,
    ): Flow<Settings> {
        val settingsKey = getPreferenceString(touchControllerID, orientation)
        return getOrCreateCachedSettings(settingsKey).map { it ?: Settings() }
    }

    fun observeSettings(
        touchControllerID: TouchControllerID,
        orientation: Orientation,
        density: Density,
        insets: WindowInsets,
    ): Flow<Settings> {
        val paddings = computeInsetsPaddings(density, insets)
        val horizontalPadding =
            max(
                paddings.calculateLeftPadding(LayoutDirection.Ltr),
                paddings.calculateRightPadding(LayoutDirection.Ltr),
            )
        val verticalPadding = paddings.calculateBottomPadding()
        val defaultSettings =
            Settings(
                scale = DEFAULT_SCALE,
                rotation = DEFAULT_ROTATION,
                marginX = horizontalPadding.value / MAX_MARGINS,
                marginY = verticalPadding.value / MAX_MARGINS,
            )
        val settingsKey = getPreferenceString(touchControllerID, orientation)
        val cachedStateFlow = getOrCreateCachedSettings(settingsKey)
        return cachedStateFlow.map { it ?: defaultSettings }
    }

    suspend fun storeSettings(
        touchControllerID: TouchControllerID,
        orientation: Orientation,
        settings: Settings,
    ) {
        Timber.d("Updating touch settings for $touchControllerID at $orientation to $settings")
        updateCachedSettings(touchControllerID, orientation, settings)
        withContext(Dispatchers.IO) {
            sharedPreferences.edit {
                putString(
                    getPreferenceString(touchControllerID, orientation),
                    settingsJson.encodeToString(Settings.serializer(), settings),
                )
            }
        }
    }

    private fun updateCachedSettings(
        touchControllerID: TouchControllerID,
        orientation: Orientation,
        settings: Settings?,
    ) {
        val cacheKey = getPreferenceString(touchControllerID, orientation)
        val cacheFlow = cachedSettings.getOrPut(cacheKey) { MutableStateFlow(settings) }
        cacheFlow.value = settings
    }

    suspend fun resetSettings(
        touchControllerID: TouchControllerID,
        orientation: Orientation,
    ) {
        updateCachedSettings(touchControllerID, orientation, null)
        withContext(Dispatchers.IO) {
            sharedPreferences.edit {
                remove(getPreferenceString(touchControllerID, orientation))
            }
        }
    }

    companion object {
        const val DEFAULT_SCALE = 0.5f
        const val DEFAULT_ROTATION = 0.0f
        const val DEFAULT_MARGIN_X = 0.0f
        const val DEFAULT_MARGIN_Y = 0.0f

        const val MAX_ROTATION = 45f
        const val MIN_SCALE = 0.75f
        const val MAX_SCALE = 1.5f

        const val MAX_MARGINS = 96f

        /** Default normalized position of a newly added button. */
        const val DEFAULT_EXTRA_X = 0.5f
        const val DEFAULT_EXTRA_Y = 0.88f

        private val settingsJson =
            Json {
                // Tolerate fields written by other versions of the app.
                ignoreUnknownKeys = true
            }
    }

    private fun getPreferenceString(
        controllerID: TouchControllerID,
        orientation: Orientation,
    ): String {
        return "touch_controller_settings_${controllerID}_${orientation.ordinal}"
    }
}
