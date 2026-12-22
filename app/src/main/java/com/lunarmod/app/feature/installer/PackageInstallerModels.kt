package com.lunarmod.app.feature.installer

import com.lunarmod.resourcekit.ModResourceCategory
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

enum class AccessErrorCategory(val label: String) {
    NONE("Bình thường"),
    PERMISSION("Lỗi phân quyền"),
    SCOPED_STORAGE("Giới hạn Scoped Storage"),
    SELINUX("Bị từ chối bởi chính sách hệ thống / SELinux"),
    FILESYSTEM("Lỗi hệ thống tệp"),
    IMPLEMENTATION("Lỗi xử lý / giao thức"),
}

data class DestinationProbeResult(
    val destinationRelPath: String,
    val canonicalPath: String? = null,
    val reachable: Boolean = false,
    val readable: Boolean = false,
    val writable: Boolean = false,
    val executorUid: Int? = null,
    val existingFileCount: Int = 0,
    val detectedResourceVersions: List<String> = emptyList(),
    val usableSpaceBytes: Long = 0L,
    val errorCategory: AccessErrorCategory = AccessErrorCategory.NONE,
    val errno: Int? = null,
    val message: String = "",
)

data class BackendStatus(
    val backend: AccessBackend,
    val readiness: BackendReadiness,
    val summary: String,
    val detail: String? = null,
    val destinationLabel: String? = null,
    val executorUid: Int? = null,
    val discoveredAdbEndpoint: String? = null,
    val shizukuInstalled: Boolean = false,
    val errorCategory: AccessErrorCategory = AccessErrorCategory.NONE,
    val probe: DestinationProbeResult? = null,
)

enum class InstallStage(val label: String) {
    IDLE(""),
    CHECKING_COMPATIBILITY("Đang kiểm tra tương thích gói…"),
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
    val compatibilityReport: PackageCompatibilityReport? = null,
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

enum class CompatibilitySeverity { OK, WARNING, BLOCKING }

data class CompatibilityCheckItem(
    val id: String,
    val title: String,
    val severity: CompatibilitySeverity,
    val summary: String,
    val details: List<String> = emptyList(),
)

data class ConflictingFileEntry(
    val relativePath: String,
    val ownedByTransactionId: String,
    val ownedByPackTitle: String,
)

data class PackageCompatibilityReport(
    val packId: String,
    val packTitle: String,
    val packSha256: String,
    val detectedVersion: String,
    val targetVersion: String?,
    val entryCount: Int,
    val totalUncompressedBytes: Long,
    val categoryCounts: Map<ModResourceCategory, Int>,
    val detectedHeroIds: List<Int>,
    val checks: List<CompatibilityCheckItem>,
    val missingDependencies: List<String>,
    val conflictsWithInstalled: List<ConflictingFileEntry>,
    val preExistingDestinationFiles: List<String>,
    val protectedInnerEntryCount: Int,
    val backupBytesNeeded: Long,
    val availableBackupBytes: Long,
    val canInstall: Boolean,
    val requiresConflictConfirmation: Boolean,
    val canSuggestMix: Boolean,
)

internal class AccessBackendException(
    val category: AccessErrorCategory,
    message: String,
    val errno: Int? = null,
    cause: Throwable? = null,
) : IllegalStateException("[${category.label}] $message", cause)

class PackageIncompatibleException(
    val report: PackageCompatibilityReport,
) : IllegalStateException(
    report.checks
        .filter { it.severity == CompatibilitySeverity.BLOCKING }
        .joinToString("; ") { "${it.title}: ${it.summary}" }
        .ifBlank { "Gói \"${report.packTitle}\" không vượt qua kiểm tra tương thích." },
)

class PackageConflictException(
    val report: PackageCompatibilityReport,
) : IllegalStateException(
    "Phát hiện ${report.conflictsWithInstalled.size} tệp xung đột với gói đang cài. Chọn \"Cài đè (sao lưu LIFO)\" hoặc trộn bằng Gói Mix.",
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
    fun detectedResourceVersions(): List<String> = emptyList()
}
