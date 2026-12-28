package xyz.draumaz.tandem

import android.app.*
import android.bluetooth.*
import android.content.*
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val channelId = UUID.fromString("9628b540-6563-4603-a9b3-c50f67bd7fa0")

private fun Closeable.closeQuietly() {
    try { close() } catch (_: IOException) {}
}

fun Context.openApp() = PendingIntent.getActivity(this, 0,
    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    PendingIntent.FLAG_IMMUTABLE)

fun Context.internet(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

class LinkService : Service() {
    private val app get() = application as PairApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var active: BluetoothSocket? = null
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel("pair", "Tandem", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(text: String, host: Boolean): Notification {
        val builder = Notification.Builder(this, "pair")
            .setSmallIcon(R.drawable.ic_pair).setContentTitle("Tandem")
            .setContentText(text).setContentIntent(openApp()).setOnlyAlertOnce(true).setOngoing(true)
        if (host) {
            val pause = PendingIntent.getService(this, 1, Intent(this, LinkService::class.java)
                .setAction("pause"), PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, "Pause", pause).build())
        }
        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: "listen"
        if (action == "pause") {
            pause()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_STICKY
        val host = action == "listen"
        startForeground(7, notification(if (host) "Starting listener" else "Contacting hotspot", host))
        job = scope.launch {
            try {
                val s = loadSetup() ?: return@launch
                if (host && s.host && s.listening) listen(s)
                else if (!host && !s.host) connect(s, action)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.state.value = State(Phase.ERROR, e.message ?: "Connection failed")
            } finally {
                if (isActive) stopSelf()
            }
        }
        return if (host) START_STICKY else START_NOT_STICKY
    }

    private fun pause() {
        job?.cancel()
        server?.closeQuietly()
        active?.closeQuietly()
        app.scope.launch {
            loadSetup()?.let { save(it.copy(listening = false)) }
            app.state.value = State(Phase.PAUSED)
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        server?.closeQuietly()
        active?.closeQuietly()
        super.onDestroy()
    }

    // Cancelling a coroutine alone cannot unblock a Bluetooth socket read.
    private suspend fun <T> timed(socket: BluetoothSocket, block: suspend () -> T): T {
        active = socket
        val timer = scope.launch {
            delay(42000)
            socket.closeQuietly()
        }
        try {
            return socket.use { block() }
        } finally {
            timer.cancel()
            active = null
        }
    }

    private suspend fun listen(s: Setup) = coroutineScope {
        val protocol = Protocol(PairKey.get())
        launch {
            combine(app.access, app.state) { access, state ->
                when {
                    access != Access.READY -> "Open to restore Shizuku access"
                    state.phase == Phase.LISTENING -> "Listening for " + s.name
                    else -> state.note.ifBlank { state.phase.label }
                }
            }.distinctUntilChanged().collect { notifications.notify(7, notification(it, true)) }
        }
        while (isActive) {
            try {
                if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    error("Allow Nearby devices")
                val adapter = app.bluetooth ?: error("Bluetooth unavailable")
                val listener = adapter.listenUsingRfcommWithServiceRecord("Tandem", channelId)
                server = listener
                app.state.value = State(Phase.LISTENING)
                listener.use {
                    while (isActive) {
                        val socket = listener.accept()
                        if (socket.remoteDevice.address != s.address ||
                            socket.remoteDevice.bondState != BluetoothDevice.BOND_BONDED) {
                            socket.closeQuietly()
                            continue
                        }
                        try {
                            timed(socket) {
                                protocol.serve(DataInputStream(socket.inputStream), DataOutputStream(socket.outputStream)) { command ->
                                    val radio = app.radio.value ?: return@serve "ERROR Restore Shizuku on the host"
                                    val result = radio.hotspot(command.substringBefore(' '), command.substringAfter(' ', ""))
                                    app.state.value = when {
                                        result.startsWith("ERROR ") -> State(Phase.ERROR, result.drop(6))
                                        result == "OFF" -> State(Phase.LISTENING)
                                        else -> State(Phase.SHARING, "Sharing with " + s.name)
                                    }
                                    result
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            app.state.value = State(Phase.LISTENING, "Request failed. Check the pairing code.")
                        }
                    }
                }
            } catch (_: IOException) {
                app.state.value = State(Phase.ERROR, "Waiting for Bluetooth")
                delay(5000)
            } finally { server = null }
        }
    }

    private suspend fun exchange(s: Setup, command: String): String {
        if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            error("Allow Nearby devices")
        val remote = app.bluetooth!!.getRemoteDevice(s.address)
        check(remote.bondState == BluetoothDevice.BOND_BONDED) { "Pair both devices in Bluetooth settings" }
        val protocol = Protocol(PairKey.get())
        val request = pairingCode() + " " + command
        repeat(2) { attempt ->
            try {
                val socket = remote.createRfcommSocketToServiceRecord(channelId)
                return timed(socket) {
                    socket.connect()
                    protocol.call(DataInputStream(socket.inputStream), DataOutputStream(socket.outputStream), request)
                }
            } catch (_: IOException) {
                if (attempt == 1) error("Check Bluetooth, the host listener and the pairing code")
                delay(800)
            }
        }
        error("Host out of range")
    }

    private suspend fun connect(s: Setup, action: String) {
        app.state.value = State(Phase.CALLING, s.name)
        val radio = app.controls()
        val stop = action == "toggle" && s.session.isNotBlank() && radio.currentSsid() == s.ssid
        if (stop) app.state.value = State(Phase.STOPPING)
        val command = when {
            action == "test" -> "STATUS"
            stop -> "STOP " + s.session
            else -> "START"
        }
        val result = exchange(s, command)
        check(!result.startsWith("ERROR ")) { result.removePrefix("ERROR ") }
        if (action == "test") {
            app.state.value = State(Phase.READY, "Bluetooth and host controls verified")
            return
        }
        val token = if (result.startsWith("OWNED ")) result.drop(6) else ""
        save(s.copy(session = token))
        if (stop) {
            app.state.value = State(Phase.READY, if (result == "OFF") "Hotspot stopped" else "Another session is active")
            return
        }
        check(result == "EXTERNAL" || token.isNotEmpty()) { "Hotspot unavailable" }
        app.state.value = State(Phase.JOINING, s.ssid)
        val joined = radio.join(s.ssid)
        check(joined == "JOINED") { joined.removePrefix("ERROR ") }
        withTimeoutOrNull(12000) {
            while (!internet()) delay(400)
        }
        check(radio.currentSsid() == s.ssid) { "Wi-Fi disconnected" }
        app.state.value = connectionState(s.copy(session = token), internet())
    }
}

fun connectionState(s: Setup, online: Boolean) = State(
    if (online) Phase.CONNECTED else Phase.LOCAL,
    when {
        !online -> "Joined " + s.ssid + " · Internet unverified"
        s.session.isEmpty() -> s.ssid + " · Started outside Tandem"
        else -> s.ssid
    }
)
