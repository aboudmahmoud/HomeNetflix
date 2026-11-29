# Nexus Mobile

Kotlin Multiplatform app with a Compose Multiplatform UI. Android is built; iOS needs a Mac (see below).
No sign-in: it finds the Nexus server on your Wi-Fi and opens Home.

```
mobile/
  shared/       commonMain: Ktor API client, models, discovery, all screens (Compose)
                androidMain: ExoPlayer (Media3) player, network/permission/settings glue
  androidApp/   Android application (MainActivity, manifest, icon)
```

## Build and run

Needs Android Studio's JDK and the Android SDK (path in `mobile/local.properties`, not committed).

```powershell
cd mobile
./gradlew :shared:testAndroidHostTest :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Or open `mobile/` in Android Studio and run `androidApp`.

## How it connects

- The app scans the phone's Wi-Fi subnet for `http://<address>:8420/api/v1/system/info` and lists every Nexus
  server that answers; you can also type the PC's IP address. The last server is reconnected automatically.
- Android 17 asks for permission to find devices on the local network: tap **Allow**, otherwise the phone cannot
  reach the PC.
- On a real phone, Windows Firewall on the server PC must allow incoming connections on port 8420.
- In the Android emulator the PC is `10.0.2.2`, which the app tries automatically.

## Playback

The app tells the server which codecs this phone decodes (read from `MediaCodecList`), so files the phone can
play are sent as-is; others are converted on the server. ExoPlayer's own controls give seeking plus the audio
and subtitle menus. Progress is reported every 10 s and when leaving the player; at the end of an episode the
next one starts after a 10 s countdown.

Limitation: for streams the server converts (HLS), seeking only works inside the part already converted.

## iOS

Kotlin/Native Apple targets cannot be compiled on Windows. To add iOS on a Mac: add `iosArm64()` /
`iosSimulatorArm64()` to `shared/build.gradle.kts`, implement the `expect` declarations in
`shared/src/commonMain/kotlin/app/nexus/mobile/platform/Platform.kt` with AVPlayer, and create the Xcode app.
