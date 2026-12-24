package com.kommu.companion.auto

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import com.kommu.companion.KommuCompanionApp

/**
 * Phase 5: StarPort-lite Android Auto entry point.
 *
 * Exposes a navigation template backed by the app-wide [KommuCompanionApp]
 * singletons (`navCoordinator` and `ka2Repository`) so navigation and BLE
 * telemetry stay alive even when `MainActivity` is closed.
 */
class KommuCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        val app = application as KommuCompanionApp
        return KommuCarSession(
            navCoordinator = app.navCoordinator,
            ka2Repository = app.ka2Repository,
        )
    }
}
