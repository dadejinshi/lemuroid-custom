package com.swordfish.lemuroid.app.mobile.feature.game

import android.os.Bundle
import androidx.compose.runtime.Composable
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.gamemenu.GameMenuActivity
import com.swordfish.lemuroid.app.mobile.feature.settings.ScreenOrientation
import com.swordfish.lemuroid.app.shared.game.BaseGameActivity
import com.swordfish.lemuroid.app.shared.game.BaseGameScreenViewModel
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper

class GameActivity : BaseGameActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Applied before super.onCreate so the window opens with the right orientation and the
        // user does not see a rotation flash. It does not depend on injected fields yet.
        applyRequestedOrientation()
        super.onCreate(savedInstanceState)
    }

    private fun applyRequestedOrientation() {
        val preferences = SharedPreferencesHelper.getSharedPreferences(applicationContext)
        val value =
            preferences.getString(
                getString(R.string.pref_key_screen_orientation),
                ScreenOrientation.SENSOR,
            )
        requestedOrientation = ScreenOrientation.toRequestedOrientation(value)
    }

    @Composable
    override fun GameScreen(viewModel: BaseGameScreenViewModel) {
        MobileGameScreen(viewModel)
    }

    override fun getDialogClass() = GameMenuActivity::class.java
}
