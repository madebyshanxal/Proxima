<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/madebyshanxal-dark.svg">
    <img src="assets/madebyshanxal-light.svg" alt="made by shanxal" width="220">
  </picture>
</p>

# Proxima

**Finds the Wi-Fi and Bluetooth devices around you, hidden ones included, and how far away each one is.**
Proxima is a native Android app (Kotlin, Jetpack Compose, Material 3 Expressive) built for one job above all: checking a room you're staying in, such as a hotel, dorm or lounge, for hidden cameras, bugs and trackers.

**Latest version:** Alpha-V0 · **Status:** Alpha · [Changelog](CHANGELOG.md) · Licence: [GPL-3.0-or-later](LICENSE)

- **Aggressive scanning with every radio:** Wi-Fi (2.4/5/6 GHz, hidden networks), Bluetooth LE and Classic, Wi-Fi Direct
- **Devices connected to networks, without root:** plug in an RTL8812BU/RTL8822BU USB Wi-Fi adapter (such as the TP-Link Archer T3U Plus) for monitor mode: connected devices, hidden network names, probe requests, `.pcap` recording. Receive only.
- **Distance, combined from every method:** Wi-Fi RTT and Bluetooth Channel Sounding where supported, calibrated signal strength everywhere, with an honest error range
- **Homing mode:** warmer/colder, beeps, vibration and a direction sweep to walk straight to a device
- **Room check:** a guided scan that ranks devices by how suspicious they look, with the reasons
- **Traffic test, network check and camera check:** catch cameras by their upload, by camera discovery on the joined network, and by infrared lights and lens glint
- **Private:** everything stays on your phone. No accounts, analytics or uploads.

> [!NOTE]
> Signal strength indoors changes with walls, furniture and bodies, so distances from it are estimates (roughly ±30–50 %). Homing mode, which follows the trend as you walk, finds a device more reliably than any single number. Suspicion scores are a ranking aid, not proof.

## Download and install
1. Open the [latest release](https://github.com/madebyshanxal/Proxima/releases/latest) on your phone and download `Proxima-Alpha-V<version>.apk`.
2. Open the file. If Android asks, allow your browser or Files app to **install unknown apps**.
3. Tap **Install**, then open **Proxima** and allow the permissions it explains.

Requirements: Android 13 or newer, arm64 phone. Location must be switched on for Wi-Fi and Bluetooth scans (an Android rule; Proxima never uses your position).

### Optional: faster Wi-Fi scans
Android limits apps to 4 Wi-Fi scans every 2 minutes. Turn off **Developer options › Wi-Fi scan throttling**, or install [Shizuku](https://shizuku.rikka.app) and allow Proxima: it then switches the limit off while scanning and back on afterwards.

### Optional: USB Wi-Fi adapter (monitor mode)
Any RTL8812BU or RTL8822BU adapter on a USB-C OTG adapter. On OnePlus, OPPO and realme phones, turn on **Settings › Additional settings › OTG connection** first (it switches itself off after 10 minutes unused). Android asks once to let Proxima use the adapter.

## Build from source
Requirements: Android SDK (compileSdk 37.2) with **NDK 28.2.13676358** and **CMake 4.1.2** (the `:monitor` module builds the capture helper with them), and JDK 17–21 (Android Studio's JBR works). From the repository root:
```powershell
.\gradlew assembleRelease        # app\build\outputs\apk\release\app-release.apk
.\gradlew assembleDebug          # app\build\outputs\apk\debug\app-debug.apk
.\gradlew testDebugUnitTest      # unit tests: distance engine, frame parser, pcap, units, scoring
.\gradlew lintRelease            # Android Lint, all modules
```
Your own builds are signed with your debug key, so they can't install over the release APK (uninstall it first).

## Source layout
| Path | Contents |
|---|---|
| `app/` | Activity, scan controller and service, sensors, all screens and the theme |
| `core/` | Device models, registry, settings, units, maker lookup, scoring, saved room checks |
| `ranging/` | Distance engine (filters, path-loss model, fusion, calibration) and homing |
| `radio/` | Wi-Fi (+ RTT), Bluetooth LE, Classic, Wi-Fi Direct and Channel Sounding scanners |
| `monitor/` | USB adapter source, 802.11 frame parser, `.pcap` writer |
| `discovery/` | Network check (WS-Discovery, SSDP, mDNS, RTSP) |
| `optics/` | Camera check (infrared and lens glint) |
| `shizuku/` | Optional Shizuku bridge |
| `capture-helper/` | The separate GPL-2.0 capture program: OpenIPC devourer + libusb |
| `assets/`, `licenses/` | Logos for these files; third-party licence texts |

Each [release](https://github.com/madebyshanxal/Proxima/releases) carries the signed APK, a debug APK and that version's full source as a zip.

## Licence
Proxima is free software under the **GNU General Public License v3.0 or later** ([LICENSE](LICENSE)). The capture helper is a separate program under **GPL-2.0-only**, because the devourer driver it contains is; it runs as its own process and is never linked into the app. Third-party components and their licences are listed in [NOTICE](NOTICE).

Passive by design: Proxima never transmits through the adapter, never joins, attacks or deauthenticates networks, and never decrypts anyone's traffic. Use it to check spaces you stay in, for your own privacy and safety.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/madebyshanxal-dark.svg">
    <img src="assets/madebyshanxal-light.svg" alt="made by shanxal" width="160">
  </picture>
  <br>
  <sub>© 2026 Shanzal Firoz · GPL-3.0-or-later</sub>
</p>
