package xyz.draumaz.tandem

import android.Manifest
import androidx.core.net.toUri
import android.app.StatusBarManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.drawable.Icon as AndroidIcon
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.platform.LocalView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.*
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private var securePages = 0
    private val app get() = application as PairApp
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PairTheme { Root() } }
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun addTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, PairTile::class.java), "Tandem",
            AndroidIcon.createWithResource(this, R.drawable.ic_pair), mainExecutor
        ) {
            message(when (it) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Tile added"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Tile already added"
                else -> "Add Tandem from Quick Settings → Edit"
            })
        }
    }

    @Composable
    private fun Root() {
        val prefs by store.data.collectAsStateWithLifecycle(null)
        val config = prefs?.setup()
        val access by app.access.collectAsStateWithLifecycle()
        val state by app.state.collectAsStateWithLifecycle()
        val nav = rememberNavController()
        var refresh by remember { mutableIntStateOf(0) }
        val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
        LifecycleResumeEffect(Unit) {
            refresh++
            app.refresh()
            onPauseOrDispose { }
        }
        val bluetooth = remember(refresh) { app.enabled() }
        val notify = remember(refresh) { checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }
        val scope = rememberCoroutineScope()
        LaunchedEffect(access, config?.address, refresh, config?.listening) {
            if (config?.listening == true && bluetooth) app.runLink("listen")
            if (access == Access.READY && config != null) {
                lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    while (isActive) {
                        app.refreshStatus()
                        delay(5000)
                    }
                }
            }
        }
        if (prefs == null) return
        val view = LocalView.current
        // Background polls and requests from the paired phone should be silent.
        var previous by remember { mutableStateOf(state) }
        LaunchedEffect(state.phase) {
            connectionFeedback(previous, state, config?.host == false)?.let(view::pulse)
            previous = state
        }
        val saved = config
        TandemNavigation(nav) { screen ->
            // During a pop the outgoing screen keeps its data until its animation finishes.
            val settings = screen == Screen.SETTINGS
            val config = when {
                screen.pairing -> null
                settings -> remember { saved } ?: return@TandemNavigation
                else -> saved
            }
            val initial = screen == Screen.HOME && config == null
            fun open(target: Screen) {
                if (nav.currentDestination?.route == screen.name) {
                    nav.navigate(target.name) { launchSingleTop = true }
                }
            }
            Panes(this, top = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (screen != Screen.HOME) {
                        IconButton(onClick = tactile { onBackPressedDispatcher.onBackPressed() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    }
                    Text(if (settings) "Settings" else "Tandem", Modifier.weight(1f),
                        fontSize = 35.sp, lineHeight = 39.sp, fontWeight = FontWeight(850))
                    if (config != null && !settings) {
                        FilledTonalIconButton(onClick = tactile { open(Screen.SETTINGS) }) { Icon(Icons.Rounded.Settings, "Settings") }
                    }
                }
                when {
                    initial -> Hero("One tap to share", "Connect to your other phone’s hotspot from Quick Settings, even when this device is offline.")
                    config == null -> Hero(if (screen.manual) "Manual pairing" else if (screen.host) "Share internet" else "Connect",
                        if (screen.manual) "Pair in Android Bluetooth settings, then choose the other phone below."
                        else if (screen.host) "Show a QR code to the other device. You’ll approve it before sharing your hotspot settings."
                        else "Scan the QR code on the sharing phone to pair over Bluetooth and save its Wi-Fi network.")
                    settings -> Hero(config.name, if (config.host) "This phone shares its hotspot" else "Saved Wi-Fi · " + config.ssid)
                    else -> {
                        val canStop = state.joined && config.session.isNotBlank()
                        val title = if (access != Access.READY || !bluetooth) "Check setup" else state.phase.label
                        Hero(title, state.note.ifBlank {
                            if (config.host) "Allow " + config.name + " to request your hotspot."
                            else config.name + " · " + config.ssid
                        }, state.busy, state.joined || state.phase == Phase.SHARING) {
                            if (config.host) {
                                Primary(if (config.listening) "Pause listening" else "Start listening", bluetooth || config.listening,
                                    if (config.listening) Feedback.OFF else Feedback.ON) {
                                    if (config.listening) {
                                        stopService(Intent(this@MainActivity, LinkService::class.java))
                                        scope.launch { save(config.copy(listening = false)); app.state.value = State(Phase.PAUSED) }
                                    } else scope.launch { save(config.copy(listening = true)); app.runLink("listen") }
                                }
                            } else {
                                Primary(if (canStop) "Stop hotspot" else if (state.joined) "Check connection" else "Connect",
                                    !state.busy && bluetooth && access == Access.READY,
                                    if (canStop) Feedback.OFF else if (state.joined) Feedback.TAP else Feedback.ON) {
                                    if (state.joined && !canStop) scope.launch { app.refreshStatus() }
                                    else app.runLink("toggle")
                                }
                            }
                        }
                    }
                }
            }, bottom = {
                if (initial) {
                    Text("Choose this device’s role", fontSize = 19.sp, fontWeight = FontWeight(650))
                    Group {
                        Entry(Icons.Rounded.WifiTethering, "Share", "Use this phone’s mobile data") { open(Screen.SHARE) }
                        Entry(Icons.Rounded.Devices, "Connect", "Request the other phone’s hotspot") { open(Screen.CONNECT) }
                    }
                    Text("Bluetooth handles the request. Wi-Fi carries your internet traffic.",
                        Modifier.padding(horizontal = 10.dp), color = colors.onSurfaceVariant)
                } else {
                    androidx.compose.animation.AnimatedVisibility(visible = config == null || settings || !bluetooth || access != Access.READY || !notify) {
                        Group {
                            Entry(Icons.Rounded.Bluetooth, "Nearby devices",
                                if (bluetooth) "Bluetooth is on" else "Allow access and turn on Bluetooth", bluetooth) {
                                if (!app.allowed() && shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
                                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
                                else if (!app.allowed()) permissions.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS))
                                else startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                            }
                            Entry(Icons.Rounded.AdminPanelSettings, "Shizuku", when (access) {
                                Access.READY -> "Radio controls ready"
                                Access.BINDING -> "Connecting…"
                                Access.GRANT -> "Tap to grant access"
                                Access.START -> "Start Shizuku on this device"
                                Access.FAILED -> "Retry the shell connection"
                            }, access == Access.READY) {
                                try {
                                    when (access) {
                                        Access.GRANT -> Shizuku.requestPermission(1)
                                        Access.START -> packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                            ?.let { startActivity(it) } ?: message("Install and start Shizuku on both phones")
                                        else -> app.refresh()
                                    }
                                } catch (_: Exception) { message("Restart Shizuku and try again") }
                            }
                            if (!notify || settings) Entry(Icons.Rounded.Notifications, "Notifications",
                                if (notify) "Allowed" else "Show a quiet status notification", notify) {
                                if (!notify && !settings)
                                    permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                                else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                            }
                        }
                    }
                    when {
                        config == null -> SetupForm(screen, refresh, bluetooth, access == Access.READY,
                            changeMode = {
                                if (screen.manual) nav.popBackStack()
                                else open(if (screen.host) Screen.MANUAL_SHARE else Screen.MANUAL_CONNECT)
                            }, done = {
                                view.pulse(Feedback.SUCCESS)
                                nav.popBackStack(Screen.HOME.name, false)
                            })
                        settings -> SettingsGroup(config, state.busy) { nav.popBackStack(Screen.HOME.name, false) }
                        !config.host -> Group {
                            Entry(Icons.Rounded.GridView, "Add Quick Settings tile", "Connect without opening the app", click = ::addTile)
                            Entry(Icons.Rounded.BluetoothConnected, "Test link", "Check the host without starting Wi-Fi") {
                                if (!state.busy) app.runLink("test")
                            }
                            Entry(Icons.Rounded.Wifi, config.ssid, "Manage saved Wi-Fi networks") {
                                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                            }
                        }
                        else -> Group {
                            Entry(Icons.Rounded.Devices, config.name, "Only this device can request sharing")
                            Entry(Icons.Rounded.WifiTethering, "Hotspot settings", "Network name, password and automatic timeout") {
                                hotspotSettings()
                            }
                        }
                    }
                }
            })
        }
    }

    private fun hotspotSettings() {
        try { startActivity(Intent("android.settings.TETHER_SETTINGS")) }
        catch (_: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
    }

    @Composable
    private fun SetupForm(screen: Screen, refresh: Int, enabled: Boolean, ready: Boolean,
                          changeMode: () -> Unit, done: () -> Unit) {
        val host = screen.host
        val view = LocalView.current
        // Two pairing screens can be composed at once during a swipe.
        DisposableEffect(Unit) {
            if (securePages++ == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { if (--securePages == 0) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        }
        if (!screen.manual) {
            QrSetup(app, host, enabled && ready, changeMode, done)
            return
        }
        TextAction("Use QR pairing instead", action = changeMode)
        Text("Select the other device on both phones and enter the same code.")
        val peers = remember(refresh, enabled) {
            if (enabled && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
                app.bluetooth?.bondedDevices.orEmpty().map { it.address to (it.name ?: it.address) }.sortedBy { it.second }
            else emptyList()
        }
        var address by rememberSaveable { mutableStateOf("") }
        var ssid by rememberSaveable { mutableStateOf("") }
        var code by remember { mutableStateOf(if (host) pairingCode() else "") }
        var saving by remember { mutableStateOf(false) }
        val selected = peers.firstOrNull { it.first == address }
        val scope = rememberCoroutineScope()
        Text("Paired devices", fontSize = 19.sp, fontWeight = FontWeight(650))
        Group {
            peers.forEach { device ->
                Entry(Icons.Rounded.Smartphone, device.second, device.first, device == selected) {
                    address = device.first
                }
            }
            Entry(Icons.Rounded.Add, "Pair a device", "Open Bluetooth settings") {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        if (host) {
            Text("Type this code on the other device before you finish. It won’t be shown again.")
            Text(code.chunked(4).joinToString(" "), fontWeight = FontWeight(850), fontSize = 22.sp, color = colors.primary)
            Group {
                Entry(Icons.Rounded.WifiTethering, "Set up hotspot", "Turn it on once so the other phone can save the network.") { hotspotSettings() }
            }
        } else {
            OutlinedTextField(code, { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(20) },
                Modifier.fillMaxWidth(), label = { Text("Code on sharing phone") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
            Text("Join the hotspot once in Wi-Fi settings. Return here and use the connected network.")
            Group {
                Entry(Icons.Rounded.Wifi, "Wi-Fi settings", "Save the hotspot with its password") {
                    startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                }
                Entry(Icons.Rounded.Link, "Use connected network", ssid.ifEmpty { "Read the current Wi-Fi name" }, ssid.isNotEmpty()) {
                    scope.launch {
                        val current = withContext(Dispatchers.IO) {
                            try { app.radio.value?.currentSsid().orEmpty() } catch (_: android.os.RemoteException) { "" }
                        }
                        if (current.isBlank() || current.startsWith("ERROR ")) message("Connect to the hotspot and check Shizuku")
                        else ssid = current
                    }
                }
            }
        }
        Primary(if (host) "Start listening" else "Save and test link",
            !saving && ready && selected != null && validCode(code) && (host || ssid.isNotBlank())) {
            val device = selected ?: return@Primary
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { PairKey.import(code) }
                    save(Setup(host, address, device.second, ssid, host))
                    done()
                    app.runLink(if (host) "listen" else "test")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { view.pulse(Feedback.ERROR); message("Couldn’t save the pairing. Try again.") }
                finally { saving = false }
            }
        }
    }

    @Composable
    private fun SettingsGroup(config: Setup, busy: Boolean, done: () -> Unit) {
        var confirm by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        Group {
            Entry(Icons.Rounded.Bluetooth, "Bluetooth settings", config.address) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            Entry(Icons.Rounded.LinkOff, "Forget pairing", "Choose a new role or replace the other device") {
                if (!busy) confirm = true
            }
        }
        Text("Tandem  ·  " + BuildConfig.VERSION_NAME, color = colors.onSurfaceVariant)
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Forget " + config.name + "?") },
            text = { Text("This removes the app’s pairing key. Bluetooth bonds, saved Wi-Fi and any running hotspot stay in place.") },
            confirmButton = { TextAction("Forget", Feedback.OFF) {
                scope.launch {
                    stopService(Intent(this@MainActivity, LinkService::class.java))
                    store.edit { it.clear() }
                    withContext(Dispatchers.IO) { PairKey.clear() }
                    app.state.value = State()
                    done()
                }
            } },
            dismissButton = { TextAction("Cancel") { confirm = false } })
    }
}
