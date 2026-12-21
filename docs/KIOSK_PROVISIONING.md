# Sunbo Android Vault — Device Owner Provisioning Guide

## Prerequisites
- Fresh or factory-reset Android device (Android 10+ / API 29+).
- **No** Google accounts, work profiles, or additional user profiles configured on the device.
- `arm64-v8a` ABI, BLE peripheral support, microphone, Device Administration feature.
- Physical RAM: ≥8 GB for production (4–7 GB allowed temporarily for kiosk/BLE testing without loading models).

> **Important:** Do not confuse ordinary Device Admin activation with **Device Owner** provisioning. Never factory-reset or provision a personal/production device without explicit authorization.

---

## Method 1: Controlled ADB Staging (Bench / Testing)

1. Boot the fresh device and complete minimal setup wizard **without signing into any accounts**.
2. Enable Developer Options -> USB Debugging.
3. Install both APKs:
   ```bash
   adb install -r kiosk-dpc/build/outputs/apk/debug/kiosk-dpc-debug.apk
   adb install -r primary-app/build/outputs/apk/debug/primary-app-debug.apk
   ```
4. Provision Device Owner (fresh eligible device only):
   ```bash
   adb shell dpm set-device-owner com.personalai.kiosk.dpc/.admin.KioskDeviceAdminReceiver
   ```
5. Launch `Sunbo Kiosk DPC` (or press Home and choose `Sunbo Kiosk DPC`).
6. Complete the mandatory **Create Administrator PIN** wizard and store the displayed **One-Time Recovery Code** offline in a secure vault.
7. Confirm Sunbo launches into Lock Task Mode in `SOVEREIGN_VAULT` role.
8. Verify profile stays on `STAGING_SAFE` during bench testing; switch to `PRODUCTION_HARDENED` only after verifying PIN, recovery code, BLE pairing, and model placement.

---

## Method 2: Android Enterprise QR Provisioning (Production Fleet & Android 12–16)

`:kiosk-dpc` includes the two mandatory Android 12–16 provisioning Activities (`GetProvisioningModeActivity` for `ACTION_GET_PROVISIONING_MODE` and `PolicyComplianceActivity` for `ACTION_ADMIN_POLICY_COMPLIANCE`), both protected with `BIND_DEVICE_ADMIN`.

1. **Build or obtain the DPC APK** (signed release for production; debug APK for controlled LAN staging).
2. **Compute the URL-safe Base64 SHA-256 signature checksum** of the exact APK being hosted (must match the signing certificate):
   ```bash
   HEX=$(~/Library/Android/sdk/build-tools/36.1.0/apksigner verify --print-certs \
     kiosk-dpc/build/outputs/apk/debug/kiosk-dpc-debug.apk | \
     awk -F': ' '/Signer #1 certificate SHA-256 digest/ {print $2}')
   echo "$HEX" | xxd -r -p | openssl base64 -A | tr '+/' '-_' | tr -d '='
   ```
   *(Use `PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM` for the signing certificate checksum. Android rejects the QR code if the checksum does not match the downloaded APK.)*
3. **Host the DPC APK:**
   - **Production:** Host over valid HTTPS (trusted CA certificate).
   - **LAN bench staging:** Use a local HTTPS tunnel or static server reachable by the phone on the same Wi-Fi (note: modern Android 12–16 setup wizard may refuse plain `http://` URLs; prefer `https://` via a tunnel or trusted TLS server).
4. **Build the QR JSON payload** (also viewable inside `KioskAdminActivity` -> **QR Payload**):
   ```json
   {
     "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME": "com.personalai.kiosk.dpc/.admin.KioskDeviceAdminReceiver",
     "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": "https://YOUR_INTERNAL_HOST/kiosk-dpc.apk",
     "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM": "REPLACE_WITH_URL_SAFE_SHA256_SIGNATURE_CHECKSUM",
     "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED": true,
     "android.app.extra.PROVISIONING_SKIP_ENCRYPTION": false
   }
   ```
   Optional Wi-Fi auto-connect keys (if you want the phone to join Wi-Fi automatically during QR setup):
   ```json
   "android.app.extra.PROVISIONING_WIFI_SSID": "YourWiFiName",
   "android.app.extra.PROVISIONING_WIFI_SECURITY_TYPE": "WPA",
   "android.app.extra.PROVISIONING_WIFI_PASSWORD": "YourWiFiPassword"
   ```
5. **Encode the JSON into a QR code image** (e.g., via `qrencode` or Python `qrcode` package, keeping JSON minified so the QR stays easy to scan).
6. **Provision the factory-reset device:**
   - On the initial **Welcome / Hi there** screen, tap **6 times** in the same empty spot.
   - Connect to Wi-Fi (if not embedded in the QR), let Android install the QR scanner if prompted, and scan the QR code.
   - Android downloads `kiosk-dpc.apk`, verifies its SHA-256 signature checksum, grants Device Owner, invokes `GetProvisioningModeActivity` (`PROVISIONING_MODE_FULLY_MANAGED_DEVICE`), then `PolicyComplianceActivity`, and completes setup.
7. **Install or Update Sunbo Android Vault (`:primary-app`) using a single permanent HTTPS link:**
   - Upload `primary-app-debug.apk` (or signed release APK) to a **stable** GitHub Release tag (for example `sunbo-vault-latest`):
     ```bash
     gh release create sunbo-vault-latest \
       /Users/kumodyadav/Desktop/assistMe/primary-app/build/outputs/apk/debug/primary-app-debug.apk \
       --repo kumodd/assistme \
       --title "Sunbo Android Vault Latest" \
       --notes "Direct install & update APK for Sunbo Kiosk DPC"
     ```
   - For future updates, overwrite the same asset under the same tag so the URL **never changes**:
     ```bash
     gh release upload sunbo-vault-latest \
       /Users/kumodyadav/Desktop/assistMe/primary-app/build/outputs/apk/debug/primary-app-debug.apk \
       --repo kumodd/assistme --clobber
     ```
   - Inside **Sunbo Kiosk DPC → Admin Console (PIN)**, open **Sunbo Vault Direct Install & Update**, enter `https://github.com/kumodd/assistme/releases/download/sunbo-vault-latest/primary-app-debug.apk` (optional 64-hex SHA-256), and tap **Install Vault** / **Update Vault**.
   - Device Owner `PackageInstaller` installs silently in place (preserving SQLCipher DB, Keystore keys, audio, and BLE pairing credentials).
   - You can also pre-populate that exact URL automatically during QR provisioning via `PROVISIONING_ADMIN_EXTRAS_BUNDLE` (`"sunbo_apk_url"`).

---

## Reboot Security Policy Trade-Offs

| Policy | Behavior After Reboot | Security Trade-Off |
|---|---|---|
| **`SECURE_REBOOT` (Default)** | Android requires device PIN/password before CE storage unlocks; DPC displays safe waiting screen until unlock, then launches Sunbo. | Strongest data-at-rest protection. Recommended for executive/personal vaults. |
| **`UNATTENDED_KIOSK`** | Calls `setKeyguardDisabled(true)` so screen bypasses keyguard on compatible setups. | Only for physically secured dedicated hardware. Database encryption keys and BLE credentials still remain in CE storage and are **never** moved to DE storage. |

## Production Restrictions Safeguards
- `PRODUCTION_HARDENED` enables `DISALLOW_SAFE_BOOT`, `DISALLOW_FACTORY_RESET`, `DISALLOW_USB_FILE_TRANSFER`, and `DISALLOW_DEBUGGING_FEATURES`.
- Bluetooth (`DISALLOW_BLUETOOTH`, `DISALLOW_CONFIG_BLUETOOTH`) is **never** disabled so companion iPhone recovery always remains possible.
- Entering authenticated Maintenance Mode temporarily clears those user restrictions so authorized servicing/ADB updates work without wiping or removing Device Owner.
