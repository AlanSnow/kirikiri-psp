package com.galgame.portalvr.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.galgame.portalvr.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        when (getProcessName()) {
            packageName -> launch(::mainApp)
            "$packageName:classic" -> launch(::classicWindow)
        }
    }
}
