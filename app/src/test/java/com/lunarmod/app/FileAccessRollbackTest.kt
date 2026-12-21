package com.lunarmod.app

import com.lunarmod.app.feature.fileaccess.FileAccessBackend
import com.lunarmod.app.feature.fileaccess.FixtureFile
import com.lunarmod.app.feature.fileaccess.replaceWithRollback
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FileAccessRollbackTest {
    private val original = byteArrayOf(1, 2, 3)
    private val replacement = byteArrayOf(4, 5, 6)

    @Test
    fun partialWriteIsRolledBack() {
        val target = FailingTarget(rollbackFails = false)
        val error = assertThrows(IllegalStateException::class.java) {
            target.replaceWithRollback(original, replacement)
        }
        assertArrayEquals(original, target.read(FixtureFile.RESOURCE))
        assertEquals("Cài mẫu thất bại. Đã khôi phục tệp trước thao tác.", error.message)
    }

    @Test
    fun failedRollbackReportsRecoveryFromBackup() {
        val target = FailingTarget(rollbackFails = true)
        val error = assertThrows(IllegalStateException::class.java) {
            target.replaceWithRollback(original, replacement)
        }
        assertEquals("Cài mẫu thất bại. Bản sao lưu còn giữ để khôi phục.", error.message)
    }

    private inner class FailingTarget(private val rollbackFails: Boolean) : FileAccessBackend {
        override val backupId = "test"
        private var current = original
        override fun checkAccess() = Unit
        override fun exists(file: FixtureFile): Boolean = true
        override fun createDirectory() = Unit
        override fun deleteCopy(file: FixtureFile) = Unit
        override fun read(file: FixtureFile): ByteArray = current

        override fun write(file: FixtureFile, bytes: ByteArray) {
            if (bytes.contentEquals(replacement)) {
                current = bytes.copyOf(1)
                throw IOException("Provider interrupted the write")
            }
            if (rollbackFails) throw IOException("Provider is unavailable")
            current = bytes
        }
    }
}
