package com.kommu.companion.auto

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session
import com.kommu.companion.ble.Ka2Repository
import com.kommu.companion.nav.NavCoordinator

/**
 * Android Auto session hosting [KommuNavScreen].
 */
class KommuCarSession(
    private val navCoordinator: NavCoordinator,
    private val ka2Repository: Ka2Repository,
) : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        return KommuNavScreen(
            carContext = carContext,
            navCoordinator = navCoordinator,
            ka2Repository = ka2Repository,
        )
    }
}
