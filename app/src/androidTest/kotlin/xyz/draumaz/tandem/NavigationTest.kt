package xyz.draumaz.tandem

import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.BackEventCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun AccessibilityNodeInfo.lookup(label: String): AccessibilityNodeInfo? {
        if (isVisibleToUser && text?.toString() == label) return this
        for (i in 0 until childCount) getChild(i)?.lookup(label)?.let { return it }
        return null
    }

    private fun find(label: String): AccessibilityNodeInfo {
        val until = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < until) {
            val match = instrumentation.uiAutomation.rootInActiveWindow?.lookup(label)
            if (match != null) return match
            SystemClock.sleep(80)
        }
        error("Missing $label")
    }

    private fun tap(label: String) {
        var node = find(label)
        while (!node.isClickable) node = checkNotNull(node.parent)
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        SystemClock.sleep(600)
    }

    @Test fun manualSwipeRollbackAndCommit() {
        assumeTrue(Build.HARDWARE.startsWith("ranchu"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun secure(expected: Boolean) {
                scenario.onActivity {
                    assertEquals(expected, it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
            }
            fun swipe(edge: Int, commit: Boolean) {
                scenario.onActivity {
                    it.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, edge))
                }
                SystemClock.sleep(80)
                scenario.onActivity {
                    it.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(300f, 100f, 0.65f, edge))
                }
                SystemClock.sleep(160)
                secure(true)
                scenario.onActivity {
                    if (commit) it.onBackPressedDispatcher.onBackPressed()
                    else it.onBackPressedDispatcher.dispatchOnBackCancelled()
                }
                SystemClock.sleep(650)
            }
            find("Choose this device’s role")
            secure(false)
            tap("Connect")
            tap("Pair manually")
            find("Manual pairing")
            secure(true)
            swipe(BackEventCompat.EDGE_LEFT, false)
            find("Manual pairing")
            swipe(BackEventCompat.EDGE_RIGHT, true)
            find("Scan QR code")
            secure(true)
            swipe(BackEventCompat.EDGE_LEFT, true)
            find("Choose this device’s role")
            secure(false)
        }
    }
}
