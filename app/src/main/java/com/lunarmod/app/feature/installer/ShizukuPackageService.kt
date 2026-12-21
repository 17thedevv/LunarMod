package com.lunarmod.app.feature.installer

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserHandle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.system.exitProcess

internal const val SHIZUKU_WORKSPACE_PREFIX = "LunarMod-Shizuku-Workspace-"
internal const val ROOT_WORKSPACE_PREFIX = "LunarMod-Root-Workspace-"

/**
 * Shizuku UserService for multi-file package install, backup readback, checksum verification,
 * restore, and rollback inside LunarMod-owned shared Download workspaces.
 * Supports Shizuku ADB (UID 2000) and user-authorized Root (UID 0). Never acquires root automatically.
 */
@Keep
class PackageTransferService(context: Context) : IPackageTransfer.Stub() {
    private val appUid = context.applicationInfo.uid
    private val downloads = File("/storage/emulated/0", Environment.DIRECTORY_DOWNLOADS)

    private fun <T> guarded(
        operation: String,
        expectedUid: Int,
        workspacePrefix: String,
        workspaceId: String,
        action: (File) -> T,
    ): T {
        check(Binder.getCallingUid() == appUid) { "Yêu cầu phải đến từ LunarMod." }
        val actualUid = Process.myUid()
        check(actualUid == expectedUid && (actualUid == SHIZUKU_SHELL_UID || actualUid == ROOT_UID)) {
            "UID dịch vụ ($actualUid) không khớp với phương thức yêu cầu ($expectedUid)."
        }
        val expectedPrefix = if (expectedUid == ROOT_UID) ROOT_WORKSPACE_PREFIX else SHIZUKU_WORKSPACE_PREFIX
        require(workspacePrefix == expectedPrefix) { "Tiền tố thư mục đích không khớp phương thức." }
        require(UUID.fromString(workspaceId).toString() == workspaceId) { "Mã thư mục đích không hợp lệ." }
        check(UserHandle.getUserHandleForUid(appUid) == Process.myUserHandle()) {
            "UserService và LunarMod đang chạy ở hai hồ sơ Android khác nhau."
        }
        return try {
            requireDirectory(downloads)
            val workspace = File(downloads, "$workspacePrefix$workspaceId")
            action(workspace)
        } catch (failure: ErrnoException) {
            val reason = when (failure.errno) {
                OsConstants.EACCES, OsConstants.EPERM -> "Android từ chối thao tác của UID $actualUid"
                OsConstants.ENOENT -> "không tìm thấy tệp hoặc thư mục"
                OsConstants.EROFS -> "vùng lưu trữ đang ở chế độ chỉ đọc"
                else -> "lỗi hệ thống tệp (${failure.errno})"
            }
            throw IllegalStateException("$operation: $reason. ${failure.message}")
        }
    }

    override fun checkWorkspace(expectedUid: Int, workspacePrefix: String, workspaceId: String): Int =
        guarded("Kiểm tra vùng cài đặt", expectedUid, workspacePrefix, workspaceId) { workspace ->
            ensureDirectory(workspace)
            Process.myUid()
        }

    override fun fileExists(
        expectedUid: Int,
        workspacePrefix: String,
        workspaceId: String,
        relativePath: String,
    ): Boolean = guarded("Kiểm tra tệp", expectedUid, workspacePrefix, workspaceId) { workspace ->
        val target = resolveSafeFile(workspace, relativePath)
        try {
            requireRegularFile(target)
            true
        } catch (failure: ErrnoException) {
            if (failure.errno == OsConstants.ENOENT || failure.errno == OsConstants.ENOTDIR) false
            else throw failure
        }
    }

    override fun readFileToFd(
        expectedUid: Int,
        workspacePrefix: String,
        workspaceId: String,
        relativePath: String,
        destination: ParcelFileDescriptor,
    ) {
        ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
            guarded("Đọc tệp", expectedUid, workspacePrefix, workspaceId) { workspace ->
                requireDirectory(workspace)
                val target = resolveSafeFile(workspace, relativePath)
                requireRegularFile(target)
                val fd = Os.open(target.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
                try {
                    val stat = Os.fstat(fd)
                    require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L) {
                        "Đích đọc không phải tệp thông thường: $relativePath"
                    }
                    ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd)).use { input ->
                        VerifiedModPayload.copyBounded(input, output, VerifiedModPayload.MAX_BYTES)
                    }
                } finally {
                    Os.close(fd)
                }
            }
        }
    }

    override fun writeFileFromFd(
        expectedUid: Int,
        workspacePrefix: String,
        workspaceId: String,
        relativePath: String,
        source: ParcelFileDescriptor,
        expectedBytes: Long,
    ) {
        ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
            guarded("Ghi tệp", expectedUid, workspacePrefix, workspaceId) { workspace ->
                require(expectedBytes in 0..VerifiedModPayload.MAX_BYTES) {
                    "Dung lượng tệp vượt giới hạn cho phép: $relativePath"
                }
                ensureDirectory(workspace)
                val target = resolveSafeFile(workspace, relativePath)
                val parent = checkNotNull(target.parentFile) { "Đường dẫn không có thư mục cha." }
                ensureParentTree(workspace, relativePath)
                requireDirectory(parent)
                // If target exists, verify it is a regular file (never follow symlinks).
                try {
                    requireRegularFile(target)
                } catch (e: ErrnoException) {
                    if (e.errno != OsConstants.ENOENT) throw e
                }
                val staging = File(parent, ".lunarmod-${UUID.randomUUID()}.tmp")
                val fd = Os.open(
                    staging.path,
                    OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_NOFOLLOW,
                    384, // 0600 where supported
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

    override fun deleteFileAndPrune(
        expectedUid: Int,
        workspacePrefix: String,
        workspaceId: String,
        relativePath: String,
    ): Boolean = guarded("Xóa tệp", expectedUid, workspacePrefix, workspaceId) { workspace ->
        val target = resolveSafeFile(workspace, relativePath)
        val deleted = try {
            requireRegularFile(target)
            Os.remove(target.path)
            true
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT || e.errno == OsConstants.ENOTDIR) false
            else throw e
        }
        var current = target.parentFile
        while (current != null && current != workspace && current.path.startsWith(workspace.path + File.separator)) {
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

    private fun resolveSafeFile(workspace: File, relativePath: String): File {
        require(ModPackagePaths.isSafeRelativePath(relativePath)) { "Đường dẫn không an toàn: $relativePath" }
        val file = File(workspace, relativePath)
        val normalized = file.toPath().normalize()
        val rootPath = workspace.toPath().normalize()
        require(normalized.startsWith(rootPath) && normalized != rootPath) {
            "Đường dẫn vượt khỏi vùng làm việc: $relativePath"
        }
        return file
    }

    private fun ensureParentTree(workspace: File, relativePath: String) {
        val parts = relativePath.split('/')
        var current = workspace
        for (segment in parts.dropLast(1)) {
            current = File(current, segment)
            ensureDirectory(current)
        }
    }

    private fun ensureDirectory(directory: File) {
        try {
            Os.mkdir(directory.path, 448) // 0700 where supported
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EEXIST) throw e
        }
        requireDirectory(directory)
    }

    private fun requireDirectory(directory: File) {
        val stat = Os.lstat(directory.path)
        require(OsConstants.S_ISDIR(stat.st_mode) && directory.canonicalFile == directory.absoluteFile) {
            "Thư mục không hợp lệ hoặc đi qua liên kết: ${directory.name}"
        }
    }

    private fun requireRegularFile(file: File) {
        val stat = Os.lstat(file.path)
        require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L) {
            "Tệp không phải tệp thông thường: ${file.name}"
        }
    }
}

internal class ShizukuPackageClient(private val context: Context) {
    suspend fun openSession(
        backend: AccessBackend,
        workspaceId: String,
    ): PackageFileSession {
        val expectedUid = when (backend) {
            AccessBackend.SHIZUKU -> SHIZUKU_SHELL_UID
            AccessBackend.ROOT -> ROOT_UID
            else -> error("Backend $backend không dùng Shizuku UserService.")
        }
        val expectedStatus = if (expectedUid == ROOT_UID) ShizukuStatus.ROOT else ShizukuStatus.SHELL
        val prefix = if (expectedUid == ROOT_UID) ROOT_WORKSPACE_PREFIX else SHIZUKU_WORKSPACE_PREFIX
        val currentStatus = shizukuStatus()
        check(currentStatus == expectedStatus) {
            when (backend) {
                AccessBackend.ROOT -> "Chưa có dịch vụ Shizuku chạy với Root (UID 0). Trạng thái hiện tại: $currentStatus."
                else -> "Shizuku (ADB / UID 2000) chưa sẵn sàng. Trạng thái hiện tại: $currentStatus."
            }
        }
        val sessionTag = "lunarmod-pkg-$expectedUid-${UUID.randomUUID().toString().take(8)}"
        val serviceArgs = Shizuku.UserServiceArgs(ComponentName(context, PackageTransferService::class.java))
            .tag(sessionTag)
            .processNameSuffix("pkg_transfer_$expectedUid")
            .daemon(false)
            .version(1)
        val deferred = CompletableDeferred<IPackageTransfer>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                deferred.complete(IPackageTransfer.Stub.asInterface(binder))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                deferred.completeExceptionally(IllegalStateException("Shizuku PackageTransferService đã ngắt kết nối."))
            }
        }
        withContext(Dispatchers.Main.immediate) {
            Shizuku.bindUserService(serviceArgs, connection)
        }
        val service = try {
            withTimeout(8_000) { deferred.await() }
        } catch (failure: Exception) {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
            }
            throw failure
        }
        return try {
            val actualUid = service.checkWorkspace(expectedUid, prefix, workspaceId)
            check(actualUid == expectedUid) { "UID thực thi ($actualUid) không khớp ($expectedUid)." }
            BoundSession(
                backend = backend,
                executorUid = actualUid,
                service = service,
                serviceArgs = serviceArgs,
                connection = connection,
                expectedUid = expectedUid,
                workspacePrefix = prefix,
                workspaceId = workspaceId,
            )
        } catch (failure: Exception) {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
            }
            throw failure
        }
    }

    private class BoundSession(
        override val backend: AccessBackend,
        override val executorUid: Int,
        private val service: IPackageTransfer,
        private val serviceArgs: Shizuku.UserServiceArgs,
        private val connection: ServiceConnection,
        private val expectedUid: Int,
        private val workspacePrefix: String,
        private val workspaceId: String,
    ) : PackageFileSession {
        override val destinationKey: String = workspaceId
        override val destinationLabel: String = "Download/$workspacePrefix${workspaceId.take(8)}…"

        private fun requireAlive() {
            check(service.asBinder().pingBinder()) { "Dịch vụ Shizuku đã ngắt kết nối giữa chừng." }
        }

        override fun exists(relativePath: String): Boolean {
            requireAlive()
            return service.fileExists(expectedUid, workspacePrefix, workspaceId, relativePath)
        }

        override fun readToFile(relativePath: String, destination: File): Long {
            requireAlive()
            destination.parentFile?.mkdirs()
            ParcelFileDescriptor.open(
                destination,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY,
            ).use { pfd ->
                service.readFileToFd(expectedUid, workspacePrefix, workspaceId, relativePath, pfd)
            }
            return destination.length()
        }

        override fun writeFromFile(relativePath: String, source: File, expectedBytes: Long) {
            requireAlive()
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                service.writeFileFromFd(expectedUid, workspacePrefix, workspaceId, relativePath, pfd, expectedBytes)
            }
        }

        override fun deleteAndPrune(relativePath: String): Boolean {
            requireAlive()
            return service.deleteFileAndPrune(expectedUid, workspacePrefix, workspaceId, relativePath)
        }

        override fun close() {
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
            } else {
                main.post { runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) } }
            }
        }
    }
}
