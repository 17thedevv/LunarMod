package com.lunarmod.app.feature.installer

import java.io.Closeable
import java.io.File

enum class AccessBackend(val displayName: String) {
    SAF("SAF"),
    SHIZUKU("Shizuku"),
    WIRELESS_ADB("ADB Wi-Fi"),
    ROOT("Root"),
}

enum class BackendReadiness {
    READY,
    NEEDS_PERMISSION,
    NEEDS_SETUP,
    UNAVAILABLE,
}

data class BackendStatus(
    val backend: AccessBackend,
    val readiness: BackendReadiness,
    val summary: String,
    val detail: String? = null,
    val destinationLabel: String? = null,
    val executorUid: Int? = null,
    val discoveredAdbEndpoint: String? = null,
    val shizukuInstalled: Boolean = false,
)

enum class InstallStage(val label: String) {
    IDLE(""),
    VALIDATING("Đang xác minh gói (CRC32 / SHA-256)…"),
    BACKING_UP("Đang sao lưu tệp gốc tại đích…"),
    INSTALLING("Đang cài đặt tệp gói…"),
    VERIFYING("Đang đọc lại và đối chiếu SHA-256…"),
    RESTORING("Đang khôi phục bản gốc…"),
    ROLLING_BACK("Lỗi ghi tệp — đang tự động hoàn tác…"),
}

enum class TransactionState {
    IN_PROGRESS,
    INSTALLED,
    ROLLBACK_FAILED,
}

data class InstalledFileRecord(
    val relativePath: String,
    val bytes: Long,
    val crc32: Long,
    val sha256: String,
    val existedBefore: Boolean,
    val backupSha256: String? = null,
    val backupSizeBytes: Long? = null,
    val backupFileName: String? = null,
)

data class InstalledPackRecord(
    val transactionId: String,
    val packId: String,
    val packTitle: String,
    val packSha256: String,
    val resourceVersion: String,
    val heroIds: List<Int>,
    val backend: AccessBackend,
    val executorUid: Int?,
    val destinationKey: String,
    val destinationLabel: String,
    val installedAtEpochMs: Long,
    val files: List<InstalledFileRecord>,
    val state: TransactionState = TransactionState.INSTALLED,
)

data class InstallOutcome(
    val record: InstalledPackRecord,
    val backedUpFileCount: Int,
    val createdFileCount: Int,
)

data class VerifyOutcome(
    val transactionId: String,
    val packTitle: String,
    val backend: AccessBackend,
    val executorUid: Int?,
    val verifiedCount: Int,
    val missingPaths: List<String>,
    val mismatchedPaths: List<String>,
) {
    val passed: Boolean get() = missingPaths.isEmpty() && mismatchedPaths.isEmpty()
}

data class RestoreOutcome(
    val transactionId: String,
    val packTitle: String,
    val backend: AccessBackend,
    val executorUid: Int?,
    val restoredBackupCount: Int,
    val deletedNewFileCount: Int,
)

internal interface PackageFileSession : Closeable {
    val backend: AccessBackend
    val executorUid: Int?
    val destinationKey: String
    val destinationLabel: String

    fun exists(relativePath: String): Boolean
    fun readToFile(relativePath: String, destination: File): Long
    fun writeFromFile(relativePath: String, source: File, expectedBytes: Long)
    fun deleteAndPrune(relativePath: String): Boolean
}
