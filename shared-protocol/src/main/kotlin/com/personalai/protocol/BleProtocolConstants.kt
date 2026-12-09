package com.personalai.protocol

import java.util.UUID

object BleProtocolConstants {
    const val PROTOCOL_VERSION: Int = 1
    const val ENVELOPE_MAGIC: Short = 0x504D // "PM"
    const val BLE_MANUFACTURER_ID: Int = 0x7D2E
    const val MAX_LEGACY_BLE_ADV_BYTES: Int = 31
    const val MAX_SAFE_ADV_NAME_UTF8_BYTES: Int = 16 // 12B manufacturer data + 2B name header + 16B name = 30B <= 31B
    const val MAX_SAFE_SOVEREIGN_ADV_NAME_UTF8_BYTES: Int = 15 // 13B manufacturer data + 2B name header + 15B name = 30B <= 31B

    const val ROLE_TAG_SECONDARY: Byte = 0x01
    const val ROLE_TAG_SOVEREIGN_VAULT: Byte = 0x02

    val SERVICE_UUID: UUID = UUID.fromString("7D2E0001-8F3A-4C9B-B4E1-9A60C30F0000")
    val CHAR_COMMAND_UUID: UUID = UUID.fromString("7D2E0002-8F3A-4C9B-B4E1-9A60C30F0000")
    val CHAR_STATUS_UUID: UUID = UUID.fromString("7D2E0003-8F3A-4C9B-B4E1-9A60C30F0000")
    val CHAR_CONFIG_UUID: UUID = UUID.fromString("7D2E0004-8F3A-4C9B-B4E1-9A60C30F0000")
    val CHAR_ACKNOWLEDGEMENT_UUID: UUID = UUID.fromString("7D2E0005-8F3A-4C9B-B4E1-9A60C30F0000")
    val CHAR_SYNC_UUID: UUID = UUID.fromString("7D2E0006-8F3A-4C9B-B4E1-9A60C30F0000")
    val CHAR_DEVICE_INFO_UUID: UUID = UUID.fromString("7D2E0007-8F3A-4C9B-B4E1-9A60C30F0000")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /**
     * Encodes manufacturer-specific beacon payload:
     * - Secondary Recorder keeps the legacy 8-byte [deviceTag8] format for 100% compatibility.
     * - Sovereign Vault prefixes [ROLE_TAG_SOVEREIGN_VAULT] (9 bytes total), still fitting in 31B adv.
     */
    fun encodeManufacturerBeacon(role: PeerRoleType, deviceTag8: ByteArray): ByteArray {
        val tag = deviceTag8.copyOf(8)
        return when (role) {
            PeerRoleType.SECONDARY_RECORDER -> tag
            PeerRoleType.SOVEREIGN_VAULT -> ByteArray(9).apply {
                this[0] = ROLE_TAG_SOVEREIGN_VAULT
                System.arraycopy(tag, 0, this, 1, 8)
            }
        }
    }

    /**
     * Decodes a manufacturer-specific beacon payload into (PeerRoleType, 16-char lowercase deviceTagHex?).
     */
    fun parseManufacturerBeacon(raw: ByteArray?): Pair<PeerRoleType, String?> {
        if (raw == null || raw.isEmpty()) return PeerRoleType.SECONDARY_RECORDER to null
        return when {
            raw.size == 9 && raw[0] == ROLE_TAG_SOVEREIGN_VAULT -> {
                val hex = raw.copyOfRange(1, 9).joinToString("") { "%02x".format(it) }
                PeerRoleType.SOVEREIGN_VAULT to hex
            }
            raw.size == 9 && raw[0] == ROLE_TAG_SECONDARY -> {
                val hex = raw.copyOfRange(1, 9).joinToString("") { "%02x".format(it) }
                PeerRoleType.SECONDARY_RECORDER to hex
            }
            else -> {
                val hex = raw.joinToString("") { "%02x".format(it) }
                PeerRoleType.SECONDARY_RECORDER to hex
            }
        }
    }
}
