package com.lunarmod.app.feature.installer

import com.lunarmod.resourcekit.ModPackagePaths

enum class DestinationGrantSource(val label: String) {
    SAF_TREE_URI("Android SAF (URI được cấp quyền)"),
    SHIZUKU_USER_SELECTED("Đích do người dùng chọn cho Shizuku"),
    ROOT_USER_SELECTED("Đích do người dùng chọn cho Root"),
    INHERITED_FROM_SAF("Kế thừa từ thư mục SAF đã cấp quyền"),
    LEGACY_MIGRATED("Chuyển đổi từ cấu hình cũ"),
}

data class AuthorizedDestination(
    val backend: AccessBackend,
    val scopeKey: String,
    val displayPath: String,
    val grantSource: DestinationGrantSource,
)

/**
 * Resolves, validates, and manages user-authorized destinations per backend without relying on
 * auto-generated UUID workspace folders.
 *
 * Resolution order per backend:
 * - SAF: persisted SAF tree URI granted via Android Document Provider.
 * - SHIZUKU: explicitly user-selected Shizuku destination -> inherited primary-volume SAF destination -> none (NEEDS_SETUP).
 * - ROOT: explicitly user-selected Root destination -> inherited primary-volume SAF destination -> none (NEEDS_SETUP).
 * - WIRELESS_ADB: persisted SAF tree URI -> explicitly user-selected Shizuku destination -> none (NEEDS_SETUP).
 */
internal class AuthorizedDestinationManager(
    private val config: InstallerConfigStore,
    private val safLabelProvider: (String) -> String = { it },
    private val safSharedPathProvider: () -> String? = { null },
) {
    fun resolve(backend: AccessBackend): AuthorizedDestination? = when (backend) {
        AccessBackend.SAF -> {
            val uri = config.safTreeUri?.takeIf { it.isNotBlank() } ?: return null
            AuthorizedDestination(
                backend = AccessBackend.SAF,
                scopeKey = uri,
                displayPath = safLabelProvider(uri),
                grantSource = DestinationGrantSource.SAF_TREE_URI,
            )
        }

        AccessBackend.SHIZUKU -> {
            val explicit = config.shizukuDestinationPath?.takeIf { it.isNotBlank() }
            if (explicit != null) {
                val grantSource = if (explicit.contains(SHIZUKU_WORKSPACE_PREFIX)) {
                    DestinationGrantSource.LEGACY_MIGRATED
                } else {
                    DestinationGrantSource.SHIZUKU_USER_SELECTED
                }
                AuthorizedDestination(AccessBackend.SHIZUKU, explicit, explicit, grantSource)
            } else {
                val inherited = safSharedPathProvider()?.takeIf { it.isNotBlank() } ?: return null
                AuthorizedDestination(
                    backend = AccessBackend.SHIZUKU,
                    scopeKey = inherited,
                    displayPath = inherited,
                    grantSource = DestinationGrantSource.INHERITED_FROM_SAF,
                )
            }
        }

        AccessBackend.ROOT -> {
            val explicit = config.rootDestinationPath?.takeIf { it.isNotBlank() }
            if (explicit != null) {
                val grantSource = if (explicit.contains(ROOT_WORKSPACE_PREFIX)) {
                    DestinationGrantSource.LEGACY_MIGRATED
                } else {
                    DestinationGrantSource.ROOT_USER_SELECTED
                }
                AuthorizedDestination(AccessBackend.ROOT, explicit, explicit, grantSource)
            } else {
                val inherited = safSharedPathProvider()?.takeIf { it.isNotBlank() } ?: return null
                AuthorizedDestination(
                    backend = AccessBackend.ROOT,
                    scopeKey = inherited,
                    displayPath = inherited,
                    grantSource = DestinationGrantSource.INHERITED_FROM_SAF,
                )
            }
        }

        AccessBackend.WIRELESS_ADB -> {
            val uri = config.safTreeUri?.takeIf { it.isNotBlank() }
            if (uri != null) {
                AuthorizedDestination(
                    backend = AccessBackend.WIRELESS_ADB,
                    scopeKey = uri,
                    displayPath = safLabelProvider(uri),
                    grantSource = DestinationGrantSource.SAF_TREE_URI,
                )
            } else {
                val shizukuPath = config.shizukuDestinationPath?.takeIf { it.isNotBlank() } ?: return null
                AuthorizedDestination(
                    backend = AccessBackend.WIRELESS_ADB,
                    scopeKey = shizukuPath,
                    displayPath = shizukuPath,
                    grantSource = DestinationGrantSource.SHIZUKU_USER_SELECTED,
                )
            }
        }
    }

    fun requireAuthorized(backend: AccessBackend): AuthorizedDestination =
        resolve(backend) ?: throw AccessBackendException(
            category = AccessErrorCategory.PERMISSION,
            controlLayer = ControlLayer.BACKEND_ACCESS,
            message = when (backend) {
                AccessBackend.SAF -> "Chưa chọn thư mục đích SAF. Hãy chạm \"Chọn thư mục đích SAF\" trước khi thao tác."
                AccessBackend.SHIZUKU -> "Chưa thiết lập thư mục đích được cấp quyền cho Shizuku. Hãy chọn thư mục đích (hoặc đồng bộ từ SAF) trước khi cài."
                AccessBackend.ROOT -> "Chưa thiết lập thư mục đích được cấp quyền cho Root. Hãy chọn thư mục đích trước khi cài."
                AccessBackend.WIRELESS_ADB -> "ADB Wi-Fi chưa có thư mục đích được cấp quyền (SAF hoặc Shizuku)."
            },
        )

    fun saveDirectDestination(backend: AccessBackend, normalizedRelPath: String): AuthorizedDestination {
        val valid = DestinationPolicy.validateRelativeDestination(normalizedRelPath)
        return when (backend) {
            AccessBackend.SHIZUKU -> {
                config.shizukuDestinationPath = valid
                AuthorizedDestination(backend, valid, valid, DestinationGrantSource.SHIZUKU_USER_SELECTED)
            }
            AccessBackend.ROOT -> {
                config.rootDestinationPath = valid
                AuthorizedDestination(backend, valid, valid, DestinationGrantSource.ROOT_USER_SELECTED)
            }
            else -> throw AccessBackendException(
                category = AccessErrorCategory.IMPLEMENTATION,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Backend ${backend.displayName} không lưu đường dẫn trực tiếp; hãy cấp quyền qua SAF.",
            )
        }
    }

    fun canSyncSafTo(backend: AccessBackend): String? {
        if (backend != AccessBackend.SHIZUKU && backend != AccessBackend.ROOT) return null
        val safRel = safSharedPathProvider()?.takeIf { it.isNotBlank() } ?: return null
        val currentExplicit = when (backend) {
            AccessBackend.SHIZUKU -> config.shizukuDestinationPath
            AccessBackend.ROOT -> config.rootDestinationPath
            else -> null
        }
        return safRel.takeUnless { it.equals(currentExplicit, ignoreCase = true) }
    }

    fun normalizeTransactionDestination(backend: AccessBackend, rawOverride: String): String {
        if ('/' !in rawOverride && LEGACY_UUID_REGEX.matches(rawOverride)) {
            return if (backend == AccessBackend.ROOT) {
                DestinationPolicy.legacyRootPath(rawOverride)
            } else {
                DestinationPolicy.legacyShizukuPath(rawOverride)
            }
        }
        return rawOverride
    }

    private companion object {
        val LEGACY_UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}

/**
 * Layer 1 (LunarMod internal policy) destination validator.
 *
 * Replaces any fixed Download/Documents folder whitelist with a flexible permitted-destination model:
 * any safe relative subdirectory inside user-accessible shared storage (`/storage/emulated/0/...`)
 * is allowed by LunarMod internal policy so long as it is not a bare top-level/system container root
 * and contains no path traversal or unsafe characters.
 *
 * Whether the chosen backend actually holds permission (Layer 2: BACKEND_ACCESS) or whether Android
 * allows the operation at runtime (Layer 3: OS_PROTECTION) is evaluated separately by the backend
 * and OS — never conflated with internal policy rejections.
 */
internal object DestinationPolicy {
    private val VERSION_DIR_REGEX = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?")

    /**
     * Bare shared or Android container roots that hold unrelated user/app directories.
     * LunarMod requires a dedicated child directory so install/prune/restore never operate on a bare root.
     */
    private val BARE_TOP_LEVEL_CONTAINERS = setOf(
        "android",
        "download",
        "documents",
        "dcim",
        "pictures",
        "movies",
        "music",
        "alarms",
        "notifications",
        "ringtones",
        "podcasts",
        "audiobooks",
        "recordings",
        "lost.dir",
    )

    private val BARE_ANDROID_CONTAINERS = setOf(
        "data",
        "obb",
        "media",
        "obj",
    )

    private val SHARED_STORAGE_PREFIXES = listOf(
        "/storage/emulated/0/",
        "/sdcard/",
        "storage/emulated/0/",
        "sdcard/",
    )

    fun validateRelativeDestination(rawPath: String): String {
        val trimmed = rawPath.trim().replace('\\', '/')
        if (trimmed.isEmpty() || '\u0000' in trimmed) {
            throw AccessBackendException(
                category = AccessErrorCategory.IMPLEMENTATION,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Đường dẫn đích không được rỗng hoặc chứa ký tự điều khiển.",
            )
        }

        // Normalize absolute paths inside primary shared storage; reject arbitrary OS system partitions.
        val stripped = stripSharedStoragePrefixOrRejectSystemAbsolute(trimmed)
            .trimEnd('/')

        if (stripped.isEmpty()) {
            throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Không ghi trực tiếp vào thư mục gốc bộ nhớ chia sẻ; hãy chọn một thư mục đích cụ thể.",
            )
        }

        val segments = stripped.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || ':' in it }) {
            throw AccessBackendException(
                category = AccessErrorCategory.IMPLEMENTATION,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Đường dẫn đích chứa phân đoạn không an toàn (path traversal hoặc ký tự cấm): $stripped",
            )
        }

        if (!ModPackagePaths.isSafeRelativePath(stripped)) {
            throw AccessBackendException(
                category = AccessErrorCategory.IMPLEMENTATION,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Đường dẫn đích chứa ký tự không hợp lệ: $stripped",
            )
        }

        // Internal policy guardrail (POLICY_DENIED, NOT SCOPED_STORAGE): require a dedicated subdirectory
        // rather than targeting bare shared/Android container roots directly.
        if (segments.size == 1 && segments[0].lowercase() in BARE_TOP_LEVEL_CONTAINERS) {
            throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Chính sách nội bộ yêu cầu chọn thư mục con cụ thể bên trong ${segments[0]}/ thay vì dùng trực tiếp thư mục gốc ${segments[0]}/.",
            )
        }
        if (segments.size == 2 &&
            segments[0].equals("Android", ignoreCase = true) &&
            segments[1].lowercase() in BARE_ANDROID_CONTAINERS
        ) {
            throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Chính sách nội bộ yêu cầu chọn thư mục con cụ thể bên trong ${segments[0]}/${segments[1]}/ thay vì dùng trực tiếp thư mục gốc chứa nhiều ứng dụng.",
            )
        }

        return stripped
    }

    private fun stripSharedStoragePrefixOrRejectSystemAbsolute(path: String): String {
        if (path == "/storage/emulated/0" || path == "/sdcard") return ""
        for (prefix in SHARED_STORAGE_PREFIXES) {
            if (path.startsWith(prefix, ignoreCase = true)) {
                return path.substring(prefix.length).trimStart('/')
            }
        }
        if (path.startsWith('/')) {
            throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                controlLayer = ControlLayer.INTERNAL_POLICY,
                message = "Chính sách nội bộ chỉ quản lý thư mục đích nằm trong bộ nhớ chia sẻ (/storage/emulated/0/...), không ghi vào phân vùng hệ thống: $path",
            )
        }
        return path
    }

    fun legacyShizukuPath(workspaceId: String): String = "Download/$SHIZUKU_WORKSPACE_PREFIX$workspaceId"
    fun legacyRootPath(workspaceId: String): String = "Download/$ROOT_WORKSPACE_PREFIX$workspaceId"
    fun isVersionDirName(name: String): Boolean = VERSION_DIR_REGEX.matches(name)
}
