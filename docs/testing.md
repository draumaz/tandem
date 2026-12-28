# Testing Tandem

Run the local checks from the project root.

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Unit tests exercise QR generation and decoding, invitation authentication, profile serialization, session ownership and signed requests over paired streams.

## Radio probe

The debug-only probe below tests the radio helper using the Android shell UID **on a disposable Android 17 emulator**. The cycle adds two disposable test networks on the emulator, changes tethering state, enables Wi-Fi and joins AndroidWifi. It does not exercise Shizuku binding or the Bluetooth link.

```sh
adb -s SERIAL push app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/pair.apk
adb -s SERIAL shell 'CLASSPATH=/data/local/tmp/pair.apk app_process /system/bin xyz.draumaz.tandem.RadioProbe cycle'
```

Check on actual paired hardware before relying on unattended operation. Test a locked host, a pre-existing hotspot, airplane mode with Bluetooth enabled on the client, a changed password, a dropped Bluetooth connection, a Shizuku restart, reboot, and both spanned and single-screen layouts. Android shell APIs and the Shizuku user service may vary with ROM and platform updates.

## Instrumentation tests

Install both APKs on a disposable Android 17 emulator.

```sh
./gradlew assembleDebug assembleDebugAndroidTest
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

### Navigation test

Run the navigation test with Tandem unpaired and showing the role picker.

```sh
adb -s SERIAL shell am instrument -w -e class xyz.draumaz.tandem.NavigationTest xyz.draumaz.tandem.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The test sends progress, cancel and commit events through AndroidX from both edges and checks screenshot protection during and after navigation. Check gesture smoothness and vibration strength on a physical device.

### Shizuku integration test

On a disposable API 37 emulator with Shizuku running and authorized for the debug app, run the following. The opt-in instrumentation test checks start, duplicate start, refusal of a wrong stop token, a valid stop and joining AndroidWifi. It skips physical phones.

```sh
adb -s SERIAL shell am instrument -w -e class xyz.draumaz.tandem.RadioTest -e cycle true xyz.draumaz.tandem.debug.test/androidx.test.runner.AndroidJUnitRunner
```
