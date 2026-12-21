# Sunbo Android Vault — Hardware & OS Compatibility Matrix

## Minimum Baseline
- **Android OS**: Android 10 (`minSdk 29`) through Android 16 (`targetSdk 36`).
- **CPU ABI**: `arm64-v8a` required for `:primary-app` native libraries (`whisper-android` is `arm64-v8a` only; `litertlm-android` ships `arm64-v8a` and `x86_64`). `:kiosk-dpc` contains no native AI libraries.
- **Hardware**: Bluetooth Low Energy with peripheral advertising, microphone, Android Device Administration (`FEATURE_DEVICE_ADMIN`).
- **RAM**: ≥8 GB for production AI workloads. Temporary **4–7 GB test mode** is supported specifically for kiosk/BLE validation without loading AI models.

> Note: Android does **not** permit granting any application exclusive CPU, RAM, GPU, or NPU allocation. All residency policies adapt conservatively to `ActivityManager.MemoryInfo`, `onTrimMemory`, and `PowerManager.currentThermalStatus`.

## RAM Tier Profiles

| Physical RAM | DPC Classification | Sunbo `DeviceTierProfile` | Model Residency & Policy |
|---|---|---|---|
| `< 3.5 GB` | `UNSUPPORTED_UNDER_4GB` | Blocked / `TEMP_TEST_4GB_NO_MODELS` | Not eligible for kiosk deployment |
| `3.5–7.5 GB` | `TEMP_TEST_4GB_NO_MODELS` | `TEMP_TEST_4GB_NO_MODELS` | **Temp test only:** kiosk, Lock Task, recovery & BLE testable; local AI model loading disabled (`allowModelInference = false`) |
| `7.5–13 GB` | `BASELINE_8GB_TO_12GB` | `MODE_B_12GB_VALIDATION` | VAD + selected ASR resident; LLM & embeddings on demand; soft/hard PSS 3.2 / 3.75 GB |
| `13–20 GB` | `FLAGSHIP_16GB` | `MODE_A_16GB_FLAGSHIP` | GPU LLM + CPU ASR when headroom allows; embeddings on demand; soft/hard PSS 5.8 / 6.8 GB |
| `> 20 GB` | `ULTRA_24GB_PLUS` | `MODE_A_24GB_FLAGSHIP` | Broadest residency with ongoing memory pressure & thermal monitoring; soft/hard PSS 8.5 / 10.5 GB |

## Android API Level Behavior (29–36)

| API Level | Android Version | Key Kiosk / BLE / FGS Differences |
|---|---|---|
| 29–30 | Android 10–11 | `ACCESS_FINE_LOCATION` used for BLE scanning; `setLockTaskFeatures` active; legacy Bluetooth perms (`maxSdkVersion="30"`). |
| 31–32 | Android 12–12L | `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE` runtime perms; `ForegroundServiceStartNotAllowedException` applies; `dataExtractionRules` enforced (API 31+). |
| 33 | Android 13 | `POST_NOTIFICATIONS` runtime permission added and auto-granted by DPC. |
| 34–36 | Android 14–16 | Background `BOOT_COMPLETED` receivers cannot freely start `microphone` FGS. DPC launches Sunbo into a visible foreground Activity after unlock before arming `PAUSED_STANDBY`. |

## Thermal Throttling Policy (`ThermalGovernor`)
- `NONE` / `LIGHT`: `NORMAL` — standard operation.
- `MODERATE`: `DEFER_BACKGROUND_EXTRACTION` — skips periodic rolling extraction batches.
- `SEVERE`: `PAUSE_BACKGROUND_LLM` — defers Night EOD Deep Brief & background LLM jobs.
- `CRITICAL` / `EMERGENCY` / `SHUTDOWN`: `SUSPEND_NON_INTERACTIVE_AI` — blocks new LLM loads until cooling returns.

## OEM Compatibility Advisories
- **Pixel / AOSP**: Closest match to documented Android Enterprise Lock Task and FGS behavior.
- **Samsung (One UI)**: Verify Device Care "Sleeping apps" / "Auto optimization" exclusions.
- **Xiaomi / Redmi / POCO (MIUI / HyperOS)**: Aggressive background killers may ignore standard battery exemptions; verify Autostart + "No restrictions".
- **OnePlus / OPPO / Realme (OxygenOS / ColorOS)**: Verify auto-launch and background freeze exclusions.
- **vivo / iQOO (FuntouchOS / OriginOS)**: Verify high background power consumption allowlist.
- **Huawei / Honor (EMUI / MagicOS)**: Verify manual App Launch management.

*Note: Physical OEM testing has not yet been performed in this build environment; treat all OEM entries as advisory checklists requiring real-device verification.*
