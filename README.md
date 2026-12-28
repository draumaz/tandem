# Tandem

Tap a Quick Settings tile on one Android device to start another phone’s hotspot and join its Wi-Fi. The request travels over Bluetooth, so the connecting device can start completely offline and the sharing phone can stay locked.

**[Download the signed APK](https://github.com/draumaz/tandem/releases/latest)** · Android 17

<img src="docs/setup.png" alt="Tandem’s Share and Connect options" width="260" align="right">

## Pair your devices

Both devices need Android 17, Bluetooth and [Shizuku in ADB mode](https://shizuku.rikka.app/guide/setup/). You can start Shizuku over USB on an offline device. **Restart Shizuku after each reboot.**

1. Install the same APK on both devices. Set a WPA2 or WPA3 password for the sharing phone’s hotspot.
2. Choose **Share** on the phone with mobile data and **Connect** on the other device. Grant Tandem access to Shizuku, Nearby devices and notifications.
3. Tap **Show QR code** on the sharing phone. On the other device, tap **Scan QR code**, allow camera access and scan within two minutes.
4. Accept any Bluetooth pairing prompts. Approve the requesting device on the sharing phone, then choose **Save network** on the connecting device.
5. Tap **Add Quick Settings tile** on the connecting device.

The QR code contains a temporary invitation. Tandem sends the hotspot password over encrypted Bluetooth only after approval. Android saves the network.

<br clear="right">

## Use the tile

Tap **Tandem** to connect. Tap again while connected to stop a hotspot Tandem started. A hotspot you started manually stays on.

If the sharing phone doesn’t respond, check Bluetooth and Shizuku on both devices and make sure the sharing phone is listening. **No internet** means Wi-Fi connected but Android couldn’t verify internet access. Check mobile data and carrier tethering support.

<details>
<summary>Pair without a camera</summary>

Choose **Pair manually** on both devices. Pair them in Android Bluetooth settings and select each other in Tandem. Turn on the hotspot, join it from the connecting device and tap **Use connected network**. Enter the sharing phone’s 20-character code. Tap **Start listening** on the sharing phone, then **Save and test link** on the other device. Turn the hotspot off before testing the tile.

</details>

## Build

Use JDK 17 and Android SDK 37.2. Set `ANDROID_HOME` or specify `sdk.dir` in `local.properties`.

```sh
./gradlew assembleDebug
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the install command for each device using its serial from `adb devices`. See [testing](docs/testing.md) and [publishing a release](docs/releasing.md).

[Google Sans Flex license](app/src/main/assets/OFL-GoogleSans.txt)
