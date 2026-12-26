package com.lunarmod.app.feature.installer

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserHandle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import com.google.gson.Gson
import com.lunarmod.app.feature.fileaccess.ROOT_UID
import com.lunarmod.app.feature.fileaccess.SHIZUKU_SHELL_UID
import com.lunarmod.app.feature.fileaccess.ShizukuStatus
import com.lunarmod.app.feature.fileaccess.shizukuStatus
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.system.exitProcess

internal const val SHIZUKU_WORKSPACE_PREFIX = "LunarMod-Shizuku-Workspace-"
internal const val ROOT_WORKSPACE_PREFIX = "LunarMod-Root-Workspace-"

internal data class ClassifiedOsError(
    val controlLayer: ControlLayer,
    val category: AccessErrorCategory,
    val message: String,
)

/**
 * Classifies concrete POSIX errno values returned by the OS at runtime.
 * Never infers SELinux from EACCES/EPERM + Enforcing alone; reports ACCESS_DENIED unless
 * verified SELinux audit evidence exists.
 */
internal fun classifyOsErrno(errno: Int, uid: Int, path: String): ClassifiedOsError = when (errno) {
    13, 1 -> ClassifiedOsError( // EACCES = 13, EPERM = 1 on Linux/Android
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.ACCESS_DENIED,
        message = "Hệ điều hành từ chối truy cập của UID $uid tại $path (errno=$errno / ${if (errno == 13) "EACCES" else "EPERM"}; có thể do phân quyền DAC, chính sách FUSE/Scoped Storage hoặc SELinux — chưa đủ bằng chứng để kết luận riêng SELinux)",
    )
    2 -> ClassifiedOsError( // ENOENT
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.FILESYSTEM,
        message = "Không tìm thấy tệp hoặc thư mục tại $path (ENOENT)",
    )
    28 -> ClassifiedOsError( // ENOSPC
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.FILESYSTEM,
        message = "Bộ nhớ lưu trữ trên thiết bị đã đầy (ENOSPC)",
    )
    30 -> ClassifiedOsError( // EROFS
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.FILESYSTEM,
        message = "Phân vùng lưu trữ đang ở chế độ chỉ đọc (EROFS)",
    )
    40 -> ClassifiedOsError( // ELOOP
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.FILESYSTEM,
        message = "Phát hiện liên kết tượng trưng (symlink) không an toàn tại $path (ELOOP)",
    )
    20, 21 -> ClassifiedOsError( // ENOTDIR, EISDIR
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.FILESYSTEM,
        message = "Xung đột kiểu tệp/thư mục tại $path (errno=$errno)",
    )
    else -> ClassifiedOsError(
        controlLayer = ControlLayer.OS_PROTECTION,
        category = AccessErrorCategory.FILESYSTEM,
        message = "Lỗi hệ thống tệp trên $path (errno=$errno)",
    )
}

/**
 * Shizuku UserService for multi-file package install, backup readback, checksum verification,
 * live access probing, restore, and rollback inside user-permitted storage destinations.
 *
 * Supports Shizuku ADB (UID 2000) and user-authorized Root (UID 0). Enforces path traversal,
 * symlink escape (`O_NOFOLLOW`, `lstat`, canonical path), and authorized-scope checks without
 * bypassing any OS protection or third-party application security mechanism.
 */
@Keep
class PackageTransferService(context: Context) : IPackageTransfer.Stub() {
    private val appUid = context.applicationInfo.uid
    private val sharedStorageRoot = File("/storage/emulated/0")
    private val gson = Gson()

    private fun <T> guarded(
        operation: String,
        expectedUid: Int,
        destinationRelPath: String,
        action: (File, String) -> T,
    ): T {
        if (Binder.getCallingUid() != appUid || UserHandle.getUserHandleForUid(appUid) != Process.myUserHandle()) {
            throw IllegalStateException("[${ControlLayer.BACKEND_ACCESS.name}:${AccessErrorCategory.PERMISSION.name}] Yêu cầu phải đến từ LunarMod.")
        }
        val actualUid = Process.myUid()
        if (actualUid != expectedUid || (actualUid != SHIZUKU_SHELL_UID && actualUid != ROOT_UID)) {
            throw IllegalStateException(
                "[${ControlLayer.BACKEND_ACCESS.name}:${AccessErrorCategory.PERMISSION.name}] UID dịch vụ ($actualUid) không khớp với phương thức yêu cầu ($expectedUid).",
            )
        }
        val normalized = try {
            DestinationPolicy.validateRelativeDestination(destinationRelPath)
        } catch (e: AccessBackendException) {
            throw IllegalStateException("[${e.controlLayer.name}:${e.category.name}] ${e.message}")
        }
        return try {
            requireDirectory(sharedStorageRoot)
            val destination = File(sharedStorageRoot, normalized)
            action(destination, normalized)
        } catch (e: AccessBackendException) {
            throw IllegalStateException("[${e.controlLayer.name}:${e.category.name}] $operation: ${e.message}")
        } catch (failure: ErrnoException) {
            val classified = classifyOsErrno(failure.errno, actualUid, normalized)
            throw IllegalStateException(
                "[${classified.controlLayer.name}:${classified.category.name}:${failure.errno}] $operation: ${failure.message} (${classified.message})",
            )
        }
    }

    override fun checkDestination(expectedUid: Int, destinationRelPath: String, createIfMissing: Boolean): Int =
        guarded("Kiểm tra đích cài đặt", expectedUid, destinationRelPath) { _, normalized ->
            if (createIfMissing && !GameResourceTarget.ownsDestination(normalized)) {
                ensureDestinationTree(normalized)
            } else {
                verifyExistingDestinationTree(normalized)
            }
            Process.myUid()
        }

    override fun probeDestination(
        expectedUid: Int,
        destinationRelPath: String,
        createIfMissing: Boolean,
        verifyWrite: Boolean,
    ): String {
        val actualUid = Process.myUid()
        if (Binder.getCallingUid() != appUid || UserHandle.getUserHandleForUid(appUid) != Process.myUserHandle()) {
            return gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = destinationRelPath,
                    executorUid = actualUid,
                    controlLayer = ControlLayer.BACKEND_ACCESS,
                    errorCategory = AccessErrorCategory.PERMISSION,
                    message = "Yêu cầu không đến từ LunarMod.",
                ),
            )
        }
        if (actualUid != expectedUid || (actualUid != SHIZUKU_SHELL_UID && actualUid != ROOT_UID)) {
            return gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = destinationRelPath,
                    executorUid = actualUid,
                    controlLayer = ControlLayer.BACKEND_ACCESS,
                    errorCategory = AccessErrorCategory.PERMISSION,
                    message = "UID dịch vụ ($actualUid) không khớp yêu cầu ($expectedUid).",
                ),
            )
        }
        val normalized = try {
            DestinationPolicy.validateRelativeDestination(destinationRelPath)
        } catch (e: AccessBackendException) {
            return gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = destinationRelPath,
                    executorUid = actualUid,
                    controlLayer = e.controlLayer,
                    errorCategory = e.category,
                    message = e.message.orEmpty(),
                ),
            )
        }
        return try {
            requireDirectory(sharedStorageRoot)
            val gameScope = GameResourceTarget.ownsDestination(normalized)
            val destination = if (createIfMissing && verifyWrite && !gameScope) {
                ensureDestinationTree(normalized)
            } else {
                verifyExistingDestinationTree(normalized)
            }
            val statFs = Os.statvfs(destination.path)
            val usableBytes = statFs.f_bavail * statFs.f_frsize
            val canonical = destination.canonicalPath
            val fd = Os.open(
                destination.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0,
            )
            try {
                if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) {
                    throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Đích không còn là thư mục: $normalized.")
                }
            } finally {
                Os.close(fd)
            }
            if (destination.list() == null) {
                throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không liệt kê được $normalized.")
            }
            val (fileCount, versions) = scanDestinationMetadata(destination, scanFiles = !gameScope)
            val extra = safeSubdirectories(File(destination, "Extra"))
            if (!verifyWrite || gameScope) {
                return gson.toJson(DestinationProbeResult(
                    destinationRelPath = normalized,
                    canonicalPath = canonical,
                    reachable = true,
                    readable = true,
                    executorUid = actualUid,
                    existingFileCount = fileCount,
                    detectedResourceVersions = versions,
                    detectedExtraDirectories = extra,
                    usableSpaceBytes = usableBytes,
                    message = "Đã liệt kê thư mục qua UID $actualUid tại $normalized. Chưa kiểm thử ghi.",
                ))
            }

            val probeFile = File(destination, ".lunarmod-probe-${UUID.randomUUID()}.tmp")
            val probePayload = "lunarmod-probe-$actualUid".toByteArray(Charsets.UTF_8)
            var writeVerified = false
            var writeErrorLayer = ControlLayer.NONE
            var writeErrorCategory = AccessErrorCategory.NONE
            var writeErrno: Int? = null
            var writeErrorMsg: String? = null
            try {
                val probeFd = Os.open(
                    probeFile.path,
                    OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_NOFOLLOW,
                    384,
                )
                try {
                    try {
                        val written = Os.write(probeFd, probePayload, 0, probePayload.size)
                        check(written == probePayload.size) { "Ghi kiểm thử không đủ byte." }
                        Os.fsync(probeFd)
                    } finally {
                        Os.close(probeFd)
                    }
                    val rfd = Os.open(probeFile.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
                    try {
                        val buf = ByteArray(probePayload.size)
                        val read = Os.read(rfd, buf, 0, buf.size)
                        writeVerified = read == probePayload.size && buf.contentEquals(probePayload)
                    } finally {
                        Os.close(rfd)
                    }
                } finally {
                    Os.remove(probeFile.path)
                }
            } catch (writeFailure: ErrnoException) {
                val classified = classifyOsErrno(writeFailure.errno, actualUid, normalized)
                writeErrorLayer = classified.controlLayer
                writeErrorCategory = classified.category
                writeErrno = writeFailure.errno
                writeErrorMsg = "Phép thử ghi tại $normalized: ${writeFailure.message}. ${classified.message}"
            }

            gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = normalized,
                    canonicalPath = canonical,
                    reachable = true,
                    readable = true,
                    writable = writeVerified && writeErrorMsg == null,
                    executorUid = actualUid,
                    existingFileCount = fileCount,
                    detectedResourceVersions = versions,
                    detectedExtraDirectories = extra,
                    usableSpaceBytes = usableBytes,
                    controlLayer = when {
                        writeErrorLayer != ControlLayer.NONE -> writeErrorLayer
                        writeVerified -> ControlLayer.NONE
                        else -> ControlLayer.OS_PROTECTION
                    },
                    errorCategory = when {
                        writeErrorCategory != AccessErrorCategory.NONE -> writeErrorCategory
                        writeVerified -> AccessErrorCategory.NONE
                        else -> AccessErrorCategory.FILESYSTEM
                    },
                    errno = writeErrno,
                    message = when {
                        writeErrorMsg != null -> writeErrorMsg
                        writeVerified -> "Truy cập đọc/ghi thực tế thành công với UID $actualUid tại $normalized."
                        else -> "Đọc lại tệp kiểm thử không khớp tại $normalized."
                    },
                ),
            )
        } catch (e: AccessBackendException) {
            gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = normalized,
                    executorUid = actualUid,
                    controlLayer = e.controlLayer,
                    errorCategory = e.category,
                    errno = e.errno,
                    message = e.message.orEmpty(),
                ),
            )
        } catch (failure: ErrnoException) {
            val classified = classifyOsErrno(failure.errno, actualUid, normalized)
            gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = normalized,
                    executorUid = actualUid,
                    controlLayer = classified.controlLayer,
                    errorCategory = classified.category,
                    errno = failure.errno,
                    message = classified.message,
                ),
            )
        } catch (failure: Exception) {
            gson.toJson(
                DestinationProbeResult(
                    destinationRelPath = normalized,
                    executorUid = actualUid,
                    controlLayer = ControlLayer.INTERNAL_POLICY,
                    errorCategory = AccessErrorCategory.IMPLEMENTATION,
                    message = failure.message ?: "Lỗi không xác định khi kiểm tra đích.",
                ),
            )
        }
    }

    override fun fileExists(expectedUid: Int, destinationRelPath: String, relativePath: String): Boolean =
        guarded("Kiểm tra tệp", expectedUid, destinationRelPath) { _, normalized ->
            val destination = verifyExistingDestinationTree(normalized)
            val target = resolveSafeFile(destination, relativePath)
            try {
                verifyParentTree(destination, relativePath)
                requireRegularFile(target)
                true
            } catch (failure: ErrnoException) {
                if (failure.errno == OsConstants.ENOENT || failure.errno == OsConstants.ENOTDIR) false
                else throw failure
            }
        }

    override fun readFileToFd(
        expectedUid: Int,
        destinationRelPath: String,
        relativePath: String,
        destinationFd: ParcelFileDescriptor,
        maxBytes: Long,
    ) {
        ParcelFileDescriptor.AutoCloseOutputStream(destinationFd).use { output ->
            guarded("Đọc tệp", expectedUid, destinationRelPath) { _, normalized ->
                require(maxBytes in 1..VerifiedModPayload.MAX_BYTES) { "Giới hạn đọc không hợp lệ." }
                val destination = verifyExistingDestinationTree(normalized)
                val target = resolveSafeFile(destination, relativePath)
                verifyParentTree(destination, relativePath)
                requireRegularFile(target)
                val fd = Os.open(target.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
                try {
                    val stat = Os.fstat(fd)
                    if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_nlink != 1L) {
                        throw AccessBackendException(
                            AccessErrorCategory.FILESYSTEM,
                            "Đích đọc không phải tệp thông thường: $relativePath",
                            ControlLayer.OS_PROTECTION,
                        )
                    }
                    ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd)).use { input ->
                        VerifiedModPayload.copyBounded(input, output, maxBytes)
                    }
                } finally {
                    Os.close(fd)
                }
            }
        }
    }

    override fun writeFileFromFd(
        expectedUid: Int,
        destinationRelPath: String,
        relativePath: String,
        source: ParcelFileDescriptor,
        expectedBytes: Long,
    ) {
        ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
            guarded("Ghi tệp", expectedUid, destinationRelPath) { _, normalized ->
                require(expectedBytes in 0..VerifiedModPayload.MAX_BYTES) {
                    "Dung lượng tệp vượt giới hạn cho phép: $relativePath"
                }
                val gameScope = GameResourceTarget.ownsDestination(normalized)
                val destination = if (gameScope) verifyExistingDestinationTree(normalized) else ensureDestinationTree(normalized)
                val target = resolveSafeFile(destination, relativePath)
                val parent = checkNotNull(target.parentFile) { "Đường dẫn không có thư mục cha." }
                if (gameScope) verifyParentTree(destination, relativePath) else ensureParentTree(destination, relativePath)
                requireDirectory(parent)
                try {
                    requireRegularFile(target)
                } catch (e: ErrnoException) {
                    if (gameScope || e.errno != OsConstants.ENOENT) throw e
                }
                val staging = File(parent, ".lunarmod-${UUID.randomUUID()}.tmp")
                val fd = Os.open(
                    staging.path,
                    OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_NOFOLLOW,
                    384,
                )
                try {
                    var total = 0L
                    try {
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= expectedBytes) { "Dữ liệu vượt quá kích thước khai báo: $relativePath" }
                            var offset = 0
                            while (offset < n) {
                                val written = Os.write(fd, buffer, offset, n - offset)
                                check(written > 0) { "Không ghi hết dữ liệu cho $relativePath." }
                                offset += written
                            }
                        }
                        check(total == expectedBytes) { "Thiếu dữ liệu khi ghi $relativePath ($total/$expectedBytes)." }
                        Os.fsync(fd)
                    } finally {
                        Os.close(fd)
                    }
                    Os.rename(staging.path, target.path)
                } finally {
                    runCatching { Os.remove(staging.path) }
                }
            }
        }
    }

    override fun deleteFileAndPrune(expectedUid: Int, destinationRelPath: String, relativePath: String): Boolean =
        guarded("Xóa tệp", expectedUid, destinationRelPath) { destination, normalized ->
            verifyExistingDestinationTree(normalized)
            val target = resolveSafeFile(destination, relativePath)
            val deleted = try {
                verifyParentTree(destination, relativePath)
                requireRegularFile(target)
                Os.remove(target.path)
                true
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENOTDIR) false
                else throw e
            }
            var current = target.parentFile
            while (current != null && current != destination && current.path.startsWith(destination.path + File.separator)) {
                val remaining = current.list()
                if (remaining != null && remaining.isEmpty()) {
                    runCatching { Os.remove(current.path) }
                    current = current.parentFile
                } else {
                    break
                }
            }
            deleted
        }

    override fun destroy() {
        exitProcess(0)
    }

    private fun scanDestinationMetadata(root: File, scanFiles: Boolean): Pair<Int, List<String>> {
        var count = 0
        val versions = safeSubdirectories(File(root, "Resources")).filter(DestinationPolicy::isVersionDirName)
        fun walk(dir: File, depth: Int) {
            if (depth > 8 || count >= 5_000) return
            dir.listFiles()?.forEach { child ->
                val stat = runCatching { Os.lstat(child.path) }.getOrNull() ?: return@forEach
                if (OsConstants.S_ISDIR(stat.st_mode)) walk(child, depth + 1)
                else if (OsConstants.S_ISREG(stat.st_mode)) count++
            }
        }
        if (scanFiles) walk(root, 0)
        return count to versions
    }

    private fun safeSubdirectories(root: File): List<String> {
        if (runCatching { requireDirectory(root) }.isFailure) return emptyList()
        return root.listFiles().orEmpty().filter { runCatching { requireDirectory(it) }.isSuccess }
            .map { it.name }.sorted()
    }

    private fun verifyExistingDestinationTree(normalizedRelPath: String): File {
        var current = sharedStorageRoot
        for (segment in normalizedRelPath.split('/')) {
            current = File(current, segment)
            requireDirectory(current)
        }
        return current
    }

    private fun ensureDestinationTree(normalizedRelPath: String): File {
        val segments = normalizedRelPath.split('/')
        var current = sharedStorageRoot
        for ((index, segment) in segments.withIndex()) {
            current = File(current, segment)
            // Never attempt mkdir on top-level Android/data/obb containers; require them to exist already.
            val isSystemContainerAncestor = index == 0 && segment.equals("Android", ignoreCase = true) ||
                (index == 1 && segments[0].equals("Android", ignoreCase = true) && segment.lowercase() in setOf("data", "obb", "media", "obj"))
            if (isSystemContainerAncestor) {
                requireDirectory(current)
            } else {
                ensureDirectory(current)
            }
        }
        return current
    }

    private fun resolveSafeFile(destination: File, relativePath: String): File {
        if (!ModPackagePaths.isSafeRelativePath(relativePath)) {
            throw AccessBackendException(
                AccessErrorCategory.IMPLEMENTATION,
                "Đường dẫn tệp không an toàn: $relativePath",
                ControlLayer.INTERNAL_POLICY,
            )
        }
        val file = File(destination, relativePath)
        val normalized = file.toPath().normalize()
        val rootPath = destination.toPath().normalize()
        if (!normalized.startsWith(rootPath) || normalized == rootPath) {
            throw AccessBackendException(
                AccessErrorCategory.IMPLEMENTATION,
                "Đường dẫn vượt khỏi phạm vi thư mục đích được cấp quyền: $relativePath",
                ControlLayer.INTERNAL_POLICY,
            )
        }
        return file
    }

    private fun ensureParentTree(destination: File, relativePath: String) {
        val parts = relativePath.split('/')
        var current = destination
        for (segment in parts.dropLast(1)) {
            current = File(current, segment)
            ensureDirectory(current)
        }
    }

    private fun verifyParentTree(destination: File, relativePath: String) {
        var current = destination
        for (segment in relativePath.split('/').dropLast(1)) {
            current = File(current, segment)
            requireDirectory(current)
        }
    }

    private fun ensureDirectory(directory: File) {
        try {
            requireDirectory(directory)
            return
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.ENOENT) throw e
        }
        try {
            Os.mkdir(directory.path, 448)
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EEXIST) throw e
        }
        requireDirectory(directory)
    }

    private fun requireDirectory(directory: File) {
        val stat = Os.lstat(directory.path)
        if (!OsConstants.S_ISDIR(stat.st_mode) || directory.canonicalFile != directory.absoluteFile) {
            throw AccessBackendException(
                AccessErrorCategory.FILESYSTEM,
                "Thư mục không hợp lệ hoặc đi qua liên kết tượng trưng (symlink): ${directory.name}",
                ControlLayer.OS_PROTECTION,
            )
        }
    }

    private fun requireRegularFile(file: File) {
        val stat = Os.lstat(file.path)
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_nlink != 1L) {
            throw AccessBackendException(
                AccessErrorCategory.FILESYSTEM,
                "Tệp không phải tệp thông thường hoặc có hardlink/symlink: ${file.name}",
                ControlLayer.OS_PROTECTION,
            )
        }
    }
}

/**
 * Manages reusable Shizuku UserService connections for UID 2000 (Shizuku ADB) and UID 0 (Root),
 * invalidating cached bindings automatically on binder death and rebinding safely with unique tags.
 */
internal class ShizukuPackageClient(private val context: Context) {
    private data class LiveBinding(
        val expectedUid: Int,
        val service: IPackageTransfer,
        val args: Shizuku.UserServiceArgs,
        val connection: ServiceConnection,
    ) {
        fun isAlive(): Boolean = runCatching { service.asBinder().pingBinder() }.getOrDefault(false)
    }

    private val app = context.applicationContext
    private val gson = Gson()
    private val bindMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bindings = HashMap<Int, LiveBinding>()

    init {
        runCatching {
            Shizuku.addBinderDeadListener {
                mainHandler.post { invalidateAllBindings() }
            }
        }
    }

    suspend fun probeDestination(
        backend: AccessBackend,
        destinationRelPath: String,
        createIfMissing: Boolean = false,
        verifyWrite: Boolean = true,
    ): DestinationProbeResult {
        val expectedUid = expectedUidFor(backend)
        return try {
            val normalized = DestinationPolicy.validateRelativeDestination(destinationRelPath)
            val binding = getOrBind(backend, expectedUid)
            val rawJson = withContext(Dispatchers.IO) {
                binding.service.probeDestination(expectedUid, normalized, createIfMissing, verifyWrite)
            }
            gson.fromJson(rawJson, DestinationProbeResult::class.java)
        } catch (e: AccessBackendException) {
            DestinationProbeResult(
                destinationRelPath = destinationRelPath,
                executorUid = if (shizukuStatus() == ShizukuStatus.SHELL) SHIZUKU_SHELL_UID else null,
                controlLayer = e.controlLayer,
                errorCategory = e.category,
                errno = e.errno,
                message = e.message.orEmpty(),
            )
        } catch (e: Exception) {
            invalidateBinding(expectedUid)
            val (layer, category, msg) = parseRemoteError(e)
            DestinationProbeResult(
                destinationRelPath = destinationRelPath,
                controlLayer = layer,
                errorCategory = category,
                message = msg,
            )
        }
    }

    suspend fun openSession(
        backend: AccessBackend,
        destinationRelPath: String,
        createIfMissing: Boolean = true,
        requireWrite: Boolean = true,
    ): PackageFileSession {
        val expectedUid = expectedUidFor(backend)
        val normalized = DestinationPolicy.validateRelativeDestination(destinationRelPath)
        val binding = getOrBind(backend, expectedUid)
        val verifyWrite = requireWrite && !GameResourceTarget.ownsDestination(normalized)
        val probeJson = try {
            withContext(Dispatchers.IO) {
                binding.service.probeDestination(expectedUid, normalized, createIfMissing, verifyWrite)
            }
        } catch (failure: Exception) {
            invalidateBinding(expectedUid)
            val (layer, category, msg) = parseRemoteError(failure)
            throw AccessBackendException(category, msg, layer, cause = failure)
        }
        val probe = gson.fromJson(probeJson, DestinationProbeResult::class.java)
        val accessOk = probe.reachable && probe.readable && (!verifyWrite || probe.writable)
        if (!accessOk) {
            val cat = probe.errorCategory.takeIf { it != AccessErrorCategory.NONE } ?: AccessErrorCategory.FILESYSTEM
            val layer = probe.controlLayer.takeIf { it != ControlLayer.NONE } ?: cat.defaultLayer
            throw AccessBackendException(
                category = cat,
                message = probe.message.ifBlank { "Không thể truy cập đích $normalized qua UID $expectedUid." },
                controlLayer = layer,
                errno = probe.errno,
            )
        }
        return PooledSession(
            backend = backend,
            executorUid = probe.executorUid ?: expectedUid,
            service = binding.service,
            expectedUid = expectedUid,
            destinationRelPath = probe.destinationRelPath,
            cachedVersions = probe.detectedResourceVersions,
            cachedExtraDirectories = probe.detectedExtraDirectories,
            onFatalError = { invalidateBinding(expectedUid) },
        )
    }

    fun shutdown() {
        invalidateAllBindings()
    }

    private fun expectedUidFor(backend: AccessBackend): Int = when (backend) {
        AccessBackend.SHIZUKU -> SHIZUKU_SHELL_UID
        AccessBackend.ROOT -> ROOT_UID
        else -> throw AccessBackendException(
            AccessErrorCategory.IMPLEMENTATION,
            "Backend $backend không dùng Shizuku UserService.",
            ControlLayer.INTERNAL_POLICY,
        )
    }

    private suspend fun getOrBind(backend: AccessBackend, expectedUid: Int): LiveBinding = bindMutex.withLock {
        val expectedStatus = if (expectedUid == ROOT_UID) ShizukuStatus.ROOT else ShizukuStatus.SHELL
        val currentStatus = shizukuStatus()
        if (currentStatus != expectedStatus) {
            invalidateBindingLocked(expectedUid)
            val msg = when (backend) {
                AccessBackend.ROOT -> "Chưa có dịch vụ Shizuku chạy với Root (UID 0). Trạng thái hiện tại: $currentStatus."
                else -> "Shizuku (ADB / UID 2000) chưa sẵn sàng. Trạng thái hiện tại: $currentStatus."
            }
            throw AccessBackendException(AccessErrorCategory.PERMISSION, msg, ControlLayer.BACKEND_ACCESS)
        }
        val existing = bindings[expectedUid]
        if (existing != null && existing.isAlive()) {
            return@withLock existing
        }
        invalidateBindingLocked(expectedUid)

        val sessionTag = "lunarmod-pkg-$expectedUid-${UUID.randomUUID().toString().take(8)}"
        val args = Shizuku.UserServiceArgs(ComponentName(app, PackageTransferService::class.java))
            .tag(sessionTag)
            .processNameSuffix("pkg_transfer_$expectedUid")
            .daemon(false)
            .version(5)
        val deferred = CompletableDeferred<IPackageTransfer>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                deferred.complete(IPackageTransfer.Stub.asInterface(binder))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                deferred.completeExceptionally(
                    AccessBackendException(
                        AccessErrorCategory.PERMISSION,
                        "Shizuku PackageTransferService đã ngắt kết nối.",
                        ControlLayer.BACKEND_ACCESS,
                    ),
                )
                mainHandler.post { invalidateBinding(expectedUid) }
            }
        }
        withContext(Dispatchers.Main.immediate) {
            Shizuku.bindUserService(args, connection)
        }
        val service = try {
            withTimeout(8_000) { deferred.await() }
        } catch (failure: Exception) {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                runCatching { Shizuku.unbindUserService(args, connection, true) }
            }
            if (failure is AccessBackendException) throw failure
            throw AccessBackendException(
                AccessErrorCategory.PERMISSION,
                "Không kết nối được Shizuku UserService (UID $expectedUid): ${failure.message}",
                ControlLayer.BACKEND_ACCESS,
                cause = failure,
            )
        }
        LiveBinding(expectedUid, service, args, connection).also { bindings[expectedUid] = it }
    }

    private fun invalidateBinding(expectedUid: Int) {
        val removed = synchronized(bindings) { bindings.remove(expectedUid) } ?: return
        unbindOnMain(removed)
    }

    private fun invalidateBindingLocked(expectedUid: Int) {
        val removed = synchronized(bindings) { bindings.remove(expectedUid) } ?: return
        unbindOnMain(removed)
    }

    private fun invalidateAllBindings() {
        val all = synchronized(bindings) {
            bindings.values.toList().also { bindings.clear() }
        }
        all.forEach(::unbindOnMain)
    }

    private fun unbindOnMain(binding: LiveBinding) {
        val task = Runnable { runCatching { Shizuku.unbindUserService(binding.args, binding.connection, true) } }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else mainHandler.post(task)
    }

    private fun parseRemoteError(error: Throwable): Triple<ControlLayer, AccessErrorCategory, String> {
        val raw = error.message.orEmpty()
        val tagged = Regex("^\\[([A-Z_]+):([A-Z_]+)]\\s*(.*)$").find(raw)
        if (tagged != null) {
            val layer = ControlLayer.entries.firstOrNull { it.name == tagged.groupValues[1] } ?: ControlLayer.INTERNAL_POLICY
            val cat = AccessErrorCategory.entries.firstOrNull { it.name == tagged.groupValues[2] } ?: AccessErrorCategory.IMPLEMENTATION
            return Triple(layer, cat, tagged.groupValues[3].ifBlank { raw })
        }
        val simple = Regex("^\\[([A-Z_]+)]\\s*(.*)$").find(raw)
        if (simple != null) {
            val cat = AccessErrorCategory.entries.firstOrNull { it.name == simple.groupValues[1] } ?: AccessErrorCategory.IMPLEMENTATION
            return Triple(cat.defaultLayer, cat, simple.groupValues[2].ifBlank { raw })
        }
        return Triple(ControlLayer.INTERNAL_POLICY, AccessErrorCategory.IMPLEMENTATION, raw.ifBlank { error::class.java.simpleName })
    }

    private class PooledSession(
        override val backend: AccessBackend,
        override val executorUid: Int,
        private val service: IPackageTransfer,
        private val expectedUid: Int,
        private val destinationRelPath: String,
        private val cachedVersions: List<String>,
        private val cachedExtraDirectories: List<String>,
        private val onFatalError: () -> Unit,
    ) : PackageFileSession {
        override val destinationKey: String = destinationRelPath
        override val destinationLabel: String = destinationRelPath

        private fun <T> call(block: () -> T): T {
            if (!service.asBinder().pingBinder()) {
                onFatalError()
                throw AccessBackendException(
                    AccessErrorCategory.PERMISSION,
                    "Dịch vụ Shizuku đã ngắt kết nối giữa chừng.",
                    ControlLayer.BACKEND_ACCESS,
                )
            }
            return try {
                block()
            } catch (e: Exception) {
                val raw = e.message.orEmpty()
                val tagged = Regex("^\\[([A-Z_]+):([A-Z_]+)(?::(\\d+))?]\\s*(.*)$").find(raw)
                if (tagged != null) {
                    val layer = ControlLayer.entries.firstOrNull { it.name == tagged.groupValues[1] } ?: ControlLayer.INTERNAL_POLICY
                    val cat = AccessErrorCategory.entries.firstOrNull { it.name == tagged.groupValues[2] } ?: AccessErrorCategory.IMPLEMENTATION
                    throw AccessBackendException(
                        cat, tagged.groupValues[4].ifBlank { raw }, layer,
                        errno = tagged.groupValues[3].toIntOrNull(), cause = e,
                    )
                }
                if (!service.asBinder().pingBinder()) onFatalError()
                throw e
            }
        }

        override fun exists(relativePath: String): Boolean = call {
            service.fileExists(expectedUid, destinationRelPath, relativePath)
        }

        override fun readToFile(relativePath: String, destination: File, maxBytes: Long): Long = call {
            destination.parentFile?.mkdirs()
            ParcelFileDescriptor.open(
                destination,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY,
            ).use { pfd ->
                service.readFileToFd(expectedUid, destinationRelPath, relativePath, pfd, maxBytes)
            }
            destination.length()
        }

        override fun writeFromFile(relativePath: String, source: File, expectedBytes: Long) = call {
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                service.writeFileFromFd(expectedUid, destinationRelPath, relativePath, pfd, expectedBytes)
            }
        }

        override fun deleteAndPrune(relativePath: String): Boolean = call {
            service.deleteFileAndPrune(expectedUid, destinationRelPath, relativePath)
        }

        override fun detectedResourceVersions(): List<String> = cachedVersions
        override fun detectedExtraDirectories(): List<String> = cachedExtraDirectories

        override fun close() = Unit
    }
}
