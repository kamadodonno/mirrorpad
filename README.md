# MirrorPad — Android to iPad Air (iOS 12.5.8) Mirror & Remote Control

Stream your Android phone's **screen + internal audio** to your **iPad Air 1st Gen (iOS 12.5.8)** in **full screen**, and **control your phone** directly by tapping, dragging, or scrolling on the iPad screen — over shared Wi-Fi **or** your phone's portable hotspot (zero internet required).

## Features
- **Works on Shared Wi-Fi OR Android Phone Hotspot**: Auto-discovers via UDP broadcast + Bonjour (`_mirrorpad._tcp.`), includes Hotspot Gateway detection (`192.168.43.1` / subnet `.1`), and manual IP entry.
- **Full-Screen Hardware H.264 Video**: Android `MediaCodec` -> iPad Air A7 `AVSampleBufferDisplayLayer` (60fps, auto-rotates between portrait and landscape).
- **Internal Audio Streaming + Cancel Anytime**: Captures Android media/game audio (`AudioPlaybackCaptureConfiguration`) as low-latency 48kHz stereo PCM. You can cancel/stop audio from **either** the Android app or the iPad HUD (`Audio: ON` / `Audio: Cancelled`), which immediately stops audio capture on the phone.
- **Remote Touch & Navigation Control + Toggle**: Tap, long-press, drag, and scroll on the iPad to control your Android phone via Android `AccessibilityService` (`dispatchGesture`), plus `Back`, `Home`, and `Apps` buttons. Can be toggled ON/OFF anytime on both devices.
- **iOS 12.5.8 Native App + Instant Safari Web Fallback**: Includes a pure UIKit/Swift 5 iOS 12.0+ native app AND an embedded HTML5 WebSocket viewer (`http://<phone-ip>:8090`) so you can even test in iPad Safari immediately.

---

## 1. Install on Android (Android 10–15)
1. Build or copy `android/app/build/outputs/apk/debug/app-debug.apk` to your Android phone and install it (or run `adb install -r app-debug.apk`).
2. Open **MirrorPad** on your Android phone.
3. For **Remote Control**:
   - Tap **Accessibility** -> enable **MirrorPad Remote Touch Control**.
   - **Android 13–15 sideload note**: If Accessibility toggle is greyed out ("Restricted setting"), tap **App Info** inside MirrorPad -> tap the **⋮** menu (top right) -> **Allow restricted settings**, then return to Accessibility and turn it on.
4. Tap **Start Mirroring** and grant Screen Capture (and Microphone permission if you want internal audio).

---

## 2. Install on iPad Air 1st Gen (iOS 12.5.8) from Windows
Because iOS apps require Apple's macOS toolchain to compile, this project includes a ready-to-run GitHub Actions workflow (`.github/workflows/build.yml`) that builds `MirrorPad-iOS12.ipa` for you in the cloud:

1. Push this `mirrorpad` folder to a GitHub repository.
2. Open the **Actions** tab -> run **Build MirrorPad (Android APK & iOS 12 IPA)**.
3. Download the **`MirrorPad-iOS12-IPA`** artifact (`MirrorPad-iOS12.ipa`).
4. Install **[Sideloadly](https://sideloadly.io/)** on Windows, connect your iPad Air via USB, drag `MirrorPad-iOS12.ipa` into Sideloadly, enter your Apple ID, and click **Start**.
5. On the iPad: **Settings -> General -> Device Management** -> trust your Apple ID profile.

*(If you have a Mac with Xcode: run `xcodegen generate` inside `ios/` and build `MirrorPad.xcodeproj` directly to your iPad.)*

### Instant No-Install Test in iPad Safari
While MirrorPad is streaming on your phone, open **Safari** on your iPad Air and go to:
`http://<phone-ip>:8090` (shown right inside the MirrorPad Android app).

---

## 3. Connecting via Phone Hotspot
1. Turn on **Portable Hotspot** on your Android phone.
2. Connect your iPad Air to your phone's hotspot Wi-Fi.
3. Open **MirrorPad** on Android and tap **Start Mirroring** (note the Hotspot IP shown, usually `192.168.43.1` or `192.168.x.1`).
4. Open **MirrorPad** on your iPad and tap the discovered phone (or **Try Hotspot** / enter the IP).
