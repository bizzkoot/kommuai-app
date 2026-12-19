package com.kommu.companion

import android.app.Application
import com.kommu.companion.ble.Ka2BleManager
import com.kommu.companion.ble.Ka2Repository
import com.kommu.companion.logs.DriveLogStore
import com.kommu.companion.nav.NavCoordinator
import org.maplibre.android.MapLibre

class KommuCompanionApp : Application() {

    lateinit var bleManager: Ka2BleManager
        private set

    lateinit var ka2Repository: Ka2Repository
        private set

    lateinit var navCoordinator: NavCoordinator
        private set

    lateinit var driveLogStore: DriveLogStore
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        bleManager = Ka2BleManager(this)
        ka2Repository = Ka2Repository(bleManager)
        navCoordinator = NavCoordinator(this, ka2Repository)
        driveLogStore = DriveLogStore(this, ka2Repository)
    }
}
