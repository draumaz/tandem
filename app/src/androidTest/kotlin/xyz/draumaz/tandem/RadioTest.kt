package xyz.draumaz.tandem

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadioTest {
    /** Never change radio state in the default test suite or on a physical device. */
    @Test fun shizukuCycle() {
        assumeTrue(Build.HARDWARE.startsWith("ranchu") || Build.MODEL.contains("sdk_gphone"))
        assumeTrue(InstrumentationRegistry.getArguments().getString("cycle") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PairApp
        val radio = runBlocking { app.controls() }
        assertEquals("OFF", radio.hotspot("STATUS", ""))
        val started = radio.hotspot("START", "")
        assertTrue(started, started.startsWith("OWNED "))
        val token = started.substringAfter(' ')
        try {
            assertEquals(started, radio.hotspot("START", ""))
            assertEquals(started, radio.hotspot("STOP", "invalid"))
        } finally {
            assertEquals("OFF", radio.hotspot("STOP", token))
        }
        assertEquals("JOINED", radio.join("AndroidWifi"))
        assertEquals("AndroidWifi", radio.currentSsid())
    }
}
