package xyz.draumaz.tandem

import android.os.Looper
import kotlin.system.exitProcess

/** Run only via adb shell app_process on a disposable API 37 emulator. */
object RadioProbe {
    @JvmStatic fun main(args: Array<String>) {
        Looper.prepareMainLooper()
        Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null)
        Thread {
            val radio = RadioService()
            println("Network: " + radio.currentSsid())
            println("Status: " + radio.hotspot("STATUS", ""))
            if (args.firstOrNull() == "profile") {
                val address = radio.bluetoothAddress()
                println("Bluetooth address available: " + runCatching { Invitation(address) }.isSuccess)
                val profile = radio.hotspotProfile()
                println("Protected profile available: " + runCatching { Profile.decode(profile) }.isSuccess)
                if (profile.startsWith("ERROR ")) println(profile)
            }
            if (args.firstOrNull() == "cycle") {
                if (android.os.Build.HARDWARE.startsWith("ranchu")) {
                    println("Save WPA2: " + radio.saveProfile(Profile("TandemTest", "disposable-only", false, false).encode()))
                    println("Save WPA3: " + radio.saveProfile(Profile("TandemTest3", "disposable-only", true, false).encode()))
                }
                val reply = radio.hotspot("START", "")
                println("Start: $reply")
                if (reply.startsWith("OWNED ")) {
                    println("Stop: " + radio.hotspot("STOP", reply.substringAfter(" ")))
                }
                println("Join: " + radio.join("AndroidWifi"))
            }
            exitProcess(0)
        }.start()
        Looper.loop()
    }
}
