# Share Box

**Share Box** is a lean, high-speed peer-to-peer file sharing Android app built with Kotlin and Jetpack Compose. It pairs a simple SHAREit-style home screen (**Send**, **Receive**, **HTTP Host**) with a multi-transport transfer engine, embedded browser file server, offline QR pairing, local device chat, folder structure preservation, and game asset (`.obb`) staging.

## Highlights

- **Simple Home Screen:** Two large primary buttons (**Send** and **Receive**) plus a third **HTTP Host** button underneath. Technical controls and diagnostics live in the **More** tab.
- **Built-in HTTP File Host:** Starts an embedded zero-dependency HTTP/1.1 server on port `8080` (auto-fallback `8081–8089` if busy) showing a scannable **QR code**, **IP address**, **port**, and copyable URL. Any browser on the same Wi-Fi, Hotspot, Wi-Fi Direct, or USB-tethered network can download hosted files (with HTTP `Range` support) and upload files back to the phone.
- **Concurrent Multi-Transport Engine:** Independently enable and run **Wi-Fi Direct**, **Wi-Fi Hotspot** (`LocalOnlyHotspot`), **USB** (RNDIS/tethering & host/accessory detection), and **Bluetooth RFCOMM** at the same time. The router prefers the fastest link and band (**5 GHz Wi-Fi Direct > USB RNDIS > 5 GHz Hotspot > 2.4 GHz Wi-Fi > Bluetooth**).
- **High-Speed Binary Protocol:** Uses a compact custom wire protocol (`SBX1`) with a reusable 256 KB buffer pool, `TCP_NODELAY`, 1 MB socket buffers, and up to **4 parallel TCP streams** for files ≥ 8 MB, plus optional SHA-256 verification on receive.
- **QR Pairing & Local Chat:** Offline `sharebox://pair?d=...` QR code generation and live **CameraX + ZXing** scanning (with direct `IP:port` fallback), plus multiplexed in-app chat persisted locally in **Room**.
- **Folder & Game Asset (OBB/APK) Support:** Recursive Storage Access Framework (`OpenDocumentTree`) transfers preserve folder hierarchy while sanitizing paths against traversal. Recognizes `main|patch.<version>.<package>.obb` bundles and handles Android Scoped Storage placement safely.
- **Screen-Off & Doze Survival:** `ShareBoxService` runs as a `connectedDevice|dataSync` foreground service with a bounded `PARTIAL_WAKE_LOCK`, `WIFI_MODE_FULL_LOW_LATENCY` `WifiLock` (API 29+, `HIGH_PERF` fallback), silent ongoing progress notification with Pause/Resume/Stop actions, Battery Saver listener, and clean `onTimeout()` checkpointing on Android 15+.

## App Structure

```text
app/src/main/java/com/example/
├── ShareBoxApp.kt                 # Manual AppContainer DI (no Hilt overhead)
├── MainActivity.kt                # Adaptive NavigationBar / NavigationRail shell
├── data/
│   ├── db/ShareBoxDatabase.kt     # Room DB: transfers, paired peers, chat
│   └── prefs/SettingsStore.kt     # DataStore: alias, Wi-Fi band, streams, SHA-256
├── transfer/
│   ├── model/TransferModels.kt    # Shared transport, transfer, pairing & chat models
│   ├── protocol/
│   │   ├── BinaryFrameProtocol.kt # SBX1 framing, 256 KB pool, socket tuning
│   │   └── TransferEngine.kt      # Parallel TCP striping, chat mux, live telemetry
│   ├── transport/
│   │   ├── ShareTransport.kt      # Independent transport interface
│   │   ├── WifiDirectTransport.kt # WifiP2pManager + API 29+ 5 GHz band hint
│   │   ├── WifiHotspotTransport.kt# LocalOnlyHotspot (API 26+)
│   │   ├── UsbTransport.kt        # UsbManager + RNDIS/USB tethering detection
│   │   ├── BluetoothTransport.kt  # Classic RFCOMM fallback
│   │   └── TransportManager.kt    # Concurrent orchestration & speed-based routing
│   ├── http/HttpFileServer.kt     # Embedded HTTP/1.1 browser file host + uploads
│   ├── qr/QrCodec.kt              # Offline ZXing QR encode/decode + pairing URI
│   ├── storage/
│   │   ├── FolderTransferHelper.kt# SAF recursive traversal & path sanitization
│   │   └── ObbTransferHelper.kt   # OBB regex validation, staging & SAF copy flow
│   ├── compat/CompatibilityInspector.kt # Live device & API 21–37 matrix
│   └── service/ShareBoxService.kt # Foreground service, WakeLock/WifiLock & actions
└── ui/
    ├── ShareBoxViewModel.kt       # Unified MVVM state & SAF/service actions
    ├── components/CommonComponents.kt
    ├── screens/
    │   ├── HomeScreen.kt          # SHAREit-style Send / Receive / HTTP Host + subpages
    │   ├── PairScreen.kt          # QR generator, CameraX scanner & paired devices
    │   ├── ChatScreen.kt          # Local peer-to-peer chat
    │   └── SystemScreen.kt        # "More" tab: transports, history, tuning, API matrix
    └── theme/                     # Cobalt/Cyan/Emerald M3 theme & bundled fonts
```

## Android Compatibility & Known Limitations

| API Range | Behavior | Honest Limitation |
| --- | --- | --- |
| **API 21–25 (5.0–7.1)** | Core transport/service logic is API-guarded for Wi-Fi Direct, Bluetooth, SAF, and USB. | This Compose build uses `minSdk = 24`; no public hotspot API exists pre-API 26. |
| **API 26–28 (8.0–9.0)** | `LocalOnlyHotspot` and silent notification channels enabled. | Local hotspot has no internet routing; OS selects band automatically. |
| **API 29 (Android 10)** | Explicit 5 GHz Wi-Fi Direct hint (`WifiP2pConfig.Builder`) and `WIFI_MODE_FULL_LOW_LATENCY` lock. | Devices without 5 GHz radios fall back to 2.4 GHz. |
| **API 30–32 (11–12L)** | Scoped Storage blocks direct writes to `Android/obb/<other.pkg>`. | Uses SAF folder picker workaround when the user grants access. |
| **API 33+ (13–17)** | `NEARBY_WIFI_DEVICES` (`neverForLocation`) replaces Location for Wi-Fi; `POST_NOTIFICATIONS` required. | DocumentsUI blocks picking `Android/obb` directly; OBBs stage in app storage for export/USB copy. |
| **API 34–37 (14–17)** | Typed FGS (`connectedDevice\|dataSync`) and Android 15+ `onTimeout()`. | `dataSync` FGS has a 6-hour budget on Android 15+; Share Box checkpoints cleanly. |
| **USB** | Detects USB host/accessory and `rndis*`/`usb*`/`eth*` network interfaces. | Standard MTP does not expose raw app sockets; enable USB Tethering for wired TCP striping. |

## Permissions & Play Policy Compliance

- **No broad storage permissions:** `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, and `READ_MEDIA_*` are intentionally omitted in favor of **Photo Picker** (`PickMultipleVisualMedia`) and **SAF** (`OpenMultipleDocuments` / `OpenDocumentTree`).
- **No `REQUEST_INSTALL_PACKAGES`:** Received APKs are handed off safely via `FileProvider` + `ACTION_VIEW`.
- **Version-scoped radio permissions:** `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` are capped at `maxSdkVersion="32"`, and legacy `BLUETOOTH` / `BLUETOOTH_ADMIN` are capped at `maxSdkVersion="30"`.

## Local Development

```bash
# Run core unit tests (OBB validation, path sanitization, SBX1 binary framing)
./gradlew :app:testDebugUnitTest --tests com.example.ShareBoxCoreTest

# Build debug APK
./gradlew :app:assembleDebug

# Build all ABI split APKs + universal APK locally
./gradlew :app:assembleRelease -PenableAbiSplits
```

## GitHub Actions Release Workflow

The repository includes a **manual-trigger release workflow** at `.github/workflows/release.yml` (**Actions → Build & Publish Release APKs → Run workflow**).

### Workflow Inputs
- **`tag_name`**: Git tag for the release (e.g., `v1.0.0`).
- **`release_name`**: Optional release title (defaults to `Share Box <tag_name>`).
- **`release_notes`**: Optional custom notes added to the release page.
- **`prerelease`**: Toggle to mark the release as a pre-release.
- **`run_unit_tests`**: Runs `ShareBoxCoreTest` before assembling release APKs (default `true`).

### Generated Release Assets
Each run attaches the following APKs (plus `SHA256SUMS.txt`) to both **Workflow Artifacts** and a new **GitHub Release page**:

- `app-universal-release.apk` — single APK compatible with all ABIs
- `app-arm64-v8a-release.apk` — modern 64-bit ARM devices (recommended)
- `app-armeabi-v7a-release.apk` — older 32-bit ARM devices
- `app-x86_64-release.apk` — 64-bit emulators / ChromeOS
- `app-x86-release.apk` — older 32-bit x86 emulators
- `SHA256SUMS.txt` — SHA-256 checksums for verification

### Signing Secrets (Recommended for Consistent Updates)
Add these repository secrets under **Settings → Secrets and variables → Actions** using a keystore whose key alias is `upload`:

- `RELEASE_KEYSTORE_BASE64` — base64-encoded `.jks` keystore file
- `STORE_PASSWORD` — keystore password
- `KEY_PASSWORD` — key password

If these secrets are not configured, the workflow automatically generates a temporary CI keystore so manual builds still succeed (note that updates across different temporary keys require uninstalling the previous APK first).
