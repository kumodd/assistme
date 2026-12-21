# Sunbo Android Vault — Universal Single-App Kiosk (`:kiosk-dpc`)

Production-oriented Android Enterprise Device Owner kiosk solution built around the existing **Sunbo Android Vault** (`:primary-app`) without rewriting Sunbo's AI, encryption, database, or BLE protocol architecture.

---

## 1. Architecture
- **Separate DPC APK (`:kiosk-dpc`, `com.personalai.kiosk.dpc`)**: Owns Device Owner registration, Lock Task Mode, persistent HOME launcher, crash-loop recovery, managed configuration pushing, PIN-authenticated admin maintenance, hardware capability detection, and sanitized diagnostics.
- **Sunbo Vault APK (`:primary-app`, `com.personalai.primary`)**: Remains the sole user-facing Vault application running in `SOVEREIGN_VAULT` role with local LLM (LiteRT-LM), ASR (sherpa-onnx / whisper.cpp), embeddings, Silero VAD, SQLCipher Room DB, Android Keystore encryption, and encrypted BLE GATT + L2CAP CoC peripheral services.
- See [KIOSK_ARCHITECTURE.md](../docs/KIOSK_ARCHITECTURE.md) for component flow and boundaries.

## 2. Gradle Modules
| Module | Type | Application ID / Namespace | Role |
|---|---|---|---|
| `:kiosk-dpc` | Android app | `com.personalai.kiosk.dpc` | Separate Device Owner DPC & maintenance console |
| `:primary-app` | Android app | `com.personalai.primary` (`.debug` suffix in debug) | Sunbo Android Vault user-facing application |
| `:recorder-app` | Android library | `com.personalai.recorder` | Shared audio/VAD/recording library |
| `:shared-protocol` | Kotlin JVM library | `com.personalai.protocol` | Shared encrypted BLE protocol (unchanged) |

## 3. DPC Responsibilities
12 core components in `kiosk-dpc/src/main/kotlin/com/personalai/kiosk/dpc/`:
1. `KioskDeviceAdminReceiver` (`admin/`) — Device Owner & Lock Task receiver callbacks.
2. `KioskHomeActivity` (`launcher/`) — Direct-Boot-aware persistent HOME launcher and recovery UI.
3. `KioskAppLauncher` (`launcher/`) — Resolves Sunbo APK and launches into managed Lock Task Mode (`ActivityOptions.setLockTaskEnabled(true)`).
4. `KioskPolicyManager` (`policy/`) — Lock Task allowlist, Lock Task features, persistent HOME, permission auto-grant, user restrictions, maintenance/restore transitions.
5. `KioskManagedConfigManager` (`policy/`) — Builds, validates, persists, and pushes all 10 Managed Configuration keys via `DevicePolicyManager.setApplicationRestrictions`.
6. `KioskRecoveryManager` (`recovery/`) — Sliding-window crash-loop detection with exponential backoff and halt-without-data-loss.
7. `KioskBootManager` (`recovery/`) — Direct-Boot-aware receiver for `LOCKED_BOOT_COMPLETED`, `BOOT_COMPLETED`, `USER_UNLOCKED`, `MY_PACKAGE_REPLACED`, and Sunbo `PACKAGE_REPLACED`.
8. `KioskAdminManager` (`security/`) — No hardcoded PIN; PBKDF2-HMAC-SHA256 salted hashing wrapped by Android Keystore AES-256-GCM; exponential lockout rate limiting; one-time recovery code.
9. `KioskAdminActivity` (`maintenance/`) — PIN-gated Compose maintenance console.
10. `KioskDeviceCapabilities` (`device/`) — Runtime RAM tier (incl. 4 GB temp test without models), ABI (`arm64-v8a`), BLE, mic, thermal, storage, battery-exemption, and OEM advisory detection.
11. `KioskProvisioningManager` (`provisioning/`) — Enrollment state machine, QR JSON generator, ADB staging command.
12. `KioskDiagnosticsManager` (`diagnostics/`) — Sanitized JSON diagnostics snapshot and redacted admin audit log.

## 4. Device Owner Enrollment
Before activating any device policy, `KioskPolicyManager` strictly verifies `DevicePolicyManager.isDeviceOwnerApp("com.personalai.kiosk.dpc")`. If false, the DPC displays an enrollment error and leaves the device unchanged.

## 5. QR Provisioning Workflow
See [KIOSK_PROVISIONING.md](../docs/KIOSK_PROVISIONING.md) for the full Android Enterprise QR provisioning JSON template (`PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME`, package download URL, URL-safe SHA-256 signature checksum, `PROVISIONING_SKIP_ENCRYPTION=false`). You can also view/copy the template inside `KioskAdminActivity` -> **QR Payload**.

## 6. ADB Staging Procedure (Fresh Device Only)
```bash
adb install -r kiosk-dpc/build/outputs/apk/debug/kiosk-dpc-debug.apk
adb install -r primary-app/build/outputs/apk/debug/primary-app-debug.apk
adb shell dpm set-device-owner com.personalai.kiosk.dpc/.admin.KioskDeviceAdminReceiver
```
> **Warning:** Run only on a freshly factory-reset eligible device with no Google/user accounts signed in. Do **not** run automatically on production or personal devices.

## 7. Fresh-Device Requirements
- Android 10+ (`minSdk 29`), no pre-existing accounts or secondary users.
- Device Administration feature enabled (`FEATURE_DEVICE_ADMIN`).
- Recommended production hardware: ≥8 GB RAM, `arm64-v8a`, BLE peripheral advertising, microphone. (Temporary 4–7 GB RAM test mode supported **without** loading AI models.)

## 8. APK Installation
Install both independently maintainable APKs:
- DPC: `kiosk-dpc/build/outputs/apk/debug/kiosk-dpc-debug.apk`
- Sunbo Vault: `primary-app/build/outputs/apk/debug/primary-app-debug.apk`

## 9. Permission Provisioning
`KioskPolicyManager` applies `PERMISSION_POLICY_AUTO_GRANT` and explicitly grants API-appropriate permissions to Sunbo:
- **All APIs (29+)**: `RECORD_AUDIO`
- **API 29–30**: `ACCESS_FINE_LOCATION`
- **API 31+**: `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`
- **API 33+**: `POST_NOTIFICATIONS`

Runtime status is verified via `PackageManager.checkPermission` and displayed inside the Admin Maintenance Console. `:primary-app` now declares all Vault-critical permissions explicitly in `primary-app/src/main/AndroidManifest.xml`.

## 10. Lock Task Mode
- Uses managed **Lock Task Mode** (never consumer screen pinning).
- Allowlist contains strictly `["com.personalai.kiosk.dpc", "com.personalai.primary"]` (or debug package in staging). Settings and DocumentsUI are **never** permanently allowlisted.
- `LOCK_TASK_FEATURE_GLOBAL_ACTIONS` and `LOCK_TASK_FEATURE_SYSTEM_INFO` stay enabled for safe power/emergency handling while Home, Overview/Recents, Notification Shade, and Keyguard bypass are blocked.

## 11. Managed Configuration Contract
Defined in `primary-app/src/main/res/xml/app_restrictions.xml` and pushed by `KioskManagedConfigManager`:

| Key | Type | Production Default | Purpose |
|---|---|---|---|
| `kiosk_mode_enabled` | Boolean | `true` | Enables managed kiosk lockdown |
| `locked_device_role` | String | `SOVEREIGN_VAULT` | Forces Vault role |
| `auto_start_ble_host` | Boolean | `true` | Starts BLE GATT/L2CAP host when ready |
| `auto_arm_standby_mic` | Boolean | `false` | Arms mic FGS into `PAUSED_STANDBY` after foreground launch |
| `allow_role_switch` | Boolean | `false` | Blocks switching away from `SOVEREIGN_VAULT` |
| `allow_external_intents` | Boolean | `false` | Blocks SAF pickers, Share Sheets, Settings/App Info |
| `allow_model_downloads` | Boolean | `false` | Allows HTTPS model downloads only in admin maintenance |
| `allow_destructive_actions` | Boolean | `false` | Gates wipe, unpair, audio delete, model delete |
| `secure_screen` | Boolean | `true` | Enables `FLAG_SECURE` + `setScreenCaptureDisabled` |
| `admin_maintenance_enabled` | Boolean | `false` | Enables authorized BLE pairing & maintenance controls |

When the DPC is absent or restrictions are empty, Sunbo reverts to standalone defaults without data loss.

## 12. Admin Authentication
- **No hardcoded default PIN.** First boot after Device Owner provisioning forces the admin to create a 6–16 character PIN.
- Stored as salted **PBKDF2-HMAC-SHA256** (120,000 iterations, 16-byte `SecureRandom` salt, constant-time `MessageDigest.isEqual`), wrapped inside **Android Keystore AES-256-GCM** (`sunbo_kiosk_admin_master_key`).
- One-time 16-character recovery code generated during setup and displayed once; stored only as a Keystore-wrapped PBKDF2 hash.
- Exponential lockout after 3 failed attempts (`30s -> 120s -> 300s -> 900s`).
- Never logged or exported.

## 13. Maintenance Mode
- Hidden entry in Sunbo: tap the **footer version label** at the bottom of Sovereign Settings **7 times within 4 seconds**. This opens `KioskAdminActivity` (PIN challenge only; never bypasses Lock Task directly).
- Authenticated admins can inspect status/permissions/RAM/thermal/audit logs, toggle temporary overrides (`allow_model_downloads`, `allow_destructive_actions`, `allow_external_intents`), open Sunbo for authorized 6-digit SAS BLE pairing, open Wi-Fi settings, restart Vault, view diagnostics JSON, and restore kiosk lockdown.
- Temporary overrides automatically reset to `false` when exiting maintenance.

## 14. Sunbo Boot & Crash Recovery
1. Device boots -> `KioskHomeActivity` (`directBootAware="true"`) becomes HOME.
2. While user is locked (BFU), DPC displays a safe waiting screen and **never** accesses credential-encrypted storage, DB keys, or pairing credentials.
3. After user unlock (`USER_UNLOCKED` / `BOOT_COMPLETED`), DPC reconciles policy, pushes managed config, and launches Sunbo visibly into Lock Task Mode.
4. `KioskLifecycleCoordinator` cleans orphaned temp WAVs / stale staging files, reconciles stale `RECORDING` sessions to `INTERRUPTED`, auto-starts `SovereignBleHostService` if permitted, and arms `SovereignVaultService` into `PAUSED_STANDBY` if configured.
5. **Crash-loop protection**: 5 rapid launches within 120 seconds (without a ≥30s stable run) triggers exponential backoff (`1s -> 3s -> 8s -> 20s`) and then halts into a DPC-owned recovery screen requiring admin PIN. **Never wipes Sunbo data.**

## 15. BLE Lifecycle
- Existing encrypted protocol (`:shared-protocol`: GATT + L2CAP CoC, ECDH P-256, HKDF-SHA256, AES-256-GCM, HMAC-SHA256, replay protection) is **unchanged**.
- Adaptive advertising: `ADVERTISE_MODE_BALANCED` / `TX_POWER_MEDIUM` in idle; `ADVERTISE_MODE_LOW_LATENCY` / `TX_POWER_HIGH` only during active pairing window.
- `SovereignNotificationIds` resolves prior collision: Capture=`3001`, BLE Host=`3002`, Tap-to-Arm=`3003`, Model Download=`3004`.
- Unauthenticated `CHAR_DEVICE_INFO` reads redact `pairedDeviceId`, `manufacturer`, `model`, and `androidSdk` when pairing window is closed while keeping iPhone pre-auth fields intact.
- Bluetooth OFF/ON transitions are handled cleanly via `SovereignBleHostManager`'s state receiver.

## 16. Microphone Lifecycle Restrictions
- Android 14+ prohibits background `BOOT_COMPLETED` receivers from starting `microphone` foreground services.
- When `auto_arm_standby_mic` is enabled, the DPC launches Sunbo into a **visible foreground Activity** after unlock, and Sunbo starts `SovereignVaultService` with `ACTION_START_STANDBY` (`PAUSED_STANDBY`) while foreground-eligible.
- External callers can no longer spoof `EXTRA_ARM_SOVEREIGN_MIC`: `MainActivity` now validates a per-process 256-bit `InternalArmMicToken`.

## 17. Model Provisioning
- Offline-first: multi-gigabyte models are **never** downloaded automatically at startup or deleted during kiosk setup.
- Supported admin workflows: USB/bench sideloading into Sunbo's app-private model directory with SHA-256 checksum verification, or temporary HTTPS downloads (only when `allow_model_downloads` is enabled during maintenance).
- Trusted HTTPS host allowlist enforced in `ModelDownloadUtils.validateHttpsUrl` (`huggingface.co`, `hf.co`, `github.com`, `githubusercontent.com`, `cloudfront.net`, `xethub.hf.co`).

## 18. Hardware Compatibility
See [KIOSK_COMPATIBILITY.md](../docs/KIOSK_COMPATIBILITY.md) for RAM tiers (including the temporary 4 GB test mode without models), API 29–36 matrix, and thermal throttling behavior.

## 19. Known OEM Limitations
- Aggressive OEM background killers (MIUI/HyperOS, ColorOS/OxygenOS, FuntouchOS, EMUI, Samsung Device Care) may override standard Android battery optimization exemptions.
- `KioskDeviceCapabilities` surfaces OEM-specific advisories in the Admin Console.

## 20. Production Security Profile
- **`STAGING_SAFE` (default)**: Keeps ADB/USB/safe-boot/factory-reset available during setup and bench testing.
- **`PRODUCTION_HARDENED`**: Adds `DISALLOW_SAFE_BOOT`, `DISALLOW_FACTORY_RESET`, `DISALLOW_USB_FILE_TRANSFER`, and `DISALLOW_DEBUGGING_FEATURES`. Only selectable after an admin PIN is configured. **Never** sets `DISALLOW_BLUETOOTH` or `DISALLOW_CONFIG_BLUETOOTH`.
- Reboot policies: `SECURE_REBOOT` (default; device unlock required before CE storage opens) vs `UNATTENDED_KIOSK` (`setKeyguardDisabled(true)` only after explicit physical-security warning).

## 21. Recovery Procedure
1. Open Admin Console via **7-tap footer gesture** in Sunbo Settings (or from the DPC Recovery Screen after a crash loop).
2. Authenticate with Admin PIN (or use the one-time **Recovery Code** via "Forgot PIN?").
3. Tap **Enter Maint.** (temporarily clears `PRODUCTION_HARDENED` user restrictions so ADB/USB recovery works).
4. Inspect diagnostics, reset crash-loop counter, re-provision permissions, or restore kiosk mode.

## 22. APK Update Workflow
- **Direct HTTPS Install & In-Place Update (Same Link):** `:kiosk-dpc` includes `KioskApkInstaller`, accessible inside the PIN-authenticated **Admin Console → Sunbo Vault Direct Install & Update**.
  - Host the Sunbo APK under a fixed URL (e.g., `https://github.com/kumodd/assistme/releases/download/sunbo-vault-latest/primary-app-debug.apk`).
  - For updates, replace the asset on the same tag (`gh release upload sunbo-vault-latest primary-app-debug.apk --repo kumodd/assistme --clobber`) and tap **Update Vault** in the Admin Console.
  - Enforces HTTPS-only (no HTTP redirect downgrades), blocks HTML viewer pages (e.g. Google Drive), verifies optional 64-hex SHA-256, and allowlists strictly `com.personalai.primary` / `com.personalai.primary.debug`.
  - Also configurable at QR setup via `PROVISIONING_ADMIN_EXTRAS_BUNDLE` (`sunbo_apk_url`, optional `sunbo_apk_sha256`).
- **ADB / EMM fallback:** Push updated `:kiosk-dpc` or `:primary-app` APKs via MDM/EMM or authenticated maintenance (`STAGING_SAFE` / maintenance mode enables ADB).
- `KioskBootManager` listens for `MY_PACKAGE_REPLACED` and Sunbo `PACKAGE_REPLACED`, resets the crash counter on update, reconciles policies/managed config, and relaunches Sunbo cleanly while preserving all SQLCipher databases, Keystore keys, audio, and BLE pairing credentials.
