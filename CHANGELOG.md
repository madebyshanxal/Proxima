<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/madebyshanxal-dark.svg">
    <img src="assets/madebyshanxal-light.svg" alt="made by shanxal" width="200">
  </picture>
</p>

# Changelog

Versioning is **Alpha-V{version}.{revision}**: a major change bumps the version (revision back to 0), a minor change bumps the revision. Each version is a GitHub release with its signed APK (`Proxima-Alpha-V0.apk`), a debug APK and its source as a zip.
Current status: **Alpha**.

## Alpha-V0 — 2026-12-20
The first version of Proxima: an aggressive Wi-Fi and Bluetooth scanner that finds devices around you, hidden ones included, and how far away each one is.
- **Every phone radio.** Wi-Fi on 2.4, 5 and 6 GHz, with hidden networks, Wi-Fi 4–7 details, and the router's own maker and model from its WPS data. Bluetooth LE on one long fast scan (legacy and Bluetooth 5 extended advertising, long range where supported), with known trackers labelled (Find My/AirTag, SmartTag, Tile, Chipolo, Find Hub) and devices that change their address linked to one entry. Classic Bluetooth discovery, alternating with BLE. Wi-Fi Direct discovery.
- **Monitor mode through a USB Wi-Fi adapter, no root.** With an RTL8812BU/RTL8822BU adapter (tested: TP-Link Archer T3U Plus) on a USB-C OTG adapter, Proxima sees devices connected to networks, reveals hidden network names, lists the networks nearby devices are searching for, reads signals hundreds of times a second, and can record a `.pcap` file for Wireshark. Receive only: nothing is ever transmitted. The driver (OpenIPC devourer) runs as a separate GPL-2.0 program bundled in the APK.
- **Distance from every method, combined.** Wi-Fi RTT and Bluetooth Channel Sounding where the phone and device support them, and calibrated signal strength for everything, fused into one estimate with an honest error range. A direct measurement re-calibrates that device's signal model, so the estimate doesn't jump when it drops out. The phone and the adapter are filtered separately. One-tap "I'm 1 m away" calibration per device.
- **Homing mode.** A big dial, warmer/colder trend, beeps and vibration that speed up as you get closer, and a direction sweep: turn once on the spot and an arrow points to where the signal is strongest. While homing, the adapter stays on the device's channel.
- **Room check.** A guided 60-second scan with every radio that ranks devices by how suspicious they look (camera makers, camera-style names, camera discovery, video-stream ports, continuous uploads, trackers), with the reasons shown. Checks can be named and saved.
- **Traffic test.** For devices connected to a network: a 30-second, three-step test showing whether a device's upload follows a change you make in the room, as a camera's would.
- **Network check.** On the Wi-Fi you've joined: ONVIF camera discovery, mDNS and SSDP announcements, and one video-stream (RTSP) port check on devices that answered. No broad port scans.
- **Camera check.** Finds night-vision infrared lights and camera-lens glints with the phone's camera, for cameras that send no radio signal.
- **Shizuku (optional).** Switches Android's Wi-Fi scan limit off while scanning and back on afterwards, and adds device addresses and makers to the network check.
- **Units.** Metric by default; imperial, feet, yards or paces (with your step length); signal in dBm or %; frequency in MHz or GHz.
- **Material 3 Expressive** design, dark-first with a light theme, Cal Sans, Outfit and OpenMono type, and the madebyshanxal logo.
- **Private.** Everything stays on the phone: no accounts, analytics or uploads; exports (CSV, `.pcap`) are saved where you choose.
- Tested on a OnePlus Nord 6 (Android 17). That phone supports neither Wi-Fi RTT nor Channel Sounding, so distances there come from calibrated signal strength and homing; the USB adapter test received 9,276 frames in 92 seconds across 2.4 and 5 GHz.
- Release-signed APK: `Proxima-Alpha-V0.apk`, version `0.0-alpha`, shown in the app as "Alpha-V0".
