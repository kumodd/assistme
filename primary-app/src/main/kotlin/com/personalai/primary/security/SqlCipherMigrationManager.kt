package com.personalai.primary.security

import android.content.Context
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

data class DatabaseEncryptionStatus(
    val dbName: String = "primary_db",
    val isEncryptedOnDisk: Boolean = false,
    val migratedThisSession: Boolean = false,
    val dbSizeBytes: Long = 0L,
    val detail: String = "Pending check"
)

/**
 * Performs an atomic, rollback-safe in-place migration of an existing plaintext SQLite database
 * (such as PrimaryDatabase v10) into an AES-256 SQLCipher encrypted database before Room opens it.
 */
object SqlCipherMigrationManager {

    private const val TAG = "SqlCipherMigration"
    private val SQLITE_PLAINTEXT_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    @Volatile
    private var lastPrimaryStatus: DatabaseEncryptionStatus = DatabaseEncryptionStatus()

    fun getLastPrimaryStatus(): DatabaseEncryptionStatus = lastPrimaryStatus

    fun inspectDatabaseStatus(context: Context, dbName: String = "primary_db"): DatabaseEncryptionStatus {
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists() || dbFile.length() == 0L) {
            return DatabaseEncryptionStatus(
                dbName = dbName,
                isEncryptedOnDisk = lastPrimaryStatus.isEncryptedOnDisk,
                migratedThisSession = lastPrimaryStatus.migratedThisSession,
                dbSizeBytes = 0L,
                detail = "Vault database initialized with SQLCipher AES-256."
            )
        }
        val plaintext = hasPlaintextSqliteHeader(dbFile)
        val st = DatabaseEncryptionStatus(
            dbName = dbName,
            isEncryptedOnDisk = !plaintext,
            migratedThisSession = lastPrimaryStatus.migratedThisSession,
            dbSizeBytes = dbFile.length(),
            detail = if (!plaintext) {
                "SQLCipher AES-256 active (${dbFile.length() / 1024} KB)."
            } else {
                "Plaintext SQLite header detected (${dbFile.length() / 1024} KB)."
            }
        )
        if (dbName == "primary_db") {
            lastPrimaryStatus = st
        }
        return st
    }

    @Synchronized
    fun ensureDatabaseEncrypted(
        context: Context,
        dbName: String,
        passphraseHex: String
    ): DatabaseEncryptionStatus {
        System.loadLibrary("sqlcipher")

        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val bakFile = File(dbFile.parentFile, "$dbName.pre_sqlcipher_bak")
        val tmpEncFile = File(dbFile.parentFile, "$dbName.sqlcipher_tmp")
        val oldPlainFile = File(dbFile.parentFile, "$dbName.plaintext_old")

        // Recover interrupted swap if primary file is missing but backup exists
        if (!dbFile.exists() && bakFile.exists()) {
            bakFile.copyTo(dbFile, overwrite = true)
        }

        if (!dbFile.exists() || dbFile.length() == 0L) {
            cleanupTempFiles(tmpEncFile, oldPlainFile)
            val status = DatabaseEncryptionStatus(
                dbName = dbName,
                isEncryptedOnDisk = true,
                migratedThisSession = false,
                dbSizeBytes = 0L,
                detail = "Created new SQLCipher AES-256 encrypted database."
            )
            if (dbName == "primary_db") lastPrimaryStatus = status
            return status
        }

        if (!hasPlaintextSqliteHeader(dbFile)) {
            cleanupTempFiles(tmpEncFile, oldPlainFile)
            if (bakFile.exists()) secureShredFile(bakFile)
            val status = DatabaseEncryptionStatus(
                dbName = dbName,
                isEncryptedOnDisk = true,
                migratedThisSession = false,
                dbSizeBytes = dbFile.length(),
                detail = "Verified SQLCipher AES-256 encrypted storage (${dbFile.length() / 1024} KB)."
            )
            if (dbName == "primary_db") lastPrimaryStatus = status
            return status
        }

        Log.i(TAG, "Plaintext SQLite DB detected for '$dbName' (${dbFile.length()} bytes). Starting atomic SQLCipher migration.")
        var userVersion = 10

        try {
            // 1. Flush any pending WAL frames into the main DB file and capture schema user_version
            val plainCheckDb = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                "",
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
            try {
                plainCheckDb.rawQuery("PRAGMA wal_checkpoint(TRUNCATE);", null).use { it.moveToFirst() }
                plainCheckDb.rawQuery("PRAGMA journal_mode=DELETE;", null).use { it.moveToFirst() }
                plainCheckDb.rawQuery("PRAGMA user_version;", null).use { c ->
                    if (c.moveToFirst()) userVersion = c.getInt(0)
                }
            } finally {
                plainCheckDb.close()
            }

            // 2. Write atomic rollback backup of plaintext DB
            copyFileSynced(dbFile, bakFile)
            cleanupTempFiles(tmpEncFile, oldPlainFile)

            // Pre-create and initialize the encrypted SQLCipher target file before ATTACH
            val initEncDb = SQLiteDatabase.openDatabase(
                tmpEncFile.absolutePath,
                passphraseHex,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY,
                null
            )
            try {
                initEncDb.rawQuery("SELECT count(*) FROM sqlite_master;", null).use { it.moveToFirst() }
            } finally {
                initEncDb.close()
            }

            // 3. Export plaintext DB -> SQLCipher encrypted temp file
            val plainExportDb = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                "",
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
            try {
                val escapedTmp = tmpEncFile.absolutePath.replace("'", "''")
                val escapedKey = passphraseHex.replace("'", "''")
                plainExportDb.rawExecSQL("ATTACH DATABASE '$escapedTmp' AS encrypted KEY '$escapedKey';")
                plainExportDb.rawQuery("SELECT sqlcipher_export('encrypted');", null).use { c ->
                    while (c.moveToNext()) { /* consume export cursor */ }
                }
                plainExportDb.rawExecSQL("PRAGMA encrypted.user_version = $userVersion;")
                plainExportDb.rawExecSQL("DETACH DATABASE encrypted;")
            } finally {
                plainExportDb.close()
            }

            // 4. Verify integrity & schema version of exported encrypted DB before touching live DB
            check(tmpEncFile.exists() && tmpEncFile.length() > 0L) { "Exported encrypted DB is empty" }
            check(!hasPlaintextSqliteHeader(tmpEncFile)) { "Exported DB still has plaintext SQLite header" }
            verifyEncryptedDbReadable(tmpEncFile, dbName, passphraseHex, expectedUserVersion = userVersion)

            // 5. Remove stale plaintext sidecars (-wal / -shm / -journal) and perform atomic swap
            deleteSidecarFiles(dbFile)
            if (oldPlainFile.exists()) secureShredFile(oldPlainFile)
            check(dbFile.renameTo(oldPlainFile)) { "Failed staging old plaintext DB for swap" }
            if (!tmpEncFile.renameTo(dbFile)) {
                // Rollback immediately if rename failed
                oldPlainFile.renameTo(dbFile)
                error("Failed moving encrypted DB into primary path; rolled back")
            }

            // 6. Final verification on live dbFile before shredding plaintext copies
            verifyEncryptedDbReadable(dbFile, dbName, passphraseHex, expectedUserVersion = userVersion)
            secureShredFile(oldPlainFile)
            secureShredFile(bakFile)

            val status = DatabaseEncryptionStatus(
                dbName = dbName,
                isEncryptedOnDisk = true,
                migratedThisSession = true,
                dbSizeBytes = dbFile.length(),
                detail = "Migrated $dbName (v$userVersion) atomically to SQLCipher AES-256."
            )
            if (dbName == "primary_db") lastPrimaryStatus = status
            Log.i(TAG, status.detail)
            return status
        } catch (t: Throwable) {
            Log.e(TAG, "SQLCipher migration failed for '$dbName'; preserving rollback state", t)
            cleanupTempFiles(tmpEncFile, null)
            if (!dbFile.exists() && bakFile.exists()) {
                bakFile.copyTo(dbFile, overwrite = true)
            }
            throw IllegalStateException("SQLCipher migration aborted safely for $dbName: ${t.message}", t)
        }
    }

    private fun verifyEncryptedDbReadable(file: File, dbName: String, passphraseHex: String, expectedUserVersion: Int) {
        val db = SQLiteDatabase.openDatabase(
            file.absolutePath,
            passphraseHex,
            null,
            SQLiteDatabase.OPEN_READONLY,
            null
        )
        try {
            db.rawQuery("PRAGMA quick_check;", null).use { c ->
                check(c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)) {
                    "SQLCipher quick_check failed"
                }
            }
            db.rawQuery("PRAGMA user_version;", null).use { c ->
                val actualVer = if (c.moveToFirst()) c.getInt(0) else -1
                check(actualVer == expectedUserVersion) {
                    "SQLCipher user_version mismatch: expected $expectedUserVersion, actual $actualVer"
                }
            }
            db.rawQuery("SELECT count(*) FROM sqlite_master;", null).use { c ->
                val tableCount = if (c.moveToFirst()) c.getInt(0) else 0
                check(tableCount > 0) { "SQLCipher sqlite_master is empty" }
            }
            if (dbName == "primary_db") {
                db.rawQuery(
                    "SELECT count(*) FROM sqlite_master WHERE type='table' AND name='transcripts_fts';",
                    null
                ).use { c ->
                    if (c.moveToFirst() && c.getInt(0) > 0) {
                        db.rawQuery("SELECT count(*) FROM transcripts_fts;", null).use { fts ->
                            check(fts.moveToFirst()) { "FTS4 virtual table verification failed" }
                        }
                    }
                }
            }
        } finally {
            db.close()
        }
    }

    internal fun hasPlaintextSqliteHeader(file: File): Boolean {
        if (!file.exists() || file.length() < SQLITE_PLAINTEXT_HEADER.size) return false
        val header = ByteArray(SQLITE_PLAINTEXT_HEADER.size)
        FileInputStream(file).use { fis ->
            val read = fis.read(header)
            if (read < SQLITE_PLAINTEXT_HEADER.size) return false
        }
        return header.contentEquals(SQLITE_PLAINTEXT_HEADER)
    }

    private fun copyFileSynced(src: File, dst: File) {
        val tmp = File(dst.parentFile, "${dst.name}.copy_tmp")
        FileInputStream(src).use { fis ->
            FileOutputStream(tmp).use { fos ->
                val buf = ByteArray(16_384)
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                }
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }
        if (dst.exists()) dst.delete()
        check(tmp.renameTo(dst)) { "Failed creating rollback backup ${dst.name}" }
    }

    private fun deleteSidecarFiles(dbFile: File) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(dbFile.parentFile, "${dbFile.name}$suffix")
            if (sidecar.exists()) sidecar.delete()
        }
    }

    private fun cleanupTempFiles(tmpEncFile: File?, oldPlainFile: File?) {
        tmpEncFile?.takeIf { it.exists() }?.let { secureShredFile(it) }
        oldPlainFile?.takeIf { it.exists() }?.let { secureShredFile(it) }
    }

    private fun secureShredFile(file: File) {
        if (!file.exists()) return
        runCatching {
            val len = file.length()
            if (len > 0L) {
                RandomAccessFile(file, "rws").use { raf ->
                    val zeros = ByteArray(16_384)
                    var rem = len
                    raf.seek(0L)
                    while (rem > 0L) {
                        val n = minOf(rem, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, n)
                        rem -= n
                    }
                    runCatching { raf.fd.sync() }
                    raf.setLength(0L)
                    runCatching { raf.fd.sync() }
                }
            }
        }
        file.delete()
    }
}
