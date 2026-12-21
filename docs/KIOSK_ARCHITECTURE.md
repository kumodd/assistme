# Sunbo Android Vault — Kiosk Architecture

## Component Diagram

```mermaid
flowchart TB
    subgraph AndroidOS["Android OS (API 29–36, Device Owner)"]
        DPM["DevicePolicyManager"]
        RM["RestrictionsManager"]
        UM["UserManager (CE / DE Storage)"]
    end

    subgraph DPC[":kiosk-dpc (com.personalai.kiosk.dpc)"]
        AdminRx["KioskDeviceAdminReceiver"]
        BootRx["KioskBootManager (directBootAware)"]
        Home["KioskHomeActivity (Persistent HOME)"]
        AdminUI["KioskAdminActivity (PIN-gated Console)"]
        PolicyMgr["KioskPolicyManager"]
        CfgMgr["KioskManagedConfigManager"]
        Launcher["KioskAppLauncher"]
        Recovery["KioskRecoveryManager (DE prefs)"]
        AdminSec["KioskAdminManager (PBKDF2 + Keystore)"]
        Caps["KioskDeviceCapabilities"]
        Prov["KioskProvisioningManager"]
        Diag["KioskDiagnosticsManager"]
    end

    subgraph Sunbo[":primary-app (com.personalai.primary)"]
        Main["MainActivity (FLAG_SECURE, lockTaskMode=if_whitelisted)"]
        KioskRepo["KioskPolicyRepository / KioskModeManager"]
        KioskLife["KioskLifecycleCoordinator"]
        AdminBridge["KioskAdminBridge (7-tap gesture)"]
        VaultSvc["SovereignVaultService (mic FGS, ID=3001)"]
        BleSvc["SovereignBleHostService (connectedDevice FGS, ID=3002)"]
        TierMgr["DeviceTierManager + ThermalGovernor"]
        DB["SQLCipher Room DB + Keystore AES-GCM Brief/Audio"]
    end

    AdminRx --> PolicyMgr
    BootRx --> UM
    BootRx --> Home
    Home --> Prov
    Home --> Recovery
    Home --> Launcher
    Launcher -->|"ActivityOptions.setLockTaskEnabled(true)"| Main
    AdminUI --> AdminSec
    AdminUI --> PolicyMgr
    AdminUI --> Diag
    PolicyMgr --> DPM
    CfgMgr -->|"setApplicationRestrictions"| DPM
    DPM --> RM
    RM --> KioskRepo
    KioskRepo --> Main
    KioskRepo --> KioskLife
    AdminBridge -.->|"PIN challenge only"| AdminUI
    KioskLife --> BleSvc
    KioskLife -->|"visible foreground only"| VaultSvc
    VaultSvc --> TierMgr
    VaultSvc --> DB
```

## Storage & Direct Boot Separation
- **Device-Protected (DE) storage** in `:kiosk-dpc`: stores *only* non-sensitive operational state (`kiosk_recovery_prefs`, `kiosk_policy_prefs`, `kiosk_managed_config_prefs`, `kiosk_diagnostics_de` redacted audit log).
- **Credential-Encrypted (CE) storage** in `:kiosk-dpc`: stores Keystore-wrapped salted PBKDF2 hashes of Admin PIN and one-time recovery code (`kiosk_admin_auth_ce`).
- **Credential-Encrypted (CE) storage** in `:primary-app`: keeps **all** SQLCipher DB keys, encrypted brief (`secure_productivity_brief.enc`), encrypted audio, voiceprints, and BLE pairing credentials. **Never** moved to DE storage.

## Key Hardening Changes in `:primary-app`
1. **Notification ID collision fixed**: `SovereignNotificationIds` assigns `3001` (Capture), `3002` (BLE Host), `3003` (Tap-to-Arm), `3004` (Model Download).
2. **Adaptive BLE advertising**: `BleAdvertisingPolicy` uses `BALANCED`/`MEDIUM` in idle and `LOW_LATENCY`/`HIGH` during active pairing window.
3. **Exported `MainActivity` intent guard**: `EXTRA_ARM_SOVEREIGN_MIC` requires per-process `InternalArmMicToken`.
4. **Encrypted cached brief**: moved from plaintext DataStore into Keystore AES-256-GCM file (`EncryptedBriefStore`).
5. **Sensitive logging removed**: raw transcript excerpts stripped from `AndroidOnDeviceAsrProvider` logs; release ProGuard strips `Log.v`/`Log.d`.
6. **Temp plaintext WAV cleanup**: `WhisperTurboBackend` shreds temp WAVs in `finally`; startup sweeps orphaned `whisper_tmp_*.wav` and stale `.wav.part` files.
7. **`CHAR_DEVICE_INFO` redaction**: hides `pairedDeviceId`, `manufacturer`, `model`, and `androidSdk` from unauthenticated reads when pairing window is closed while keeping iPhone pre-auth fields intact.
8. **Trusted HTTPS download allowlist**: restricts model downloads to approved hosts and gates downloads behind `allow_model_downloads`.
9. **Memory, threading & thermal fixes**: bounded LRU `MemorySearchEngine.vectorCache` (2,500 entries), `SovereignL2capServer.clearPayloadCache()`, dedicated `sunbo-audio-capture` thread executor (preventing `Dispatchers.IO` priority pollution), and `ThermalGovernor` integrated into `RollingBatchExtractionWorker`, `NightBriefWorker`, and `DeviceTierManager`.
