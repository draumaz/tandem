package xyz.draumaz.tandem

import android.content.Context
import android.net.TetheringInterface
import android.net.TetheringManager
import android.net.wifi.WifiManager
import android.net.wifi.WifiConfiguration
import android.net.wifi.SoftApConfiguration
import android.os.Binder
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs under the Shizuku shell UID. Credentials stay in memory and never enter shell commands. */
@Suppress("DEPRECATION")
class RadioService : IRadio.Stub() {
    private val shell by lazy {
        val thread = Class.forName("android.app.ActivityThread")
        val instance = thread.getMethod("currentActivityThread").invoke(null)
        val system = thread.getMethod("getSystemContext").invoke(instance) as Context
        // The system context defaults to "android", which is not the calling shell UID.
        val base = system.createPackageContext("com.android.shell", 0)
        val attributed = object : android.content.ContextWrapper(base) {
            override fun getOpPackageName() = "com.android.shell"
            override fun getPackageName() = "com.android.shell"
            override fun getApplicationContext(): Context = this
            override fun getAttributionSource() = android.content.AttributionSource.Builder(android.os.Process.myUid())
                .setPackageName(packageName).build()
        }
        base.javaClass.getDeclaredMethod("setOuterContext", Context::class.java).apply {
            isAccessible = true
        }.invoke(base, attributed)
        attributed
    }
    private val wifi by lazy { shell.getSystemService(WifiManager::class.java)!! }
    private val tether by lazy {
        // The registry caches a manager under the system context in app_process.
        // Construct an isolated manager attributed to com.android.shell instead.
        val lookup = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
        val connector = java.util.function.Supplier { lookup.invoke(null, "tethering") as android.os.IBinder }
        TetheringManager::class.java.getConstructor(Context::class.java, java.util.function.Supplier::class.java)
            .newInstance(shell, connector)
    }
    private val worker = Executors.newSingleThreadExecutor()
    private val initial = CountDownLatch(1)
    private val sessions = Sessions()
    private val observer = object : TetheringManager.TetheringEventCallback {
        override fun onTetheredInterfacesChanged(interfaces: Set<TetheringInterface>) {
            sessions.observe(interfaces.any { it.type == TetheringManager.TETHERING_WIFI })
            initial.countDown()
        }
    }
    private val watching by lazy { tether.registerTetheringEventCallback(worker, observer) }
    private val request by lazy {
        TetheringManager.TetheringRequest.Builder(TetheringManager.TETHERING_WIFI).build()
    }

    override fun destroy(): Unit = exitProcess(0)

    // Do not propagate the unprivileged caller identity into nested system calls.
    private inline fun privileged(block: () -> String): String {
        val identity = Binder.clearCallingIdentity()
        return try {
            block()
        } catch (e: Exception) {
            "ERROR " + (e.cause ?: e).javaClass.simpleName
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun await(ms: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + ms
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) return false
            Thread.sleep(200)
        }
        return true
    }

    @Synchronized
    override fun hotspot(command: String, session: String) = privileged {
        watching
        if (!initial.await(5, TimeUnit.SECONDS)) return@privileged "ERROR No tethering status"
        when (command) {
            "START" -> {
                if (sessions.active) return@privileged sessions.status()
                val result = CompletableFuture<Int>()
                tether.startTethering(request, worker, object : TetheringManager.StartTetheringCallback {
                    override fun onTetheringStarted() { result.complete(0) }
                    override fun onTetheringFailed(error: Int) { result.complete(error) }
                })
                val code = result.get(12, TimeUnit.SECONDS)
                if (code != 0) return@privileged "ERROR Tethering denied ($code)"
                if (!await(10000) { sessions.active }) return@privileged "ERROR Hotspot did not start"
                sessions.claim(UUID.randomUUID().toString())
            }
            "STOP" -> {
                if (!sessions.canStop(session)) return@privileged sessions.status()
                val result = CompletableFuture<Int>()
                tether.stopTethering(request, worker, object : TetheringManager.StopTetheringCallback {
                    override fun onStopTetheringSucceeded() { result.complete(0) }
                    override fun onStopTetheringFailed(error: Int) { result.complete(error) }
                })
                val code = result.get(8, TimeUnit.SECONDS)
                if (code != 0) return@privileged "ERROR Stop denied ($code)"
                if (!await(6000) { !sessions.active }) return@privileged "ERROR Hotspot still active"
            }
            "STATUS" -> Unit
            else -> return@privileged "ERROR Unknown operation"
        }
        sessions.status()
    }

    override fun bluetoothAddress() = privileged {
        // Settings provider attribution can differ in a Shizuku process. Use the
        // Android settings client with a fixed argument list and no shell parser.
        val query = ProcessBuilder("/system/bin/settings", "get", "secure", "bluetooth_address").start()
        try {
            check(query.waitFor(4, TimeUnit.SECONDS) && query.exitValue() == 0)
            query.inputStream.bufferedReader().use { it.readLine().orEmpty().trim().uppercase() }
        } finally { query.destroy() }
    }

    override fun hotspotProfile() = privileged {
        val ap = WifiManager::class.java.getMethod("getSoftApConfiguration").invoke(wifi) as SoftApConfiguration
        val sae = when (ap.securityType) {
            SoftApConfiguration.SECURITY_TYPE_WPA2_PSK -> false
            SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION -> wifi.isWpa3SaeSupported
            SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> true
            else -> return@privileged "ERROR Set a WPA2 or WPA3 hotspot password"
        }
        Profile(requireNotNull(ap.ssid), requireNotNull(ap.passphrase), sae, ap.isHiddenSsid).encode()
    }

    @Synchronized
    override fun saveProfile(profile: String) = privileged {
        val p = Profile.decode(profile)
        if (p.sae && !wifi.isWpa3SaeSupported) return@privileged "ERROR Choose WPA2 on the sharing phone"
        if (!wifi.isWifiEnabled && (!wifi.setWifiEnabled(true) || !await(8000) { wifi.isWifiEnabled }))
            return@privileged "ERROR Turn on Wi-Fi and retry"
        val config = WifiConfiguration().apply {
            SSID = "\"" + p.ssid + "\""
            preSharedKey = "\"" + p.password + "\""
            hiddenSSID = p.hidden
            setSecurityParams(if (p.sae) WifiConfiguration.SECURITY_TYPE_SAE else WifiConfiguration.SECURITY_TYPE_PSK)
        }
        val id = wifi.addNetwork(config)
        if (id < 0) return@privileged "ERROR Android declined to save the network"
        wifi.enableNetwork(id, false)
        "SAVED"
    }

    override fun currentSsid() = privileged {
        val info = wifi.connectionInfo
        if (info.networkId < 0 || info.ssid == "<unknown ssid>") "" else info.ssid.removeSurrounding("\"")
    }

    // This method runs exclusively in the privileged shell process. The UI never reads scan data.
    @android.annotation.SuppressLint("MissingPermission")
    @Synchronized
    override fun join(ssid: String) = privileged {
        if (ssid.isBlank()) return@privileged "ERROR Choose a saved network"
        if (!wifi.isWifiEnabled) {
            if (!wifi.setWifiEnabled(true) || !await(8000) { wifi.isWifiEnabled }) {
                return@privileged "ERROR Turn on Wi-Fi"
            }
        }
        if (currentSsid() == ssid) return@privileged "JOINED"
        val saved = wifi.configuredNetworks.filter { it.SSID?.removeSurrounding("\"") == ssid }.distinctBy { it.networkId }
        if (saved.size != 1) return@privileged "ERROR Save one matching hotspot network in Wi-Fi settings"
        val id = saved.single().networkId
        repeat(2) {
            wifi.startScan()
            if (!wifi.enableNetwork(id, true)) return@privileged "ERROR Wi-Fi connection denied"
            if (await(10000) { currentSsid() == ssid }) return@privileged "JOINED"
        }
        "ERROR Check the saved Wi-Fi password and hotspot range"
    }
}
