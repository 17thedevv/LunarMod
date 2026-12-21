package com.lunarmod.app.feature.fileaccess

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.AtomicFile
import com.lunarmod.asset.AssetEngine
import com.lunarmod.asset.OperationState
import com.lunarmod.asset.TargetContext
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val fixtureSizes = setOf(10_200, 13_014)
private val fixtureHashes = setOf(
    "b9d95de92a8ff4470cab49f3354354dd39bf0459edc78e5ea50cd72c3918d0bf",
    "9bed0981505ad613fcbcb03a3a1cbf0ecd83663e7d1c30ef222c88af9ef72b26",
)

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it) }

internal fun requireFixture(bytes: ByteArray): ByteArray {
    require(bytes.size in fixtureSizes && sha256(bytes) in fixtureHashes) {
        "Tệp không còn là tệp mẫu của LunarMod. Hãy chọn một thư mục thử khác."
    }
    return bytes
}

internal fun InputStream.readFixture(): ByteArray {
    val buffer = ByteArray(13_015)
    var used = 0
    while (used < buffer.size) {
        val size = read(buffer, used, buffer.size - used)
        if (size < 0) return requireFixture(buffer.copyOf(used))
        check(size > 0) { "Không đọc được tệp mẫu." }
        used += size
    }
    error("Tệp mẫu vượt giới hạn kích thước.")
}

internal enum class FileBackend { SAF, SHIZUKU, ADB, ROOT }
internal enum class FixtureAction {
    INSTALL, BACKUP, RESTORE, LIST, CHECKSUM, CREATE_DIRECTORY, COPY, MOVE_COPY, DELETE_COPY,
}

internal enum class FixtureFile(val displayName: String) {
    RESOURCE("resource.webp"), COPY("copy.webp"), MOVED_COPY("moved-copy.webp"),
}

internal data class FixtureResult(
    val before: String? = null,
    val after: String? = null,
    val details: String? = null,
    val executorUid: Int? = null,
)

internal interface FileAccessBackend {
    val backupId: String
    fun checkAccess()
    fun exists(file: FixtureFile): Boolean
    fun read(file: FixtureFile): ByteArray
    fun write(file: FixtureFile, bytes: ByteArray)
    fun createDirectory()
    fun deleteCopy(file: FixtureFile)

    fun list(): List<FixtureFile> = FixtureFile.entries.filter { exists(it) }
    fun checksum(file: FixtureFile): String = sha256(read(file))
}

internal fun FileAccessBackend.replaceWithRollback(current: ByteArray, updated: ByteArray) {
    try {
        write(FixtureFile.RESOURCE, updated)
    } catch (failure: Exception) {
        val rolledBack = runCatching { write(FixtureFile.RESOURCE, current) }.isSuccess
        throw IllegalStateException(
            if (rolledBack) "Cài mẫu thất bại. Đã khôi phục tệp trước thao tác."
            else "Cài mẫu thất bại. Bản sao lưu còn giữ để khôi phục.", failure,
        )
    }
}

internal class FileAccessManager(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val settings = app.getSharedPreferences("file-access-fixture", Context.MODE_PRIVATE)
    private val privateDirectory = File(app.filesDir, "file-access-fixture")
    private val shizuku = ShizukuFixtureTransfer(app)

    var preferredBackend: FileBackend
        get() = FileBackend.entries.firstOrNull { it.name == settings.getString("preferred-backend", null) }
            ?: FileBackend.SAF
        set(value) { settings.edit().putString("preferred-backend", value.name).apply() }

    private fun originalFixture() = app.assets.open("art/baseline.webp").use { it.readFixture() }

    val hasSafTarget: Boolean get() = settings.getString("saf-document", null) != null &&
        settings.getString("saf-tree", null)?.let { hasWriteGrant(Uri.parse(it)) } == true

    val shizukuDirectory: String? get() = settings.getString(shizukuFixtureKey, null)
        ?.let { "Download/$SHIZUKU_FIXTURE_PREFIX$it" }

    suspend fun prepareShizukuFixture() = withContext(Dispatchers.IO) {
        operationLock.withLock {
            shizuku.withSession(FileBackend.SHIZUKU) { session ->
                val id = session.prepareSharedFixture(originalFixture())
                check(settings.edit().putString(shizukuFixtureKey, id).commit()) { "Không lưu được thư mục thử Shizuku." }
            }
        }
    }

    suspend fun selectSafDirectory(tree: Uri) = withContext(Dispatchers.IO) {
        operationLock.withLock {
            checkSharedTree(tree)
            val previous = settings.getString("saf-tree", null)?.let(Uri::parse)
            val hadGrant = hasWriteGrant(tree)
            resolver.takePersistableUriPermission(tree, modes)
            check(hasWriteGrant(tree)) { "Thư mục cần cả quyền đọc và ghi." }
            if (previous == tree && hasSafTarget && selectedSafTarget().exists(FixtureFile.RESOURCE)) return@withLock

            var document: Uri? = null
            try {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val filename = "LunarMod-thu-nghiem-${UUID.randomUUID()}.webp"
                val created = requireNotNull(DocumentsContract.createDocument(resolver, parent, "image/webp", filename)) {
                    "Không tạo được tệp thử trong thư mục này."
                }
                document = created
                SafTarget(tree, created).write(FixtureFile.RESOURCE, originalFixture())
                check(settings.edit().putString("saf-tree", tree.toString())
                    .putString("saf-document", created.toString()).commit()) { "Không lưu được thư mục đã chọn." }
            } catch (failure: Exception) {
                document?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                if (!hadGrant) runCatching { resolver.releasePersistableUriPermission(tree, modes) }
                throw failure
            }
            if (previous != null && previous != tree) {
                runCatching { resolver.releasePersistableUriPermission(previous, modes) }
            }
        }
    }

    suspend fun run(backend: FileBackend, action: FixtureAction): FixtureResult = withContext(Dispatchers.IO) {
        operationLock.withLock {
            check(privateDirectory.isDirectory || privateDirectory.mkdirs()) { "Không mở được thư mục riêng của LunarMod." }
            when (backend) {
                FileBackend.SAF, FileBackend.ADB -> runOnTarget(selectedSafTarget(), action)
                FileBackend.SHIZUKU -> {
                    val id = settings.getString(shizukuFixtureKey, null) ?: error("Hãy tạo tệp thử Shizuku trước.")
                    shizuku.withSession(backend) { session ->
                        runOnTarget(session.sharedTarget(id), action).copy(executorUid = session.executorUid)
                    }
                }
                FileBackend.ROOT -> {
                    selectedSafTarget().checkAccess()
                    shizuku.withSession(backend) { session ->
                        runOnTarget(selectedSafTarget(session), action).copy(executorUid = session.executorUid)
                    }
                }
            }
        }
    }

    private fun runOnTarget(target: FileAccessBackend, action: FixtureAction): FixtureResult {
        target.checkAccess()
        val snapshot = AtomicFile(File(privateDirectory, "${target.backupId}.backup"))
        val pendingKey = "${target.backupId}-recovery-pending"
        val resource = FixtureFile.RESOURCE
        return when (action) {
            FixtureAction.BACKUP -> {
                val current = target.read(resource)
                saveBackup(snapshot, current)
                FixtureResult(sha256(current), sha256(current))
            }
            FixtureAction.INSTALL -> {
                val current = target.read(resource)
                if (!snapshot.baseFile.exists()) saveBackup(snapshot, current)
                snapshot.openRead().use { it.readFixture() }
                val updated = prepareModFixture()
                updateResource(target, pendingKey, current, updated)
                FixtureResult(sha256(current), sha256(updated))
            }
            FixtureAction.RESTORE -> {
                check(snapshot.baseFile.exists()) { "Chưa có bản sao lưu cho tệp thử này." }
                val saved = snapshot.openRead().use { it.readFixture() }
                val current = try {
                    target.read(resource)
                } catch (failure: IllegalArgumentException) {
                    if (!settings.getBoolean(pendingKey, false)) throw failure
                    null
                }
                updateResource(target, pendingKey, current, saved)
                FixtureResult(current?.let(::sha256), sha256(saved))
            }
            FixtureAction.LIST -> {
                val files = target.list().joinToString("\n") { it.displayName }
                FixtureResult(details = files.ifEmpty { "Thư mục LunarMod chưa có tệp mẫu." })
            }
            FixtureAction.CHECKSUM -> FixtureResult(after = target.checksum(resource))
            FixtureAction.CREATE_DIRECTORY -> {
                target.createDirectory()
                FixtureResult()
            }
            FixtureAction.COPY -> copy(target, resource, FixtureFile.COPY)
            FixtureAction.MOVE_COPY -> {
                val result = copy(target, FixtureFile.COPY, FixtureFile.MOVED_COPY)
                try {
                    target.deleteCopy(FixtureFile.COPY)
                } catch (failure: Exception) {
                    // Keep the verified destination when the provider cannot confirm source deletion.
                    throw IllegalStateException("Không xác nhận được việc xóa tệp nguồn. Bản sao đích vẫn còn.", failure)
                }
                result
            }
            FixtureAction.DELETE_COPY -> {
                var deleted = 0
                for (file in listOf(FixtureFile.COPY, FixtureFile.MOVED_COPY)) {
                    if (!target.exists(file)) continue
                    target.deleteCopy(file)
                    deleted++
                }
                FixtureResult(details = "Đã xóa $deleted tệp sao chép.")
            }
        }
    }

    private fun updateResource(target: FileAccessBackend, pendingKey: String, current: ByteArray?, updated: ByteArray) {
        check(settings.edit().putBoolean(pendingKey, true).commit()) { "Không lưu được trạng thái khôi phục." }
        try {
            if (current == null) target.write(FixtureFile.RESOURCE, updated)
            else target.replaceWithRollback(current, updated)
        } catch (failure: Exception) {
            if (current != null && runCatching { target.read(FixtureFile.RESOURCE).contentEquals(current) }.getOrDefault(false)) {
                settings.edit().remove(pendingKey).commit()
            }
            throw failure
        }
        check(settings.edit().remove(pendingKey).commit()) { "Đã ghi tệp nhưng chưa đóng được nhật ký khôi phục." }
    }

    private fun copy(target: FileAccessBackend, source: FixtureFile, destination: FixtureFile): FixtureResult {
        check(!target.exists(destination)) { "Tệp đích đã có. Hãy xóa bản sao trước." }
        val bytes = target.read(source)
        target.createDirectory()
        target.write(destination, bytes)
        return FixtureResult(sha256(bytes), target.checksum(destination))
    }

    private fun prepareModFixture(): ByteArray {
        val stage = File(app.cacheDir, "file-access-engine-${UUID.randomUUID()}")
        check(stage.mkdir()) { "Không tạo được thư mục chuẩn bị gói mẫu." }
        try {
            val pack = File(stage, "violet-orbit.lmpkg")
            app.assets.open("packages/violet-orbit.lmpkg").use { input -> pack.outputStream().use { input.copyTo(it) } }
            val target = File(stage, "target")
            val engine = AssetEngine()
            val context = TargetContext("lunarmod-preview", "1.0.0", Build.VERSION.SDK_INT)
            val applied = engine.applyPackage(pack.toPath(), target.toPath(), context)
            check(applied.state == OperationState.COMPLETED) { "Asset Engine không cài được gói mẫu: ${applied.error}." }
            check(engine.verifyInstalled(pack.toPath(), target.toPath(), context).state == OperationState.COMPLETED) {
                "Asset Engine không xác minh được gói mẫu."
            }
            return File(target, "resources/preview.webp").inputStream().use { it.readFixture() }
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun saveBackup(snapshot: AtomicFile, bytes: ByteArray) {
        writeAtomic(snapshot, bytes)
        check(snapshot.openRead().use { it.readFixture() }.contentEquals(bytes)) { "Bản sao lưu không khớp." }
    }

    private fun selectedSafTarget(session: ShizukuFixtureTransfer.Session? = null): SafTarget {
        val tree = settings.getString("saf-tree", null)?.let(Uri::parse)
            ?: error("Hãy chọn thư mục SAF trước.")
        checkSharedTree(tree)
        val document = settings.getString("saf-document", null)?.let(Uri::parse)
            ?: error("Chưa tạo được tệp thử trong thư mục SAF.")
        return SafTarget(tree, document, session)
    }

    private fun hasWriteGrant(tree: Uri): Boolean = resolver.persistedUriPermissions.any {
        it.uri == tree && it.isReadPermission && it.isWritePermission
    }

    private fun checkSharedTree(tree: Uri) {
        require(tree.scheme == "content" && tree.authority == "com.android.externalstorage.documents" &&
            DocumentsContract.isTreeUri(tree)) { "Hãy chọn thư mục lưu trữ trên thiết bị bằng trình chọn tệp Android." }
        val path = DocumentsContract.getTreeDocumentId(tree).substringAfter(':', "")
        require(path.isNotBlank() && path.split('/').none { it == "." || it == ".." } &&
            !path.substringBefore('/').equals("Android", ignoreCase = true)) {
            "Hãy chọn thư mục chia sẻ, ví dụ thư mục con trong Download hoặc Documents."
        }
    }

    private inner class SafTarget(
        private val tree: Uri,
        private val document: Uri,
        private val session: ShizukuFixtureTransfer.Session? = null,
    ) : FileAccessBackend {
        override val backupId: String = "saf-" + sha256(document.toString().encodeToByteArray())

        override fun checkAccess() = check(hasWriteGrant(tree)) { "Quyền SAF đã hết. Hãy chọn lại thư mục." }

        private fun uriKey(file: FixtureFile) = "$backupId-${file.name}"

        private fun trackedUri(file: FixtureFile): Uri? = if (file == FixtureFile.RESOURCE) document
        else settings.getString(uriKey(file), null)?.let(Uri::parse)

        private fun probe(uri: Uri): Boolean {
            checkAccess()
            return try {
                checkNotNull(resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                    null, null, null)) { "Không đọc được thông tin tệp từ trình cung cấp SAF." }
                    .use { it.moveToFirst() }
            } catch (_: FileNotFoundException) {
                false
            }
        }

        override fun exists(file: FixtureFile): Boolean {
            checkAccess()
            return trackedUri(file)?.let(::probe) == true
        }

        override fun createDirectory() {
            checkAccess()
            val key = "$backupId-copies-folder"
            if (settings.getString(key, null)?.let { probe(Uri.parse(it)) } == true) return
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val uri = requireNotNull(DocumentsContract.createDocument(
                resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, "LunarMod-ban-sao-${UUID.randomUUID()}",
            )) { "Không tạo được thư mục bản sao." }
            check(settings.edit().putString(key, uri.toString()).commit()) { "Không lưu được thư mục bản sao." }
        }

        override fun read(file: FixtureFile): ByteArray {
            checkAccess()
            val uri = checkNotNull(trackedUri(file)) { "Chưa có tệp mẫu ${file.displayName}." }
            if (session != null) {
                return session.withStagingFile { staging ->
                    openDescriptor(uri, "r").use { input ->
                        ParcelFileDescriptor.open(staging, ParcelFileDescriptor.MODE_WRITE_ONLY).use { output ->
                            session.copy(input, output)
                        }
                    }
                    staging.inputStream().use { it.readFixture() }
                }
            }
            return requireNotNull(resolver.openInputStream(uri)) { "Không mở được tệp thử." }
                .use { it.readFixture() }
        }

        override fun write(file: FixtureFile, bytes: ByteArray) {
            checkAccess()
            requireFixture(bytes)
            val uri = trackedUri(file)?.takeIf { file == FixtureFile.RESOURCE || probe(it) }
            if (uri != null) {
                writeDocument(uri, bytes)
            } else {
                val directory = checkNotNull(settings.getString("$backupId-copies-folder", null))
                val created = requireNotNull(DocumentsContract.createDocument(
                    resolver, Uri.parse(directory), "image/webp", file.displayName,
                )) { "Không tạo được tệp sao chép." }
                try {
                    writeDocument(created, bytes)
                    check(settings.edit().putString(uriKey(file), created.toString()).commit())
                } catch (failure: Exception) {
                    runCatching { DocumentsContract.deleteDocument(resolver, created) }
                    throw failure
                }
            }
        }

        override fun deleteCopy(file: FixtureFile) {
            require(file != FixtureFile.RESOURCE)
            read(file)
            val uri = checkNotNull(trackedUri(file))
            check(DocumentsContract.deleteDocument(resolver, uri)) { "Không xóa được tệp sao chép." }
            check(settings.edit().remove(uriKey(file)).commit())
        }

        private fun writeDocument(uri: Uri, bytes: ByteArray) {
            if (session == null) {
                requireNotNull(resolver.openOutputStream(uri, "wt")) { "Không ghi được tệp thử." }
                    .use { it.write(bytes) }
            } else {
                session.withStagingFile { staging ->
                    staging.writeBytes(bytes)
                    ParcelFileDescriptor.open(staging, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
                        openDescriptor(uri, "rw").use { output -> session.copy(input, output) }
                    }
                }
            }
            val readBack = checkNotNull(resolver.openInputStream(uri)).use { it.readFixture() }
            check(readBack.contentEquals(bytes)) { "Kiểm tra sau khi ghi thất bại. Bản sao lưu vẫn còn." }
        }

        private fun openDescriptor(uri: Uri, mode: String) =
            checkNotNull(resolver.openFileDescriptor(uri, mode)) { "Không mở được descriptor của tệp thử." }
    }

    private companion object {
        val operationLock = Mutex()
        const val modes = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        const val shizukuFixtureKey = "shizuku-shared-fixture-id"

        fun writeAtomic(file: AtomicFile, bytes: ByteArray) {
            val output = file.startWrite()
            try {
                output.write(requireFixture(bytes))
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
        }
    }
}
