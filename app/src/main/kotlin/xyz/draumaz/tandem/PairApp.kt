package xyz.draumaz.tandem

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.IBinder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import rikka.shizuku.Shizuku

enum class Access { START, GRANT, BINDING, READY, FAILED }
enum class Phase(val label: String) {
    READY("Ready"), LISTENING("Listening"), CALLING("Connecting"), JOINING("Joining Wi-Fi"),
    CONNECTED("Connected"), STOPPING("Stopping"), ERROR("Needs attention"), SHARING("Sharing"),
    PAUSED("Paused"), LOCAL("No internet")
}
data class State(val phase: Phase = Phase.READY, val note: String = "") {
    val busy get() = phase in listOf(Phase.CALLING, Phase.JOINING, Phase.STOPPING)
    val joined get() = phase == Phase.CONNECTED || phase == Phase.LOCAL
}

class PairApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val state = MutableStateFlow(State())
    val access = MutableStateFlow(Access.START)
    val radio = MutableStateFlow<IRadio?>(null)
    val bluetooth get() = getSystemService(BluetoothManager::class.java)?.adapter
    fun allowed() = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PERMISSION_GRANTED
    fun enabled() = allowed() && bluetooth?.isEnabled == true

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(this, RadioService::class.java))
            .daemon(false).processNameSuffix("radio").tag(packageName).version(BuildConfig.VERSION_CODE)
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            radio.value = IRadio.Stub.asInterface(binder)
            access.value = Access.READY
        }
        override fun onServiceDisconnected(name: ComponentName) {
            radio.value = null
            access.value = Access.FAILED
        }
    }
    override fun onCreate() {
        super.onCreate()
        Shizuku.addBinderReceivedListenerSticky { scope.launch { refresh() } }
        Shizuku.addBinderDeadListener {
            scope.launch { radio.value = null; access.value = Access.START }
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> scope.launch { refresh() } }
    }

    fun refresh() {
        try {
            when {
                !Shizuku.pingBinder() -> {
                    radio.value = null
                    access.value = Access.START
                }
                Shizuku.checkSelfPermission() != PERMISSION_GRANTED -> {
                    radio.value = null
                    access.value = Access.GRANT
                }
                radio.value?.asBinder()?.pingBinder() == true -> access.value = Access.READY
                access.value != Access.BINDING -> {
                    access.value = Access.BINDING
                    Shizuku.bindUserService(args, connection)
                    scope.launch {
                        delay(10000)
                        if (access.value == Access.BINDING) access.value = Access.FAILED
                    }
                }
            }
        } catch (_: Exception) { access.value = Access.FAILED }
    }

    suspend fun controls(): IRadio {
        withContext(Dispatchers.Main) { refresh() }
        return withTimeoutOrNull(11000) { radio.filterNotNull().first() }
            ?: error("Start Shizuku and grant Tandem access")
    }

    fun runLink(action: String) {
        if (!allowed() || (action != "listen" && !enabled())) {
            state.value = State(Phase.ERROR, "Allow Nearby devices and turn on Bluetooth")
            return
        }
        try {
            startForegroundService(Intent(this, LinkService::class.java).setAction(action))
        } catch (_: SecurityException) {
            state.value = State(Phase.ERROR, "Restore Nearby devices permission")
        } catch (_: IllegalStateException) {
            state.value = State(Phase.ERROR, "Open Tandem to resume")
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext as PairApp
        app.scope.launch {
            try {
                if (app.loadSetup()?.listening == true) app.runLink("listen")
            } finally { pending.finish() }
        }
    }
}
