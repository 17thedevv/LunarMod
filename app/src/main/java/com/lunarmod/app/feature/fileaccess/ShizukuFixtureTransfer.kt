package com.lunarmod.app.feature.fileaccess

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserHandle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.system.exitProcess

@Keep
class FixtureTransferService(context: Context) : IFixtureTransfer.Stub() {
    private val appUid = context.applicationInfo.uid
    private val sharedFiles = ShizukuSharedFixtureFiles()

    override fun copyFixture(expectedUid: Int, source: ParcelFileDescriptor, destination: ParcelFileDescriptor): Int {
        ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
            ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
                check(Binder.getCallingUid() == appUid) { "Yêu cầu phải đến từ LunarMod." }
                val uid = Process.myUid()
                check(uid == expectedUid && (uid == SHIZUKU_SHELL_UID || uid == ROOT_UID)) {
                    "UID thực thi của dịch vụ không khớp với phương thức đã chọn."
                }
                val bytes = input.readFixture()
                val fd = destination.fileDescriptor
                try {
                    Os.lseek(fd, 0, OsConstants.SEEK_SET)
                    output.write(bytes)
                    Os.ftruncate(fd, bytes.size.toLong())
                    Os.fsync(fd)
                } catch (failure: Exception) {
                    throw IllegalStateException("Dịch vụ không ghi được tệp mẫu.", failure)
                }
                return uid
            }
        }
    }

    private fun <T> shared(operation: String, action: () -> T): T {
        check(Binder.getCallingUid() == appUid) { "Yêu cầu phải đến từ LunarMod." }
        check(Process.myUid() == SHIZUKU_SHELL_UID) { "Thao tác này cần Shizuku chạy bằng ADB." }
        check(UserHandle.getUserHandleForUid(appUid) == Process.myUserHandle()) {
            "UserService và LunarMod đang chạy trong hai hồ sơ Android khác nhau."
        }
        return try {
            action()
        } catch (failure: ErrnoException) {
            val reason = when (failure.errno) {
                OsConstants.EACCES, OsConstants.EPERM -> "Android từ chối thao tác của UserService"
                OsConstants.ENOENT -> "không tìm thấy tệp hoặc thư mục thử"
                OsConstants.EROFS -> "vùng lưu trữ đang ở chế độ chỉ đọc"
                else -> "thao tác của UserService thất bại"
            }
            throw IllegalStateException("$operation: $reason. ${failure.message}")
        }
    }

    override fun prepareSharedFixture(original: ByteArray): String = shared("Tạo tệp thử") { sharedFiles.prepare(original) }

    override fun checkSharedFixture(id: String): Int = shared("Kiểm tra thư mục thử") {
        sharedFiles.checkDirectory(id)
        Process.myUid()
    }

    override fun sharedFixtureExists(id: String, slot: String): Boolean = shared("Kiểm tra tệp") {
        sharedFiles.exists(id, FixtureFile.valueOf(slot))
    }

    override fun readSharedFixture(id: String, slot: String): ByteArray = shared("Đọc tệp") {
        sharedFiles.read(id, FixtureFile.valueOf(slot))
    }

    override fun writeSharedFixture(id: String, slot: String, bytes: ByteArray) = shared("Ghi tệp") {
        sharedFiles.write(id, FixtureFile.valueOf(slot), bytes)
    }

    override fun createSharedCopyDirectory(id: String) = shared("Tạo thư mục bản sao") { sharedFiles.createCopyDirectory(id) }

    override fun deleteSharedCopy(id: String, slot: String) = shared("Xóa bản sao") {
        sharedFiles.deleteCopy(id, FixtureFile.valueOf(slot))
    }

    override fun destroy() {
        exitProcess(0)
    }
}

internal const val SHIZUKU_SHELL_UID = 2000
internal const val ROOT_UID = 0
internal const val FIXTURE_PERMISSION_REQUEST = 1501

internal enum class ShizukuStatus { OFFLINE, UNSUPPORTED, NEEDS_PERMISSION, DENIED, SHELL, ROOT }

internal fun shizukuStatus(): ShizukuStatus = runCatching {
    when {
        !Shizuku.pingBinder() -> ShizukuStatus.OFFLINE
        Shizuku.getVersion() < 13 -> ShizukuStatus.UNSUPPORTED
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> when (Shizuku.getUid()) {
            SHIZUKU_SHELL_UID -> ShizukuStatus.SHELL
            ROOT_UID -> ShizukuStatus.ROOT
            else -> ShizukuStatus.UNSUPPORTED
        }
        Shizuku.shouldShowRequestPermissionRationale() -> ShizukuStatus.DENIED
        else -> ShizukuStatus.NEEDS_PERMISSION
    }
}.getOrDefault(ShizukuStatus.OFFLINE)

internal class ShizukuFixtureTransfer(private val context: Context) {
    suspend fun <T> withSession(mode: FileBackend, operation: (Session) -> T): T {
        val expectedStatus = when (mode) {
            FileBackend.SHIZUKU -> ShizukuStatus.SHELL
            FileBackend.ROOT -> ShizukuStatus.ROOT
            else -> error("Phương thức này không dùng dịch vụ Shizuku.")
        }
        check(shizukuStatus() == expectedStatus) { "Phiên Shizuku hoặc quyền truy cập đã thay đổi." }
        val serviceArgs = Shizuku.UserServiceArgs(ComponentName(context, FixtureTransferService::class.java))
            .tag("lunarmod-fixture-transfer")
            .processNameSuffix("fixture_transfer")
            .daemon(false)
            .version(4)
        val boundService = CompletableDeferred<IFixtureTransfer>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                boundService.complete(IFixtureTransfer.Stub.asInterface(service))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                boundService.completeExceptionally(IllegalStateException("Shizuku đã ngắt kết nối."))
            }
        }
        try {
            withContext(Dispatchers.Main.immediate) { Shizuku.bindUserService(serviceArgs, connection) }
            val service = withTimeout(8_000) { boundService.await() }
            return operation(Session(service, expectedStatus))
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
            }
        }
    }

    inner class Session(private val service: IFixtureTransfer, private val expectedStatus: ShizukuStatus) {
        var executorUid: Int? = null
            private set

        private fun requireLiveSession() {
            check(shizukuStatus() == expectedStatus && service.asBinder().pingBinder()) {
                "Dịch vụ Shizuku đã ngắt kết nối hoặc bị thu hồi quyền."
            }
        }

        fun prepareSharedFixture(original: ByteArray): String {
            requireLiveSession()
            return service.prepareSharedFixture(original)
        }

        fun sharedTarget(id: String): FileAccessBackend = object : FileAccessBackend {
            override val backupId = "shizuku-shared-$id"

            override fun checkAccess() {
                requireLiveSession()
                val uid = service.checkSharedFixture(id)
                check(uid == SHIZUKU_SHELL_UID) { "UID thực thi của dịch vụ không khớp." }
                executorUid = uid
            }

            override fun exists(file: FixtureFile): Boolean = invoke { service.sharedFixtureExists(id, file.name) }

            override fun read(file: FixtureFile): ByteArray = invoke { requireFixture(service.readSharedFixture(id, file.name)) }

            override fun write(file: FixtureFile, bytes: ByteArray) = invoke {
                service.writeSharedFixture(id, file.name, requireFixture(bytes))
                check(read(file).contentEquals(bytes)) { "Dữ liệu đọc lại qua Shizuku không khớp." }
            }

            override fun createDirectory() = invoke { service.createSharedCopyDirectory(id) }

            override fun deleteCopy(file: FixtureFile) = invoke { service.deleteSharedCopy(id, file.name) }

            private fun <T> invoke(action: () -> T): T {
                requireLiveSession()
                return action()
            }
        }

        fun copy(source: ParcelFileDescriptor, destination: ParcelFileDescriptor) {
            requireLiveSession()
            val expectedUid = if (expectedStatus == ShizukuStatus.ROOT) ROOT_UID else SHIZUKU_SHELL_UID
            val uid = service.copyFixture(expectedUid, source, destination)
            check(uid == expectedUid) {
                "UID thực thi của dịch vụ không khớp với phương thức đã chọn."
            }
            executorUid = uid
        }

        fun <T> withStagingFile(action: (File) -> T): T {
            val file = File.createTempFile("fixture-transfer-", ".tmp", context.cacheDir)
            return try {
                action(file)
            } finally {
                file.delete()
            }
        }
    }
}
