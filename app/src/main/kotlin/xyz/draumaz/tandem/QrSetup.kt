package xyz.draumaz.tandem

import android.Manifest
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private class Approval(val title: String, val detail: String, val answer: CompletableDeferred<Boolean>)

@Composable
fun ComponentActivity.QrSetup(app: PairApp, host: Boolean, ready: Boolean, manual: () -> Unit, done: () -> Unit) {
    var scanning by remember { mutableStateOf(false) }
    var showing by remember { mutableStateOf<Invitation?>(null) }
    var approval by remember { mutableStateOf<Approval?>(null) }
    var note by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val active = scanning || job != null
    val bring = remember { BringIntoViewRequester() }
    val requestCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scanning = true else note = "Allow camera access in app permissions or use manual pairing."
    }

    fun cancel() {
        job?.cancel()
        scanning = false
        note = ""
    }
    val view = LocalView.current
    val backMotion = Modifier.pairingBack(active && approval == null) { cancel() }
    LaunchedEffect(note, active) {
        if (!active && note.isNotEmpty()) view.pulse(Feedback.ERROR)
    }
    DisposableEffect(active) {
        if (active) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    LaunchedEffect(scanning, showing, note) {
        if (active || note.isNotEmpty()) {
            withFrameNanos { }
            bring.bringIntoView()
        }
    }

    fun begin(invite: Invitation?) {
        if (job != null) return
        scanning = false
        note = if (host) "Preparing an invitation…" else "Contacting the sharing phone…"
        job = scope.launch {
            val pairing = Pairing(app, { status ->
                withContext(Dispatchers.Main) { note = status; showing = null }
            }, { title, detail ->
                withContext(Dispatchers.Main) {
                    showing = null
                    val answer = CompletableDeferred<Boolean>()
                    approval = Approval(title, detail, answer)
                    try { answer.await() } finally { approval = null }
                }
            })
            try {
                val setup = withTimeout(120000) {
                    if (invite == null) pairing.share { qr ->
                        withContext(Dispatchers.Main) {
                            showing = qr
                            note = "Scan within two minutes. Accept any Bluetooth pairing prompts on both devices."
                        }
                    } else pairing.connect(invite)
                }
                app.save(setup)
                note = ""
                done()
                app.runLink(if (host) "listen" else "test")
            } catch (_: TimeoutCancellationException) {
                note = "Invitation expired. Generate a new code and try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                ensureActive()
                note = e.message ?: "Check Bluetooth and Shizuku."
            } catch (_: Exception) {
                ensureActive()
                note = "Pairing interrupted. Check Bluetooth on both phones and scan a new code. You can also pair manually."
            } finally {
                showing = null
                job = null
            }
        }
    }

    Column(Modifier.fillMaxWidth().bringIntoViewRequester(bring).then(backMotion),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AnimatedVisibility(scanning, enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut(tween(100)) + shrinkVertically()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QrCamera({ invite ->
                    if (scanning) {
                        view.pulse(Feedback.SUCCESS)
                        begin(invite)
                    }
                }, { if (scanning) { scanning = false; note = it } })
                Text("Fit the entire Tandem code in the camera view.")
            }
        }
        // Measure the full code before scrolling it into view, even during the entrance.
        showing?.let { qr ->
            val visible = remember(qr) { androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true } }
            AnimatedVisibility(visible, enter = fadeIn() + scaleIn(initialScale = 0.9f)) { InviteImage(qr) }
        }
        if (note.isNotEmpty()) MotionLabel(note) { Text(it, color = if (active) colors.onSurface else colors.error) }
        if (active) {
            if (!scanning && showing == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            TextAction("Cancel") { cancel() }
        } else {
            Primary(if (host) "Show QR code" else "Scan QR code", ready) {
                note = ""
                when {
                    host -> begin(null)
                    checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> scanning = true
                    else -> requestCamera.launch(Manifest.permission.CAMERA)
                }
            }
            if (!ready) Text("Enable Bluetooth and authorize Shizuku to continue.", color = colors.onSurfaceVariant)
            TextAction("Pair manually", action = manual)
        }
    }
    approval?.let { prompt ->
        AlertDialog(onDismissRequest = { prompt.answer.complete(false) },
            title = { Text(prompt.title) }, text = { Text(prompt.detail) },
            confirmButton = {
                TextAction(if (host) "Allow" else "Save network", Feedback.ON) { prompt.answer.complete(true) }
            },
            dismissButton = { TextAction("Decline", Feedback.OFF) { prompt.answer.complete(false) } })
    }
}
