package com.lunarmod.app.feature.installer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.lunarmod.app.feature.hub.FALLBACK_BINARY_MIME
import com.lunarmod.app.feature.hub.RAW_BINARY_MIME
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.File
import java.util.Locale

private const val EXTERNAL_STORAGE_PROVIDER = "com.android.externalstorage.documents"

internal object SafDestinationValidator {
    fun validateAndExtractRootId(treeUri: Uri): String {
        require(
            treeUri.scheme == "content" &&
                treeUri.authority == EXTERNAL_STORAGE_PROVIDER &&
                DocumentsContract.isTreeUri(treeUri),
        ) {
            "Chọn thư mục lưu trữ chia sẻ trong trình chọn tệp Android."
        }
        val id = DocumentsContract.getTreeDocumentId(treeUri)
        val path = id.substringAfter(':', "")
        require(
            path.isNotBlank() &&
                path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && '\\' !in it && '\u0000' !in it } &&
                !path.substringBefore('/').equals("Android", ignoreCase = true),
        ) {
            "Chọn thư mục con trong Download hoặc Documents (không chọn thư mục Android/)."
        }
        return id
    }

    fun readableLabel(treeUri: Uri): String =
        runCatching { DocumentsContract.getTreeDocumentId(treeUri).substringAfter(':', treeUri.toString()) }
            .getOrDefault(treeUri.toString())
}

/**
 * SAF implementation of [PackageFileSession] supporting in-place backup, overwrite, exact filename
 * creation on Android 15 (avoiding `.bin` mangling), checksum readback, restore, and directory pruning.
 */
internal class SafPackageFileSession(
    context: Context,
    treeUriString: String,
    override val backend: AccessBackend = AccessBackend.SAF,
) : PackageFileSession {
    private val resolver = context.applicationContext.contentResolver
    private val tree: Uri = treeUriString.toUri()
    private val rootId: String = SafDestinationValidator.validateAndExtractRootId(tree)

    override val executorUid: Int? = null
    override val destinationKey: String = treeUriString
    override val destinationLabel: String = SafDestinationValidator.readableLabel(tree)

    init {
        val granted = resolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission && it.isWritePermission
        }
        check(granted) { "Quyền đọc/ghi SAF cho $destinationLabel đã hết hạn. Hãy chọn lại thư mục đích." }
    }

    private data class Child(val id: String, val directory: Boolean)

    override fun exists(relativePath: String): Boolean {
        val node = findNode(relativePath) ?: return false
        return !node.directory
    }

    override fun readToFile(relativePath: String, destination: File): Long {
        val node = findNode(relativePath)?.takeUnless { it.directory }
            ?: error("Không tìm thấy tệp SAF: $relativePath")
        destination.parentFile?.mkdirs()
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, node.id)
        return checkNotNull(resolver.openInputStream(uri)) { "Không mở được tệp SAF để đọc: $relativePath" }.use { input ->
            destination.outputStream().use { out ->
                VerifiedModPayload.copyBounded(input, out, VerifiedModPayload.MAX_BYTES)
            }
        }
    }

    override fun writeFromFile(relativePath: String, source: File, expectedBytes: Long) {
        require(ModPackagePaths.isSafeRelativePath(relativePath)) { "Đường dẫn không an toàn: $relativePath" }
        val parts = relativePath.split('/')
        var currentDirId = rootId
        for (segment in parts.dropLast(1)) {
            val existing = listChildren(currentDirId)[segment]
            currentDirId = if (existing != null) {
                check(existing.directory) { "Đường dẫn thư mục bị trùng với tệp: $segment" }
                existing.id
            } else {
                DocumentsContract.getDocumentId(createExactDirectory(currentDirId, segment))
            }
        }
        val fileName = parts.last()
        val existingFile = listChildren(currentDirId)[fileName]
        val destUri = if (existingFile != null) {
            check(!existingFile.directory) { "Đường dẫn tệp bị trùng với thư mục: $relativePath" }
            DocumentsContract.buildDocumentUriUsingTree(tree, existingFile.id)
        } else {
            createExactFile(currentDirId, fileName)
        }
        source.inputStream().use { input ->
            checkNotNull(resolver.openOutputStream(destUri, "wt")) {
                "Không mở được tệp SAF để ghi: $relativePath"
            }.use { output ->
                val copied = VerifiedModPayload.copyBounded(input, output, expectedBytes)
                check(copied == expectedBytes) { "Dung lượng ghi không khớp cho $relativePath." }
            }
        }
    }

    override fun deleteAndPrune(relativePath: String): Boolean {
        require(ModPackagePaths.isSafeRelativePath(relativePath)) { "Đường dẫn không an toàn: $relativePath" }
        val parts = relativePath.split('/')
        val parentIds = ArrayList<String>()
        var currentId = rootId
        for (segment in parts.dropLast(1)) {
            val next = listChildren(currentId)[segment] ?: return false
            if (!next.directory) return false
            parentIds.add(next.id)
            currentId = next.id
        }
        val target = listChildren(currentId)[parts.last()] ?: return false
        check(!target.directory) { "Đích xóa là thư mục: $relativePath" }
        val targetUri = DocumentsContract.buildDocumentUriUsingTree(tree, target.id)
        val deleted = DocumentsContract.deleteDocument(resolver, targetUri)
        if (!deleted) return false
        // Prune empty intermediate directories back up to (but never deleting) rootId.
        for (dirId in parentIds.asReversed()) {
            if (listChildren(dirId).isEmpty()) {
                runCatching {
                    DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, dirId))
                }
            } else {
                break
            }
        }
        return true
    }

    override fun close() = Unit

    private fun findNode(relativePath: String): Child? {
        require(ModPackagePaths.isSafeRelativePath(relativePath)) { "Đường dẫn không an toàn: $relativePath" }
        val parts = relativePath.split('/')
        var currentId = rootId
        for (i in parts.indices) {
            val child = listChildren(currentId)[parts[i]] ?: return null
            if (i == parts.lastIndex) return child
            if (!child.directory) return null
            currentId = child.id
        }
        return null
    }

    private fun listChildren(parentId: String): Map<String, Child> {
        val found = LinkedHashMap<String, Child>()
        val folded = HashSet<String>()
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        checkNotNull(resolver.query(query, columns, null, null, null)) { "Không liệt kê được thư mục SAF." }.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                check(folded.add(name.lowercase(Locale.ROOT))) { "Tên tệp SAF không duy nhất: $name" }
                found[name] = Child(cursor.getString(1), cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
            }
        }
        return found
    }

    private fun createExactDirectory(parentId: String, name: String): Uri {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val created = checkNotNull(
            DocumentsContract.createDocument(resolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, name),
        ) { "Không tạo được thư mục SAF: $name" }
        return ensureExactName(created, name)
    }

    private fun createExactFile(parentId: String, name: String): Uri {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val created = runCatching {
            DocumentsContract.createDocument(resolver, parentUri, RAW_BINARY_MIME, name)
        }.getOrNull() ?: checkNotNull(
            DocumentsContract.createDocument(resolver, parentUri, FALLBACK_BINARY_MIME, name),
        ) { "Không tạo được tệp SAF: $name" }
        return ensureExactName(created, name)
    }

    private fun ensureExactName(documentUri: Uri, expectedName: String): Uri {
        val actual = displayName(documentUri)
        if (actual == expectedName) return documentUri
        val renamed = runCatching { DocumentsContract.renameDocument(resolver, documentUri, expectedName) }.getOrNull()
        if (renamed != null && displayName(renamed) == expectedName) return renamed
        runCatching { DocumentsContract.deleteDocument(resolver, renamed ?: documentUri) }
        error("Trình cung cấp SAF đổi tên \"$expectedName\" thành \"${actual ?: "không xác định"}\".")
    }

    private fun displayName(documentUri: Uri): String? =
        resolver.query(documentUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    companion object {
        const val GRANT_MODES = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
