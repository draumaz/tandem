package xyz.draumaz.tandem

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*

private val setupChannel = UUID.fromString("8c83f36d-74b9-4fee-b813-522bf47adf46")

// A blocked accept, connect or read has to be cancelled by closing its socket.
private suspend fun <S : Closeable, T> S.untilClosed(block: suspend (S) -> T): T = coroutineScope {
    val closer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally {
            try { close() } catch (_: IOException) {}
        }
    }
    try {
        block(this@untilClosed)
    } catch (e: IOException) {
        // close() wakes accept/read with IOException even on a normal Back or timeout.
        currentCoroutineContext().ensureActive()
        throw e
    } finally { closer.cancel() }
}

class Pairing(
    private val app: PairApp,
    private val update: suspend (String) -> Unit,
    private val confirm: suspend (String, String) -> Boolean
) {

    suspend fun share(display: suspend (Invitation) -> Unit): Setup = withContext(Dispatchers.IO) {
        if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) error("Allow Nearby devices first")
        val radio = app.controls()
        val invite = try { Invitation(radio.bluetoothAddress()) }
        catch (_: IllegalArgumentException) { error("Bluetooth address unavailable. Use manual pairing.") }
        app.bluetooth!!.listenUsingRfcommWithServiceRecord("Tandem setup", setupChannel).untilClosed { server ->
            display(invite)
            val socket = server.accept()
            socket.untilClosed {
                server.close()
                exchange(socket, invite, true)
            }
        }
    }

    suspend fun connect(invite: Invitation): Setup = withContext(Dispatchers.IO) {
        if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) error("Allow Nearby devices first")
        update("Accept any Bluetooth pairing prompts on both devices.")
        val device = app.bluetooth!!.getRemoteDevice(invite.address)
        device.createRfcommSocketToServiceRecord(setupChannel).untilClosed { socket ->
            socket.connect()
            exchange(socket, invite, false)
        }
    }

    private suspend fun exchange(socket: BluetoothSocket, invite: Invitation, host: Boolean): Setup {
        if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) error("Allow Nearby devices first")
        val device = socket.remoteDevice
        withTimeout(5000) {
            while (device.bondState != BluetoothDevice.BOND_BONDED) delay(100)
        }
        val name = device.name ?: device.address
        val input = DataInputStream(socket.inputStream)
        val output = DataOutputStream(socket.outputStream)
        val protocol = invite.protocol()
        val radio = app.controls()
        var ssid = ""
        val key = if (host) {
            protocol.offer(input, output) {
                check(confirm("Allow $name?", "Share your hotspot password with " + device.address +
                    " and let this device start your hotspot while listening is on.")) { "Pairing declined" }
                update("Waiting for $name to save the network…")
                val data = radio.hotspotProfile()
                if (data.startsWith("ERROR ")) error("Can’t read a protected hotspot. Check WPA2 or WPA3 settings, or pair manually.")
                Profile.decode(data)
            }
        } else {
            update("Approve this device on $name.")
            protocol.accept(input, output) { profile ->
                ssid = profile.ssid
                check(confirm("Save “$ssid”?", "Turn on Wi-Fi and save or update this network using the password from $name.")) { "Pairing declined" }
                update("Saving the hotspot in Android Wi-Fi settings…")
                val result = radio.saveProfile(profile.encode())
                check(result == "SAVED") { "Couldn’t save the network. Check Wi-Fi or use manual pairing." }
            }
        }
        currentCoroutineContext().ensureActive()
        PairKey.import(key)
        return Setup(host, device.address, name, ssid, host)
    }
}
