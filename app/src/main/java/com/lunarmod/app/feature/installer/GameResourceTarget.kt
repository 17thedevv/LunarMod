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

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
    }
}

internal class GameResourceTarget(
    private val detectClient: () -> GameClientBuild? = { null },
    private val profiles: List<GameResourceProfile> = emptyList(),
) {
    fun inventory(
        backend: AccessBackend,
        session: PackageFileSession?,
        scratchDir: File,
        failure: AccessBackendException? = null,
    ): GameResourceInventory {
        val client = detectClient()
        val base = GameResourceInventory(
            clientVersion = client?.versionName,
            clientVersionCode = client?.versionCode,
            requestedBackend = backend,
            executorBackend = session?.backend,
            executorUid = session?.executorUid,
        )
        return try {
            when {
                failure != null -> base.withFailure(failure)
                session == null -> base
                else -> base.copy(
                    resourceMarkers = session.detectedResourceVersions()
                        .filter(DestinationPolicy::isVersionDirName).distinct().sorted()
                        .map { readMarker(session, it, scratchDir) },
                    extraDirectories = session.detectedExtraDirectories().distinct().sorted(),
                )
            }
        } catch (error: AccessBackendException) {
            base.withFailure(error)
        }
    }

    fun assess(
        report: PackageCompatibilityReport,
        selectedPath: String?,
        session: PackageFileSession?,
        scratchDir: File,
        backend: AccessBackend = session?.backend ?: AccessBackend.SAF,
        accessFailure: AccessBackendException? = null,
    ): PackageCompatibilityReport {
        val inventory = inventory(backend, session, scratchDir, accessFailure)
        val profile = findProfile(report.packSha256, selectedPath)
        val marker = inventory.resourceMarkers.singleOrNull { it.directory == report.detectedVersion }
        val extraRoots = report.payloadPaths.filter { it.startsWith("Extra/") }
            .map { it.split('/', limit = 3)[1] }.distinct()
        val mappingIssue = when {
            !report.packageVerified -> "Gói chưa đạt kiểm tra cấu trúc và toàn vẹn."
            report.archiveTargetPackage != null && report.archiveTargetPackage != PACKAGE_NAME ->
                "Manifest không nhắm tới $PACKAGE_NAME."
            selectedPath != RESOURCE_ROOT -> "Chọn đúng thư mục gốc tài nguyên $RESOURCE_ROOT."
            inventory.accessMessage != null -> inventory.accessMessage
            session == null -> "Chưa đọc được thư mục đích qua backend đã chọn."
            inventory.clientVersion == null -> "Không đọc được định danh client $PACKAGE_NAME."
            marker?.patchVersion == null -> marker?.issue ?: "Thiếu dấu phiên bản Resources/${report.detectedVersion}."
            report.archiveResourceRevision != null && report.archiveResourceRevision != marker.patchVersion ->
                "Bản vá tài nguyên ${marker.patchVersion} khác bản vá ${report.archiveResourceRevision} ghi trong gói."
            !inventory.extraDirectories.containsAll(extraRoots) ->
                "Không tìm thấy cây Extra đã khai báo: ${(extraRoots - inventory.extraDirectories.toSet()).joinToString()}."
            else -> null
        }
        var result = report.copy(gameInventory = inventory).withGameCheck(
            "GAME_TARGET",
            mappingIssue ?: "Đã đối chiếu đích và bản vá ${marker?.patchVersion} từ version.txt.",
            details = report.payloadPaths,
            blocking = mappingIssue != null,
        )
        val authorizationIssue = when {
            profile == null -> "Chưa có hồ sơ xác nhận quyền sửa đổi cho gói và bản client này."
            report.detectedVersion != profile.resourceVersion ||
                report.payloadPaths.toSet() != profile.originalFiles.keys ->
                "Phiên bản hoặc phạm vi tệp không khớp hồ sơ đã xác minh."
            marker?.sha256 != profile.resourceMarkerSha256 -> "Dấu phiên bản tại đích khác hồ sơ đã xác minh."
            profile.extraDirectory != null && profile.extraDirectory !in inventory.extraDirectories ->
                "Chưa xác minh được Extra/${profile.extraDirectory} trong hồ sơ."
            else -> null
        }
        result = result.withGameCheck(
            "GAME_AUTHORIZATION",
            authorizationIssue ?: "Phạm vi ghi khớp hồ sơ ${profile?.authorizationReference}.",
            emptyList(),
            blocking = authorizationIssue != null,
        )
        if (mappingIssue != null || authorizationIssue != null || profile == null || session == null) return result

        val missing = mismatchedFiles(session, profile.externalDependencies, scratchDir)
        return result.withGameCheck(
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
        val marker = readMarker(session, profile.resourceVersion, scratchDir)
        check(marker.patchVersion != null && marker.sha256 == profile.resourceMarkerSha256) {
            "Phiên bản tài nguyên đã thay đổi trong lúc chuẩn bị giao dịch."
        }
    }

    fun findAudioBanks(
        session: PackageFileSession,
        version: String,
        extraDirectories: List<String>,
        labels: List<String>,
    ): Map<String, List<String>> {
        val roots = listOf("Resources/$version/Sound") + extraDirectories
            .filter { '/' !in it && ModPackagePaths.isSafeRelativePath(it) }
            .map { "Extra/$it/Sound_DLC" }
        // These paths match the Android and localized bank directories observed on the VN build.
        val locations = roots.flatMap { root ->
            listOf("$root/Android", "$root/Android/Vietnamese", "$root/Android/English(US)")
        }
        return labels.filter { '/' !in it && ModPackagePaths.isSafeRelativePath(it) }.associateWith { label ->
            val name = if (label.endsWith(".bnk", ignoreCase = true)) label else "$label.bnk"
            locations.map { "$it/$name" }.filter(session::exists)
        }
    }

    private fun GameResourceInventory.withFailure(error: AccessBackendException) = copy(
        controlLayer = error.controlLayer, errorCategory = error.category,
        errno = error.errno, accessMessage = error.message,
    )

    private fun readMarker(session: PackageFileSession, version: String, scratchDir: File): GameResourceMarker {
        val path = "Resources/$version/version.txt"
        val data = try {
            readResourceFile(session, path, scratchDir, MAX_MARKER_BYTES)
        } catch (_: IllegalArgumentException) {
            return GameResourceMarker(version, null, null, null, "$path vượt giới hạn đọc.")
        } ?: return GameResourceMarker(version, null, null, null, "Không tìm thấy $path.")
        val text = data.toString(Charsets.UTF_8).trimEnd('\r', '\n')
        val fields = MARKER.matchEntire(text)?.groupValues
            ?: return GameResourceMarker(version, null, null, null, "$path có định dạng chưa được hỗ trợ.")
        val patch = fields[1]
        if (patch != version && patch.substringBeforeLast('.') != version) {
            return GameResourceMarker(version, null, null, null, "$path báo $patch, khác thư mục $version.")
        }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
        return GameResourceMarker(version, patch, fields[2], sha)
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
        private const val MAX_MARKER_BYTES = 128L
        private val MARKER = Regex("([0-9]+(?:\\.[0-9]+){2,3})\\|([0-9]+)")

        fun readResourceFile(session: PackageFileSession, path: String, cache: File, maxBytes: Long): ByteArray? {
            if (!session.exists(path)) return null
            check(cache.isDirectory || cache.mkdirs()) { "Không tạo được thư mục kiểm tra tài nguyên." }
            val scratch = File.createTempFile("game-resource-", ".bin", cache)
            try {
                val size = session.readToFile(path, scratch, maxBytes)
                check(size == scratch.length() && size in 0..maxBytes) { "Kích thước đọc lại không khớp tại $path." }
                return scratch.readBytes()
            } finally {
                scratch.delete()
            }
        }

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
