package com.lunarmod.app.feature.hub

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.google.gson.Gson
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.VerifiedModFile
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val STORAGE_PROVIDER = "com.android.externalstorage.documents"
internal const val RAW_BINARY_MIME = "application/x-lunarmod"
internal const val FALLBACK_BINARY_MIME = "application/octet-stream"

internal data class SafDocumentNode(val id: String, val directory: Boolean)

internal interface SafTreeStorage {
    fun resolveRoot(treeUri: String): String
    fun documentUri(treeUri: String, documentId: String): String
    fun documentId(documentUri: String): String
    fun listChildren(treeUri: String, parentId: String): Map<String, SafDocumentNode>
    fun createDirectory(treeUri: String, parentId: String, name: String): String?
    fun createFile(treeUri: String, parentId: String, mimeType: String, name: String): String?
    fun displayName(documentUri: String): String?
    fun renameDocument(documentUri: String, newName: String): String?
    fun openInput(documentUri: String): InputStream
    fun openOutput(documentUri: String): OutputStream
    fun deleteDocument(documentUri: String): Boolean
    fun hasWriteGrant(treeUri: String): Boolean
    fun takeWriteGrant(treeUri: String)
    fun releaseWriteGrantIfUnused(treeUri: String)
}

internal interface TrialReceiptStore {
    fun read(): String?
    fun write(json: String): Boolean
    fun clear(): Boolean
}

private class AndroidSafTreeStorage(context: Context) : SafTreeStorage {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    override fun resolveRoot(treeUri: String): String {
        val tree = treeUri.toUri()
        require(tree.scheme == "content" && tree.authority == STORAGE_PROVIDER && DocumentsContract.isTreeUri(tree)) {
            "Chọn thư mục lưu trữ chia sẻ trong trình chọn tệp Android."
        }
        val id = DocumentsContract.getTreeDocumentId(tree)
        val path = id.substringAfter(':', "")
        require(path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && '\\' !in it && '\u0000' !in it } &&
            !path.substringBefore('/').equals("Android", true)) {
            "Chọn thư mục thử trong Download hoặc Documents."
        }
        return id
    }

    override fun documentUri(treeUri: String, documentId: String): String =
        DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), documentId).toString()

    override fun documentId(documentUri: String): String =
        DocumentsContract.getDocumentId(documentUri.toUri())

    override fun listChildren(treeUri: String, parentId: String): Map<String, SafDocumentNode> {
        val found = LinkedHashMap<String, SafDocumentNode>()
        val folded = HashSet<String>()
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri.toUri(), parentId)
        checkNotNull(resolver.query(query, columns, null, null, null)) { "Không liệt kê được thư mục SAF." }.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                check(folded.add(name.lowercase(Locale.ROOT))) { "Tên tệp SAF không duy nhất: $name" }
                found[name] = SafDocumentNode(cursor.getString(1), cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
            }
        }
        return found
    }

    override fun createDirectory(treeUri: String, parentId: String, name: String): String? =
        DocumentsContract.createDocument(
            resolver,
            DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), parentId),
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        )?.toString()

    override fun createFile(treeUri: String, parentId: String, mimeType: String, name: String): String? =
        DocumentsContract.createDocument(
            resolver,
            DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), parentId),
            mimeType,
            name,
        )?.toString()

    override fun displayName(documentUri: String): String? =
        resolver.query(documentUri.toUri(), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    override fun renameDocument(documentUri: String, newName: String): String? =
        DocumentsContract.renameDocument(resolver, documentUri.toUri(), newName)?.toString()

    override fun openInput(documentUri: String): InputStream =
        checkNotNull(resolver.openInputStream(documentUri.toUri())) { "Không mở được tệp SAF để đọc." }

    override fun openOutput(documentUri: String): OutputStream =
        checkNotNull(resolver.openOutputStream(documentUri.toUri(), "wt")) { "Không mở được tệp SAF để ghi." }

    override fun deleteDocument(documentUri: String): Boolean =
        DocumentsContract.deleteDocument(resolver, documentUri.toUri())

    override fun hasWriteGrant(treeUri: String): Boolean {
        val target = treeUri.toUri()
        return resolver.persistedUriPermissions.any { it.uri == target && it.isReadPermission && it.isWritePermission }
    }

    override fun takeWriteGrant(treeUri: String) {
        resolver.takePersistableUriPermission(treeUri.toUri(), grantModes)
    }

    override fun releaseWriteGrantIfUnused(treeUri: String) {
        val fixtureTree = app.getSharedPreferences("file-access-fixture", Context.MODE_PRIVATE).getString("saf-tree", null)
        if (fixtureTree == treeUri) return
        runCatching { resolver.releasePersistableUriPermission(treeUri.toUri(), grantModes) }
    }

    private companion object {
        const val grantModes = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

private class SharedPrefsReceiptStore(context: Context) : TrialReceiptStore {
    private val prefs = context.applicationContext.getSharedPreferences("saf-pack-trial", Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(receiptKey, null)

    override fun write(json: String): Boolean = prefs.edit().putString(receiptKey, json).commit()

    override fun clear(): Boolean = prefs.edit().remove(receiptKey).commit()

    private companion object {
        const val receiptKey = "active"
    }
}

/** Applies packs only to a fresh LunarMod directory under the user-selected shared SAF tree. */
internal class SafPackTrial internal constructor(
    private val storage: SafTreeStorage,
    private val receiptStore: TrialReceiptStore,
    private val cacheRoot: File,
    private val importCatalogPayload: suspend (ByteArray, (String) -> InputStream) -> List<VaultPackEntry>,
    private val stagePayload: (VaultPackEntry, File) -> List<VerifiedModFile>,
) {
    constructor(context: Context, repository: ModHubRepository) : this(
        storage = AndroidSafTreeStorage(context),
        receiptStore = SharedPrefsReceiptStore(context),
        cacheRoot = context.applicationContext.cacheDir,
        importCatalogPayload = { bytes, open -> repository.importStudioCatalog(bytes, open) },
        stagePayload = { pack, destination -> repository.stageVaultPayload(pack, destination) },
    )

    private val gson = Gson()

    private data class Receipt(
        val tree: String,
        val installed: String,
        val label: String,
        val packSha: String,
        val files: List<VerifiedModFile>,
        val preparedRestoreLabel: String? = null,
        val preparedRestoreFiles: List<VerifiedModFile>? = null,
        val expectedRestoreShas: List<String>? = null,
        val hadPriorGrant: Boolean? = null,
    )

    val activeLabel: String? get() = receipt()?.label

    val protectedPackShas: Set<String>
        get() = receipt()?.let { active ->
            buildSet {
                add(active.packSha)
                active.expectedRestoreShas?.let(::addAll)
            }
        }.orEmpty()

    suspend fun importCatalog(tree: Uri): List<VaultPackEntry> = importCatalog(tree.toString())

    internal suspend fun importCatalog(treeUri: String): List<VaultPackEntry> = withContext(Dispatchers.IO) {
        val root = storage.resolveRoot(treeUri)
        val siblings = storage.listChildren(treeUri, root)
        fun open(name: String): InputStream {
            val source = siblings[name]?.takeUnless { it.directory } ?: error("Thư mục thiếu $name")
            return storage.openInput(storage.documentUri(treeUri, source.id))
        }
        val bytes = ByteArrayOutputStream().also { output ->
            open(StudioCatalog.FILE_NAME).use { VerifiedModPayload.copyBounded(it, output, StudioCatalog.MAX_BYTES.toLong()) }
        }.toByteArray()
        importCatalogPayload(bytes, ::open)
    }

    suspend fun install(tree: Uri, pack: VaultPackEntry, allPacks: List<VaultPackEntry> = emptyList()): String =
        install(tree.toString(), pack, allPacks)

    internal suspend fun install(treeUri: String, pack: VaultPackEntry, allPacks: List<VaultPackEntry> = emptyList()): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                check(receipt() == null) { "Khôi phục lượt thử đang mở trước khi cài gói mới." }
                require(pack.restoreForSha256 == null) { "Chọn gói mod để cài thử." }
                val root = storage.resolveRoot(treeUri)
                val hadPriorGrant = storage.hasWriteGrant(treeUri)
                storage.takeWriteGrant(treeUri)
                try {
                    withWorkspace { work ->
                        val files = stagePayload(pack, work)
                        val expectedRestoreShas = allPacks
                            .filter { it.restoreForSha256 == pack.sha256 }
                            .map { it.sha256 }
                            .distinct()
                            .sorted()
                        val label = "LunarMod-thu-${UUID.randomUUID().toString().take(8)}"
                        val folder = publish(treeUri, root, label, files.map { it to File(work, it.relativePath) })
                        try {
                            save(
                                Receipt(
                                    tree = treeUri,
                                    installed = folder,
                                    label = label,
                                    packSha = pack.sha256,
                                    files = files,
                                    expectedRestoreShas = expectedRestoreShas,
                                    hadPriorGrant = hadPriorGrant,
                                ),
                            )
                        } catch (failure: Exception) {
                            runCatching { storage.deleteDocument(folder) }
                            throw failure
                        }
                        label
                    }
                } catch (failure: Exception) {
                    if (!hadPriorGrant) storage.releaseWriteGrantIfUnused(treeUri)
                    throw failure
                }
            }
        }

    suspend fun restore(packs: List<VaultPackEntry>): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            var active = receipt() ?: error("Chưa có lượt cài thử cần khôi phục.")
            val tree = active.tree
            val root = storage.resolveRoot(tree)
            val current = storage.listChildren(tree, root)[active.label]
            if (current != null) {
                check(current.directory && storage.documentUri(tree, current.id) == active.installed) {
                    "Đích thử đã thay đổi. LunarMod dừng để bảo toàn dữ liệu."
                }
                verifyTree(tree, current.id, active.files)
            }
            val companionsBySha = packs.filter { it.restoreForSha256 == active.packSha }.associateBy { it.sha256 }
            val expectedShas = active.expectedRestoreShas.orEmpty()
            if (active.preparedRestoreLabel == null) {
                if (expectedShas.isNotEmpty()) {
                    val missingCount = expectedShas.count { it !in companionsBySha }
                    check(missingCount == 0) {
                        "Thiếu $missingCount gói gốc liên kết trong Kho (có thể đã bị xóa). Hãy nhập lại thư mục Studio rồi khôi phục."
                    }
                }
                val companions = if (expectedShas.isNotEmpty()) {
                    expectedShas.map { companionsBySha.getValue(it) }
                } else {
                    companionsBySha.values.toList()
                }
                if (companions.isNotEmpty()) {
                    active = withWorkspace { work ->
                        val originals = LinkedHashMap<String, Pair<VerifiedModFile, File>>()
                        for ((index, companion) in companions.withIndex()) {
                            val inputs = File(work, "$index").apply { mkdir() }
                            for (item in stagePayload(companion, inputs)) {
                                val file = File(inputs, item.relativePath)
                                val previous = originals.putIfAbsent(item.relativePath, item to file)
                                if (previous != null) {
                                    check(previous.first.sha256 == item.sha256) {
                                        "Các gói khôi phục khác nhau ở ${item.relativePath}."
                                    }
                                }
                            }
                        }
                        val label = "LunarMod-goc-${UUID.randomUUID().toString().take(8)}"
                        val ready = publish(tree, root, label, originals.values.toList())
                        try {
                            active.copy(
                                preparedRestoreLabel = label,
                                preparedRestoreFiles = originals.values.map { it.first },
                            ).also(::save)
                        } catch (failure: Exception) {
                            runCatching { storage.deleteDocument(ready) }
                            throw failure
                        }
                    }
                }
            }
            active.preparedRestoreLabel?.let { label ->
                val prepared = storage.listChildren(tree, root)[label]?.takeIf { it.directory }
                    ?: error("Thư mục gốc đã được di chuyển. Bản thử còn giữ.")
                verifyTree(tree, prepared.id, checkNotNull(active.preparedRestoreFiles))
            }
            if (current != null) {
                check(storage.deleteDocument(active.installed)) { "Không thể xóa thư mục thử." }
                check(active.label !in storage.listChildren(tree, root)) { "Trình cung cấp chưa xác nhận xóa thư mục thử." }
            }
            check(receiptStore.clear()) { "Không đóng được giao dịch thử." }
            if (active.hadPriorGrant == false) {
                storage.releaseWriteGrantIfUnused(tree)
            }
            active.preparedRestoreLabel
        }
    }

    private fun publish(tree: String, root: String, label: String, files: List<Pair<VerifiedModFile, File>>): String {
        val folder = createExactDirectory(tree, root, label)
        val rootId = storage.documentId(folder)
        val directories = mutableMapOf("" to rootId)
        try {
            for ((item, file) in files) {
                val parts = item.relativePath.split('/')
                var prefix = ""
                for (segment in parts.dropLast(1)) {
                    val previous = directories.getValue(prefix)
                    prefix = if (prefix.isEmpty()) segment else "$prefix/$segment"
                    directories.getOrPut(prefix) {
                        storage.documentId(createExactDirectory(tree, previous, segment))
                    }
                }
                val dest = createExactFile(tree, directories.getValue(prefix), parts.last())
                file.inputStream().use { input ->
                    storage.openOutput(dest).use { VerifiedModPayload.copyBounded(input, it, item.bytes) }
                }
            }
            verifyTree(tree, rootId, files.map { it.first })
            return folder
        } catch (failure: Exception) {
            runCatching { storage.deleteDocument(folder) }
            throw failure
        }
    }

    private fun createExactDirectory(tree: String, parentId: String, name: String): String {
        val created = checkNotNull(storage.createDirectory(tree, parentId, name)) { "Không tạo được thư mục $name." }
        return ensureExactName(created, name)
    }

    private fun createExactFile(tree: String, parentId: String, name: String): String {
        val created = runCatching { storage.createFile(tree, parentId, RAW_BINARY_MIME, name) }.getOrNull()
            ?: checkNotNull(storage.createFile(tree, parentId, FALLBACK_BINARY_MIME, name)) { "Không tạo được $name." }
        return ensureExactName(created, name)
    }

    private fun ensureExactName(documentUri: String, expectedName: String): String {
        val initial = storage.displayName(documentUri)
        if (initial == expectedName) return documentUri
        val renamed = runCatching { storage.renameDocument(documentUri, expectedName) }.getOrNull()
        if (renamed != null && storage.displayName(renamed) == expectedName) return renamed
        runCatching { storage.deleteDocument(renamed ?: documentUri) }
        error("Trình cung cấp SAF đổi tên \"$expectedName\" thành \"${initial ?: "không xác định"}\".")
    }

    private fun verifyTree(tree: String, root: String, expected: List<VerifiedModFile>) {
        val files = expected.associateBy { it.relativePath }
        val remaining = files.keys.toMutableSet()
        val directories = HashSet<String>()
        for (path in files.keys) {
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty() && directories.add(parent)) parent = parent.substringBeforeLast('/', "")
        }
        fun walk(id: String, prefix: String) {
            for ((name, child) in storage.listChildren(tree, id)) {
                val path = if (prefix.isEmpty()) name else "$prefix/$name"
                if (child.directory) {
                    check(path in directories) { "Thư mục thử có dữ liệu lạ: $path" }
                    walk(child.id, path)
                } else {
                    val item = checkNotNull(files[path]) { "Thư mục thử có tệp lạ: $path" }
                    check(remaining.remove(path))
                    val crc = CRC32()
                    val sha = MessageDigest.getInstance("SHA-256")
                    val count = storage.openInput(storage.documentUri(tree, child.id)).use { input ->
                        val buffer = ByteArray(32 * 1024)
                        var received = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            received += n
                            check(received <= item.bytes) { "Dung lượng không khớp: $path" }
                            crc.update(buffer, 0, n)
                            sha.update(buffer, 0, n)
                        }
                        received
                    }
                    check(count == item.bytes && crc.value == item.crc32 &&
                        sha.digest().joinToString("") { "%02x".format(it) } == item.sha256) { "Nội dung tệp không khớp: $path" }
                }
            }
        }
        walk(root, "")
        check(remaining.isEmpty()) { "Thiếu tệp thử: ${remaining.first()}" }
    }

    private fun receipt(): Receipt? = receiptStore.read()?.let { gson.fromJson(it, Receipt::class.java) }

    private fun save(receipt: Receipt) {
        check(receiptStore.write(gson.toJson(receipt))) { "Không lưu được giao dịch thử." }
    }

    private inline fun <T> withWorkspace(block: (File) -> T): T {
        val work = File(cacheRoot, "saf-pack-${UUID.randomUUID()}")
        check(work.mkdirs()) { "Không tạo được vùng đệm cho gói thử." }
        return try { block(work) } finally { work.deleteRecursively() }
    }

    private companion object {
        val lock = Mutex()
    }
}
