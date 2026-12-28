package xyz.draumaz.tandem

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class PairTile : TileService() {
    private val app get() = application as PairApp
    private var listening: Job? = null
    override fun onStartListening() {
        listening?.cancel()
        listening = app.scope.launch {
            launch {
                while (isActive) {
                    app.refreshStatus()
                    delay(5000)
                }
            }
            combine(app.state, app.access, store.data) { state, access, preferences ->
                val s = preferences.setup()
                val subtitle = when {
                    s == null -> "Set up"
                    s.host -> if (s.listening) "Listening" else "Paused"
                    !app.enabled() -> "Bluetooth off"
                    access == Access.START || access == Access.GRANT || access == Access.FAILED -> "Check Shizuku"
                    state.joined && s.session.isEmpty() -> "Already on"
                    state.phase == Phase.ERROR -> "Retry"
                    else -> state.phase.label
                }
                subtitle to (state.joined || (s?.host == true && s.listening))
            }.collect { (caption, on) ->
                qsTile?.apply {
                    label = "Tandem"
                    subtitle = caption
                    contentDescription = "Tandem, $caption"
                    state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() { listening?.cancel() }

    override fun onClick() {
        val click = Runnable {
            app.scope.launch {
                val s = loadSetup()
                app.refresh()
                when {
                    s == null || s.host || !app.enabled() || app.access.value in
                        listOf(Access.GRANT, Access.FAILED, Access.START) -> startActivityAndCollapse(openApp())
                    !app.state.value.busy -> app.runLink("toggle")
                }
            }
        }
        if (isLocked) unlockAndRun(click) else click.run()
    }
}

suspend fun PairApp.refreshStatus() {
    val s = loadSetup() ?: return
    val old = state.value
    if (old.busy) return
    if (s.host && !s.listening) {
        state.compareAndSet(old, State(Phase.PAUSED))
        return
    }
    val next = withContext(Dispatchers.IO) {
        try {
            val r = controls()
            if (s.host) {
                when (val result = r.hotspot("STATUS", "")) {
                    "OFF" -> State(Phase.LISTENING)
                    "EXTERNAL" -> State(Phase.SHARING, "Hotspot started manually")
                    else -> if (result.startsWith("OWNED ")) State(Phase.SHARING, s.name)
                        else State(Phase.ERROR, result.removePrefix("ERROR "))
                }
            } else {
                val current = r.currentSsid()
                when {
                    current.startsWith("ERROR ") -> State(Phase.ERROR, "Check Shizuku Wi-Fi access")
                    current == s.ssid -> connectionState(s, internet())
                    old.joined -> State()
                    else -> old
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { State(Phase.ERROR, "Restore Shizuku access") }
    }
    state.compareAndSet(old, next)
}
