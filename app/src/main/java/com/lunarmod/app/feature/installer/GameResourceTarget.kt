package com.lunarmod.app.feature.installer

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import com.lunarmod.resourcekit.ModPackagePaths
import java.io.File

internal data class GameClientBuild(val versionName: String, val versionCode: Long) {
    companion object {
        fun detect(context: Context): GameClientBuild? {
            val info = try {
                context.packageManager.getPackageInfo(GameResourceTarget.PACKAGE_NAME, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return null
            }
            val versionName = info.versionName ?: return null
            return GameClientBuild(versionName, PackageInfoCompat.getLongVersionCode(info))
        }
    }
}

/**
 * A reviewed profile pins an authorized overlay and its baseline to one client build.
 * Archive metadata and Android permissions cannot supply or extend this authorization.
 */
internal data class GameResourceProfile(
    val authorizationReference: String,
    val client: GameClientBuild,
    val resourceVersion: String,
    val resourceMarkerSha256: String,
    val extraDirectory: String?,
    val archiveSha256: String,
    val originalFiles: Map<String, String>,
    val externalDependencies: Map<String, String>,
) {
    init {
        require(authorizationReference.isNotBlank() && DestinationPolicy.isVersionDirName(resourceVersion))
        require(extraDirectory == null || ('/' !in extraDirectory && ModPackagePaths.isSafeRelativePath(extraDirectory)))
        require(originalFiles.isNotEmpty() && originalFiles.keys.intersect(externalDependencies.keys).isEmpty())
        require(SHA256.matches(archiveSha256) && SHA256.matches(resourceMarkerSha256))
        require((originalFiles + externalDependencies).all { (path, sha) ->
            ModPackagePaths.isSafeRelativePath(path) &&
                (path.startsWith("Resources/$resourceVersion/") ||
                    (extraDirectory != null && path.startsWith("Extra/$extraDirectory/"))) &&
                SHA256.matches(sha)
        })
    }

    val resourceMarkerPath: String get() = "Resources/$resourceVersion/version.txt"

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
    }
}

internal class GameResourceTarget(
    private val detectClient: () -> GameClientBuild? = { null },
    private val profiles: List<GameResourceProfile> = emptyList(),
) {
    fun assess(
        report: PackageCompatibilityReport,
        selectedPath: String?,
        session: PackageFileSession?,
        scratchDir: File,
    ): PackageCompatibilityReport {
        val profile = findProfile(report.packSha256, selectedPath)
        val issue = when {
            selectedPath != RESOURCE_ROOT -> "Chọn đúng thư mục gốc tài nguyên $RESOURCE_ROOT."
            profile == null -> "Chưa có hồ sơ xác nhận quyền sửa đổi cho gói và bản client này."
            !report.packageVerified -> "Gói chưa đạt kiểm tra cấu trúc và toàn vẹn."
            report.archiveTargetPackage != null && report.archiveTargetPackage != PACKAGE_NAME ->
                "Manifest không nhắm tới $PACKAGE_NAME."
            report.detectedVersion != profile.resourceVersion ||
                report.payloadPaths.toSet() != profile.originalFiles.keys ->
                "Phiên bản hoặc đường dẫn trong gói không khớp hồ sơ đã xác minh."
            session == null -> "Chưa đọc được thư mục đích qua backend đã chọn."
            profile.resourceVersion !in session.detectedResourceVersions() ->
                "Chưa xác minh được Resources/${profile.resourceVersion} tại đích."
            profile.extraDirectory != null && profile.extraDirectory !in session.detectedExtraDirectories() ->
                "Chưa xác minh được Extra/${profile.extraDirectory} tại đích."
            else -> null
        }
        if (issue != null) return report.withGameCheck("GAME_TARGET", issue, emptyList(), blocking = true)

        checkNotNull(profile)
        checkNotNull(session)
        if (mismatchedFiles(session, mapOf(profile.resourceMarkerPath to profile.resourceMarkerSha256), scratchDir).isNotEmpty()) {
            return report.withGameCheck("GAME_TARGET", "Dấu phiên bản tài nguyên tại đích khác hồ sơ.", emptyList(), blocking = true)
        }
        val missing = mismatchedFiles(session, profile.externalDependencies, scratchDir)
        return report.withGameCheck(
            id = "GAME_DEPENDENCIES",
            summary = if (missing.isEmpty()) "Đã đối chiếu đủ phụ thuộc theo hồ sơ ${profile.authorizationReference}."
            else "Thiếu hoặc sai nội dung của ${missing.size} tệp phụ thuộc.",
            details = missing,
            blocking = missing.isNotEmpty(),
        ).copy(missingDependencies = missing)
    }

    fun requireProfile(archiveSha: String, scope: String?): GameResourceProfile =
        findProfile(archiveSha, scope) ?: throw AccessBackendException(
            AccessErrorCategory.POLICY_DENIED,
            "Chưa có hồ sơ xác nhận quyền sửa đổi đích $scope cho gói và bản client này.",
        )

    fun requireUnchangedTarget(profile: GameResourceProfile, session: PackageFileSession, scratchDir: File) {
        check(detectClient() == profile.client) { "Phiên bản client đã thay đổi trong lúc chuẩn bị giao dịch." }
        check(mismatchedFiles(session, mapOf(profile.resourceMarkerPath to profile.resourceMarkerSha256), scratchDir).isEmpty()) {
            "Phiên bản tài nguyên đã thay đổi trong lúc chuẩn bị giao dịch."
        }
    }

    fun verifyRestore(
        profile: GameResourceProfile,
        record: InstalledPackRecord,
        session: PackageFileSession,
        scratchDir: File,
    ) {
        check(record.resourceVersion == profile.resourceVersion && record.files.size == profile.originalFiles.size &&
            record.files.all { it.existedBefore && profile.originalFiles[it.relativePath] == it.backupSha256 } &&
            record.files.map { it.relativePath }.toSet() == profile.originalFiles.keys
        ) { "Bản ghi sao lưu không khớp hồ sơ gốc đã xác minh." }
        val changed = mismatchedFiles(session, record.files.associate { it.relativePath to it.sha256 }, scratchDir) {
            profile.originalFiles[it]
        }
        check(changed.isEmpty()) { "Tệp đích đã thay đổi từ khi cài: ${changed.take(6).joinToString()}" }
        requireUnchangedTarget(profile, session, scratchDir)
    }

    private fun findProfile(archiveSha: String, scope: String?): GameResourceProfile? {
        if (scope != RESOURCE_ROOT) return null
        val client = detectClient() ?: return null
        return profiles.singleOrNull { it.client == client && it.archiveSha256 == archiveSha }
    }

    private fun mismatchedFiles(
        session: PackageFileSession,
        expected: Map<String, String>,
        scratchDir: File,
        acceptableBackup: (String) -> String? = { null },
    ): List<String> {
        if (expected.isEmpty()) return emptyList()
        check(scratchDir.isDirectory || scratchDir.mkdirs()) { "Không tạo được thư mục kiểm tra tài nguyên." }
        val scratch = File.createTempFile("game-resource-", ".bin", scratchDir)
        try {
            return expected.mapNotNull { (path, sha) ->
                if (!session.exists(path)) return@mapNotNull path
                val size = session.readToFile(path, scratch)
                val actual = UnifiedPackageInstaller.checksumFile(scratch).first
                path.takeUnless { size == scratch.length() && (actual == sha || actual == acceptableBackup(path)) }
            }
        } finally {
            scratch.delete()
        }
    }

    private fun PackageCompatibilityReport.withGameCheck(
        id: String,
        summary: String,
        details: List<String>,
        blocking: Boolean,
    ) = copy(
        checks = checks + CompatibilityCheckItem(
            id, "Đích tài nguyên Liên Quân",
            if (blocking) CompatibilitySeverity.BLOCKING else CompatibilitySeverity.OK,
            summary, details,
        ),
        canInstall = canInstall && !blocking,
        requiresConflictConfirmation = requiresConflictConfirmation && !blocking,
    )

    companion object {
        const val PACKAGE_NAME = "com.garena.game.kgvn"
        const val RESOURCE_ROOT = "Android/data/$PACKAGE_NAME/files"

        fun ownsDestination(path: String?): Boolean {
            val parts = path?.split('/', limit = 4) ?: return false
            return parts.size >= 3 && parts[0].equals("Android", ignoreCase = true) &&
                parts[1].lowercase() in setOf("data", "obb", "media", "obj") &&
                parts[2].equals(PACKAGE_NAME, ignoreCase = true)
        }

        fun forDevice(context: Context): GameResourceTarget =
            GameResourceTarget(detectClient = { GameClientBuild.detect(context) })
    }
}
