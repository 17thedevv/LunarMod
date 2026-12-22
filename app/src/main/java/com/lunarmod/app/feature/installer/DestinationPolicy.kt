package com.lunarmod.app.feature.installer

import com.lunarmod.resourcekit.ModPackagePaths

enum class DestinationGrantSource {
    SAF_TREE_URI,
    SHIZUKU_USER_SELECTED,
    ROOT_USER_SELECTED,
    LEGACY_MIGRATED,
}

data class AuthorizedDestination(
    val backend: AccessBackend,
    val scopeKey: String,
    val displayPath: String,
    val grantSource: DestinationGrantSource,
)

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

    fun defaultShizukuPath(workspaceId: String): String = "Download/$SHIZUKU_WORKSPACE_PREFIX$workspaceId"
    fun defaultRootPath(workspaceId: String): String = "Download/$ROOT_WORKSPACE_PREFIX$workspaceId"
    fun isVersionDirName(name: String): Boolean = VERSION_DIR_REGEX.matches(name)
}
