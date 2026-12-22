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
import java.io.IOException
import java.util.Locale

private const val EXTERNAL_STORAGE_PROVIDER = "com.android.externalstorage.documents"

internal object SafDestinationValidator {
    fun validateAndExtractRootId(treeUri: Uri): String {
        if (treeUri.scheme != "content" ||
            treeUri.authority != EXTERNAL_STORAGE_PROVIDER ||
            !DocumentsContract.isTreeUri(treeUri)
        ) {
            throw AccessBackendException(
                category = AccessErrorCategory.IMPLEMENTATION,
                message = "Chọn thư mục lưu trữ trong trình chọn tệp Android (SAF).",
                controlLayer = ControlLayer.INTERNAL_POLICY,
            )
        }
        val id = DocumentsContract.getTreeDocumentId(treeUri)
        val path = id.substringAfter(':', "")
        if (path.isBlank()) {
            throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                message = "Chính sách nội bộ yêu cầu chọn thư mục đích cụ thể thay vì toàn bộ bộ nhớ gốc.",
                controlLayer = ControlLayer.INTERNAL_POLICY,
            )
        }
        // Apply LunarMod internal policy (traversal safety + no bare container roots),
        // without imposing a fixed Download/Documents whitelist or mislabeling as SCOPED_STORAGE.
        DestinationPolicy.validateRelativeDestination(path)
        return id
    }

    fun readableLabel(treeUri: Uri): String =
        runCatching { DocumentsContract.getTreeDocumentId(treeUri).substringAfter(':', treeUri.toString()) }
            .getOrDefault(treeUri.toString())

    /**
     * Converts any primary-volume SAF tree URI permitted by the user into a normalized shared relative
     * path so Shizuku (UID 2000) or Root (UID 0) can target the same user-authorized directory.
     */
    fun toSharedRelativePath(treeUri: Uri): String? {
        val rootId = runCatching { validateAndExtractRootId(treeUri) }.getOrNull() ?: return null
        if (!rootId.startsWith("primary:", ignoreCase = true)) return null
        val rel = rootId.substringAfter(':', "")
        return runCatching { DestinationPolicy.validateRelativeDestination(rel) }.getOrNull()
    }

    fun probeSafDestination(context: Context, treeUriString: String): DestinationProbeResult {
        val tree = treeUriString.toUri()
        val label = readableLabel(tree)
        val resolver = context.applicationContext.contentResolver
        val granted = resolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission && it.isWritePermission
        }
        if (!granted) {
            return DestinationProbeResult(
                destinationRelPath = label,
                reachable = false,
                readable = false,
                writable = false,
                controlLayer = ControlLayer.BACKEND_ACCESS,
                errorCategory = AccessErrorCategory.PERMISSION,
                message = "Quyền đọc/ghi SAF cho $label đã hết hạn hoặc chưa được cấp.",
            )
        }
        return try {
            SafPackageFileSession(context, treeUriString).use { session ->
                val versions = session.detectedResourceVersions()
                DestinationProbeResult(
                    destinationRelPath = label,
                    canonicalPath = treeUriString,
                    reachable = true,
                    readable = true,
                    writable = true,
                    detectedResourceVersions = versions,
                    controlLayer = ControlLayer.NONE,
                    errorCategory = AccessErrorCategory.NONE,
                    message = "Quyền SAF đọc/ghi đang hoạt động tại $label.",
                )
            }
        } catch (e: AccessBackendException) {
            DestinationProbeResult(
                destinationRelPath = label,
                controlLayer = e.controlLayer,
                errorCategory = e.category,
                errno = e.errno,
                message = e.message.orEmpty(),
            )
        } catch (e: SecurityException) {
            val isAndroidRestrictedTree = isAndroidScopedSubtree(label)
            DestinationProbeResult(
                destinationRelPath = label,
                controlLayer = ControlLayer.OS_PROTECTION,
                errorCategory = if (isAndroidRestrictedTree) AccessErrorCategory.SCOPED_STORAGE else AccessErrorCategory.ACCESS_DENIED,
                message = "Hệ điều hành từ chối truy cập SAF vào $label: ${e.message ?: "SecurityException"}.",
            )
        } catch (e: Exception) {
            DestinationProbeResult(
                destinationRelPath = label,
                controlLayer = ControlLayer.OS_PROTECTION,
                errorCategory = AccessErrorCategory.FILESYSTEM,
                message = e.message ?: "Không đọc được thư mục SAF $label.",
            )
        }
    }

    internal fun isAndroidScopedSubtree(label: String): Boolean {
        val norm = label.trim().trimStart('/').lowercase(Locale.ROOT)
        return norm.startsWith("android/data/") || norm.startsWith("android/obb/") || norm == "android/data" || norm == "android/obb"
    }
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
        if (!granted) {
            throw AccessBackendException(
                category = AccessErrorCategory.PERMISSION,
                message = "Quyền đọc/ghi SAF cho $destinationLabel đã hết hạn. Hãy chọn lại thư mục đích.",
                controlLayer = ControlLayer.BACKEND_ACCESS,
            )
        }
    }

    private data class Child(val id: String, val directory: Boolean)

    override fun exists(relativePath: String): Boolean = wrapSafError("Kiểm tra tệp") {
        val node = findNode(relativePath) ?: return@wrapSafError false
        !node.directory
    }

    override fun readToFile(relativePath: String, destination: File): Long = wrapSafError("Đọc tệp") {
        val node = findNode(relativePath)?.takeUnless { it.directory }
            ?: throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không tìm thấy tệp SAF: $relativePath", ControlLayer.OS_PROTECTION)
        destination.parentFile?.mkdirs()
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, node.id)
        val input = resolver.openInputStream(uri)
            ?: throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không mở được tệp SAF để đọc: $relativePath", ControlLayer.OS_PROTECTION)
        input.use { stream ->
            destination.outputStream().use { out ->
                VerifiedModPayload.copyBounded(stream, out, VerifiedModPayload.MAX_BYTES)
            }
        }
    }

    override fun writeFromFile(relativePath: String, source: File, expectedBytes: Long) = wrapSafError("Ghi tệp") {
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
            val out = resolver.openOutputStream(destUri, "wt")
                ?: throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không mở được tệp SAF để ghi: $relativePath", ControlLayer.OS_PROTECTION)
            out.use { output ->
                val copied = VerifiedModPayload.copyBounded(input, output, expectedBytes)
                check(copied == expectedBytes) { "Dung lượng ghi không khớp cho $relativePath." }
            }
        }
    }

    override fun deleteAndPrune(relativePath: String): Boolean = wrapSafError("Xóa tệp") {
        require(ModPackagePaths.isSafeRelativePath(relativePath)) { "Đường dẫn không an toàn: $relativePath" }
        val parts = relativePath.split('/')
        val parentIds = ArrayList<String>()
        var currentId = rootId
        for (segment in parts.dropLast(1)) {
            val next = listChildren(currentId)[segment] ?: return@wrapSafError false
            if (!next.directory) return@wrapSafError false
            parentIds.add(next.id)
            currentId = next.id
        }
        val target = listChildren(currentId)[parts.last()] ?: return@wrapSafError false
        check(!target.directory) { "Đích xóa là thư mục: $relativePath" }
        val targetUri = DocumentsContract.buildDocumentUriUsingTree(tree, target.id)
        val deleted = DocumentsContract.deleteDocument(resolver, targetUri)
        if (!deleted) return@wrapSafError false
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
        true
    }

    override fun detectedResourceVersions(): List<String> = runCatching {
        val resourcesDir = listChildren(rootId)["Resources"]?.takeIf { it.directory } ?: return emptyList()
        listChildren(resourcesDir.id)
            .filter { (name, child) -> child.directory && DestinationPolicy.isVersionDirName(name) }
            .keys
            .sorted()
    }.getOrDefault(emptyList())

    override fun close() = Unit

    private fun <T> wrapSafError(operation: String, block: () -> T): T = try {
        block()
    } catch (e: AccessBackendException) {
        throw e
    } catch (e: SecurityException) {
        val cat = if (SafDestinationValidator.isAndroidScopedSubtree(destinationLabel)) {
            AccessErrorCategory.SCOPED_STORAGE
        } else {
            AccessErrorCategory.ACCESS_DENIED
        }
        throw AccessBackendException(
            category = cat,
            message = "$operation SAF bị hệ điều hành từ chối tại $destinationLabel: ${e.message ?: "SecurityException"}",
            controlLayer = ControlLayer.OS_PROTECTION,
            cause = e,
        )
    } catch (e: IOException) {
        throw AccessBackendException(
            category = AccessErrorCategory.FILESYSTEM,
            message = "$operation SAF gặp lỗi đọc/ghi tại $destinationLabel: ${e.message ?: "IOException"}",
            controlLayer = ControlLayer.OS_PROTECTION,
            cause = e,
        )
    }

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
        val cursor = resolver.query(query, columns, null, null, null)
            ?: throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không liệt kê được thư mục SAF.", ControlLayer.OS_PROTECTION)
        cursor.use {
            while (it.moveToNext()) {
                val name = it.getString(0)
                check(folded.add(name.lowercase(Locale.ROOT))) { "Tên tệp SAF không duy nhất: $name" }
                found[name] = Child(it.getString(1), it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
            }
        }
        return found
    }

    private fun createExactDirectory(parentId: String, name: String): Uri {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val created = DocumentsContract.createDocument(resolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không tạo được thư mục SAF: $name", ControlLayer.OS_PROTECTION)
        return ensureExactName(created, name)
    }

    private fun createExactFile(parentId: String, name: String): Uri {
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val created = runCatching {
            DocumentsContract.createDocument(resolver, parentUri, RAW_BINARY_MIME, name)
        }.getOrNull() ?: DocumentsContract.createDocument(resolver, parentUri, FALLBACK_BINARY_MIME, name)
            ?: throw AccessBackendException(AccessErrorCategory.FILESYSTEM, "Không tạo được tệp SAF: $name", ControlLayer.OS_PROTECTION)
        return ensureExactName(created, name)
    }

    private fun ensureExactName(documentUri: Uri, expectedName: String): Uri {
        val actual = displayName(documentUri)
        if (actual == expectedName) return documentUri
        val renamed = runCatching { DocumentsContract.renameDocument(resolver, documentUri, expectedName) }.getOrNull()
        if (renamed != null && displayName(renamed) == expectedName) return renamed
        runCatching { DocumentsContract.deleteDocument(resolver, renamed ?: documentUri) }
        throw AccessBackendException(
            category = AccessErrorCategory.FILESYSTEM,
            message = "Trình cung cấp SAF đổi tên \"$expectedName\" thành \"${actual ?: "không xác định"}\".",
            controlLayer = ControlLayer.OS_PROTECTION,
        )
    }

    private fun displayName(documentUri: Uri): String? =
        resolver.query(documentUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    companion object {
        const val GRANT_MODES = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
