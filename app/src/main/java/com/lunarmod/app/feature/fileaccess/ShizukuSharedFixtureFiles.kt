package com.lunarmod.app.feature.fileaccess

import android.os.Environment
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.UUID

internal const val SHIZUKU_FIXTURE_PREFIX = "LunarMod-Shizuku-"

/** Used only by the shell-UID UserService. Paths are assembled from fixture identifiers. */
internal class ShizukuSharedFixtureFiles {
    // The shell UserService cannot call the app-attributed storage-volume lookup in Environment.
    // The service rejects secondary profiles before using this primary shared-storage path.
    private val downloads = File("/storage/emulated/0", Environment.DIRECTORY_DOWNLOADS)

    fun prepare(original: ByteArray): String {
        requireFixture(original)
        val id = UUID.randomUUID().toString()
        val directory = directory(id)
        requireDirectory(downloads)
        Os.mkdir(directory.path, 448) // 0700 where the volume supports POSIX modes
        try {
            write(id, FixtureFile.RESOURCE, original)
            check(read(id, FixtureFile.RESOURCE).contentEquals(original)) { "Tệp thử mới không khớp." }
            return id
        } catch (failure: Exception) {
            // This directory was created exclusively for the current request.
            runCatching { Os.remove(File(directory, FixtureFile.RESOURCE.displayName).path) }
            runCatching { Os.remove(directory.path) }
            throw failure
        }
    }

    fun checkDirectory(id: String) {
        requireDirectory(directory(id))
    }

    fun exists(id: String, file: FixtureFile): Boolean = try {
        requireRegularFile(target(id, file))
        true
    } catch (failure: ErrnoException) {
        if (failure.errno != OsConstants.ENOENT) throw failure
        false
    }

    fun read(id: String, file: FixtureFile): ByteArray {
        val path = target(id, file)
        requireRegularFile(path)
        val descriptor = Os.open(path.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
        try {
            val stat = Os.fstat(descriptor)
            require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L) { "Đích đọc không phải tệp mẫu thông thường." }
            return ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(descriptor)).use { it.readFixture() }
        } finally {
            Os.close(descriptor)
        }
    }

    fun write(id: String, file: FixtureFile, bytes: ByteArray) {
        requireFixture(bytes)
        val destination = target(id, file)
        if (exists(id, file)) read(id, file)
        val staging = File(destination.parentFile, ".lunarmod-${UUID.randomUUID()}.tmp")
        val descriptor = Os.open(staging.path, OsConstants.O_WRONLY or OsConstants.O_CREAT or
            OsConstants.O_EXCL or OsConstants.O_NOFOLLOW, 384) // 0600 where supported
        try {
            try {
                var offset = 0
                while (offset < bytes.size) {
                    val written = Os.write(descriptor, bytes, offset, bytes.size - offset)
                    check(written > 0) { "Không ghi hết được tệp thử." }
                    offset += written
                }
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
            Os.rename(staging.path, destination.path)
        } finally {
            runCatching { Os.remove(staging.path) }
        }
    }

    fun createCopyDirectory(id: String) {
        val parent = directory(id)
        requireDirectory(parent)
        val copies = File(parent, "copies")
        try {
            Os.mkdir(copies.path, 448)
        } catch (failure: ErrnoException) {
            if (failure.errno != OsConstants.EEXIST) throw failure
        }
        requireDirectory(copies)
    }

    fun deleteCopy(id: String, file: FixtureFile) {
        require(file != FixtureFile.RESOURCE)
        read(id, file)
        Os.remove(target(id, file).path)
    }

    private fun directory(id: String): File {
        require(UUID.fromString(id).toString() == id) { "Mã thư mục thử không hợp lệ." }
        return File(downloads, "$SHIZUKU_FIXTURE_PREFIX$id")
    }

    private fun target(id: String, file: FixtureFile): File {
        val directory = directory(id)
        requireDirectory(directory)
        val parent = if (file == FixtureFile.RESOURCE) directory else File(directory, "copies").also(::requireDirectory)
        return File(parent, file.displayName)
    }

    private fun requireDirectory(directory: File) {
        val stat = Os.lstat(directory.path)
        require(OsConstants.S_ISDIR(stat.st_mode) && directory.canonicalFile == directory.absoluteFile) {
            "Thư mục thử không hợp lệ hoặc đi qua liên kết."
        }
    }

    private fun requireRegularFile(file: File) {
        val stat = Os.lstat(file.path)
        require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L) { "Đích không phải tệp mẫu thông thường." }
    }
}
