package com.galgame.portalvr

import android.content.Context
import android.content.ContextWrapper
import java.util.UUID
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.content.GazeTurnSettings
import com.galgame.portalvr.content.GazeTurnSettingsStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GazeTurnSettingsStoreTest {
    @Test fun switchAndDwellRestoreInANewStoreAndMigrateOldStart() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "test_gaze_turn_" + UUID.randomUUID()
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int) =
                target.getSharedPreferences(prefsName, mode)
        }
        val prefs = target.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        try {
            assertEquals(GazeTurnSettings.of(), GazeTurnSettingsStore(context).load())
            prefs.edit().putInt("start_ms", 850).putInt("end_ms", 250).commit()
            assertEquals(GazeTurnSettings.of(false, 850), GazeTurnSettingsStore(context).load())
            assertFalse(prefs.contains("start_ms"))
            assertFalse(prefs.contains("end_ms"))
            val updated = GazeTurnSettings.of(true, 700)
            assertTrue(GazeTurnSettingsStore(context).save(updated))
            assertEquals(updated, GazeTurnSettingsStore(context).load())
            assertTrue(GazeTurnSettingsStore(context).save(GazeTurnSettings.of(false, 700)))
            assertEquals(GazeTurnSettings.of(false, 700), GazeTurnSettingsStore(context).load())
            prefs.edit().putInt(GazeTurnSettings.DWELL_KEY, 9999).commit()
            assertEquals(GazeTurnSettings.of(false, 1500), GazeTurnSettingsStore(context).load())
        } finally {
            target.deleteSharedPreferences(prefsName)
        }
    }
}