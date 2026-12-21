# Sunbo Android Vault — Kiosk Test & Soak Plan

> Note: Unit tests in `:kiosk-dpc` and `:primary-app` validate pure logic without physical hardware. All 30 device scenarios and the 24–72 hour soak test below **must** be executed on representative physical Android hardware before production rollout. Do not fabricate device results.

## 30 Required Physical-Device Scenarios

| # | Scenario | Expected Result |
|---|---|---|
| 1 | Fresh installation | Both `:kiosk-dpc` and `:primary-app` install cleanly; standalone Sunbo still works without DPC policies |
| 2 | Device Owner enrollment | `dpm set-device-owner` or QR succeeds; DPC reports `isDeviceOwner = true` |
| 3 | Initial Sunbo launch | Admin PIN created, recovery code displayed once, Sunbo launched into `SOVEREIGN_VAULT` |
| 4 | Kiosk lockdown | Role picker, Settings/App Info shortcuts, Wipe, Unpair, and Model Download/Delete controls hidden/blocked |
| 5 | Attempted Home exit | Returns to `KioskHomeActivity` -> Sunbo Lock Task Mode |
| 6 | Attempted Recent Apps | Overview/Recents blocked by `setLockTaskFeatures` |
| 7 | Attempted Settings access | System Settings unreachable; external intents blocked |
| 8 | Unauthorized admin gesture | Fewer than 7 taps or wrong PIN rejected; exponential lockout triggers after 3 failures |
| 9 | Correct admin PIN | Unlocks `KioskAdminActivity` maintenance console and logs redacted audit entry |
| 10 | Entering & leaving maintenance | Temporary overrides work during maintenance and reset to `false` when kiosk is restored |
| 11 | Sunbo process crash | `KioskHomeActivity` detects exit and relaunches with backoff (`1s -> 3s -> 8s -> 20s`) |
| 12 | Native crash / `am force-stop` / rapid kill | After 5 rapid launches in 120s, DPC halts into Recovery Screen without clearing Sunbo data |
| 13 | Device reboot | DPC boots as persistent HOME and recovers Sunbo cleanly |
| 14 | Reboot with device PIN | BFU waiting screen displayed; CE storage, DB keys, and pairing credentials remain sealed |
| 15 | First unlock after reboot | `USER_UNLOCKED` reconciles policy, launches Sunbo visibly, restarts BLE host (and standby mic if enabled) |
| 16 | BLE connect / disconnect | iPhone connects cleanly; advertising restores at balanced idle power after disconnect |
| 17 | Bluetooth OFF / ON | Host stops cleanly when BT turns off and restarts GATT/advertising automatically when BT turns on |
| 18 | Existing iPhone pairing | Paired credentials preserved across kiosk enrollment, maintenance toggles, and reboot |
| 19 | New admin-approved pairing | Pairing window stays locked until Admin Maintenance; low-latency advertising activates during window; 6-digit SAS succeeds |
| 20 | Remote iPhone sync | L2CAP CoC / GATT delta sync succeeds; `CHAR_DEVICE_INFO` redacts sensitive fields when unauthenticated |
| 21 | Mic standby & remote resume | On API 34+, visible launch arms `PAUSED_STANDBY` cleanly; remote resume starts capture; notifications stay distinct (`3001` vs `3002` vs `3003`) |
| 22 | LLM inference | Loads/unloads per device RAM tier (disabled cleanly on 4 GB temp test tier) |
| 23 | ASR inference | Local ASR transcribes accurately with no raw transcript excerpts in logcat |
| 24 | Embedding generation | RAG search works; `MemorySearchEngine.vectorCache` remains bounded at ≤2,500 entries |
| 25 | Model loading under memory pressure | `onTrimMemory` evicts transient models, vector cache, and L2CAP cache while keeping VAD/ASR alive |
| 26 | Thermal stress & recovery | `MODERATE` defers extraction; `SEVERE` pauses background LLM; `CRITICAL` suspends non-interactive AI; recovers when returning to `NONE`/`LIGHT` |
| 27 | Offline model operation | Full Vault capture, ASR, LLM, embeddings, and BLE work with Wi-Fi/Cellular off |
| 28 | Temp admin network access | Admin enables Wi-Fi + `allow_model_downloads` in maintenance; non-allowlisted/HTTP URLs rejected; reverts on kiosk restore |
| 29 | APK update | `PACKAGE_REPLACED` reconciles policy, resets crash counter, preserves DB/keys/pairing, relaunches Sunbo |
| 30 | Recovery after incomplete update | DPC stays active as HOME; admin can re-push APK without factory reset |

## 24–72 Hour Soak Test Protocol
Run on representative devices across Android 10–16 and multiple OEMs (e.g., Pixel, Samsung, OnePlus/Xiaomi). Collect telemetry every 15 minutes via ADB in `STAGING_SAFE`:

```bash
# Memory (PSS, Java heap, native heap)
adb shell dumpsys meminfo com.personalai.primary

# Thermal status & battery
adb shell dumpsys thermalservice
adb shell dumpsys battery

# Foreground services & notification IDs
adb shell dumpsys activity services com.personalai.primary
adb shell dumpsys notification --noredact | grep -E "3001|3002|3003|3004|com.personalai"

# Crashes / ANRs
adb logcat -d -b crash | tail -n 50
```

Record **actual measured** values for: Sunbo PSS, native memory, Java heap, model load/unload count, CPU %, thermal status transitions, battery/charging curve, BLE connection uptime, reconnection latency, mic service state, crash count, and SQLCipher DB integrity after restart.
