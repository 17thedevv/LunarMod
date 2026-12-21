package com.lunarmod.app

import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.feature.hub.FALLBACK_BINARY_MIME
import com.lunarmod.app.feature.hub.RAW_BINARY_MIME
import com.lunarmod.app.feature.hub.SafDocumentNode
import com.lunarmod.app.feature.hub.SafPackTrial
import com.lunarmod.app.feature.hub.SafTreeStorage
import com.lunarmod.app.feature.hub.TrialReceiptStore
import com.lunarmod.resourcekit.ModPackageBuilder
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.StudioCatalogPack
import com.lunarmod.resourcekit.VersionedSkinMapping
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.Locale
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafPackTrialTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class InMemoryReceiptStore : TrialReceiptStore {
        private var stored: String? = null
        override fun read(): String? = stored
        override fun write(json: String): Boolean {
            stored = json
            return true
        }
        override fun clear(): Boolean {
            stored = null
            return true
        }
    }

    /**
     * In-memory SAF DocumentsProvider fake that can simulate Android's ExternalStorageProvider
     * quirks (e.g. appending `.bin` on `application/octet-stream` or rejecting custom MIME types).
     */
    private class FakeSafStorage(
        private val rejectCustomMime: Boolean = false,
        private val appendBinOnOctetStream: Boolean = true,
        private val blockRename: Boolean = false,
    ) : SafTreeStorage {
        private data class Entry(
            val id: String,
            var parentId: String?,
            var name: String,
            val directory: Boolean,
            var bytes: ByteArray = ByteArray(0),
        )

        private var seq = 1
        private val entries = LinkedHashMap<String, Entry>()
        private val treeRoots = LinkedHashMap<String, String>()
        val activeGrants = LinkedHashSet<String>()
        val createdMimeTypes = ArrayList<String>()

        fun createTree(treeUri: String, rootId: String = "primary:Download/LunarModTrial"): String {
            treeRoots[treeUri] = rootId
            entries[rootId] = Entry(rootId, null, rootId.substringAfterLast('/'), directory = true)
            return rootId
        }

        fun putRawFile(parentId: String, name: String, bytes: ByteArray): String {
            val id = "doc-${seq++}"
            entries[id] = Entry(id, parentId, name, directory = false, bytes = bytes.copyOf())
            return id
        }

        fun findByPath(rootId: String, relativePath: String): Pair<String, ByteArray>? {
            var currentId = rootId
            val parts = relativePath.split('/')
            for (part in parts) {
                val next = entries.values.firstOrNull { it.parentId == currentId && it.name == part } ?: return null
                currentId = next.id
            }
            val found = entries[currentId] ?: return null
            return found.id to found.bytes
        }

        fun tamperFile(rootId: String, relativePath: String, newBytes: ByteArray) {
            val id = checkNotNull(findByPath(rootId, relativePath)).first
            entries.getValue(id).bytes = newBytes.copyOf()
        }

        override fun resolveRoot(treeUri: String): String =
            treeRoots[treeUri] ?: error("Unsupported tree URI: $treeUri")

        override fun documentUri(treeUri: String, documentId: String): String = "$treeUri/document/$documentId"

        override fun documentId(documentUri: String): String = documentUri.substringAfter("/document/")

        override fun listChildren(treeUri: String, parentId: String): Map<String, SafDocumentNode> {
            val result = LinkedHashMap<String, SafDocumentNode>()
            val folded = HashSet<String>()
            for (entry in entries.values) {
                if (entry.parentId == parentId) {
                    check(folded.add(entry.name.lowercase(Locale.ROOT))) { "Duplicate SAF name: ${entry.name}" }
                    result[entry.name] = SafDocumentNode(entry.id, entry.directory)
                }
            }
            return result
        }

        override fun createDirectory(treeUri: String, parentId: String, name: String): String {
            val id = "dir-${seq++}"
            entries[id] = Entry(id, parentId, name, directory = true)
            return documentUri(treeUri, id)
        }

        override fun createFile(treeUri: String, parentId: String, mimeType: String, name: String): String? {
            createdMimeTypes.add(mimeType)
            if (rejectCustomMime && mimeType == RAW_BINARY_MIME) return null
            val effectiveName = if (appendBinOnOctetStream && mimeType == FALLBACK_BINARY_MIME && !name.endsWith(".bin")) {
                "$name.bin"
            } else {
                name
            }
            val id = "file-${seq++}"
            entries[id] = Entry(id, parentId, effectiveName, directory = false)
            return documentUri(treeUri, id)
        }

        override fun displayName(documentUri: String): String? = entries[documentId(documentUri)]?.name

        override fun renameDocument(documentUri: String, newName: String): String? {
            if (blockRename) return null
            val entry = entries[documentId(documentUri)] ?: return null
            entry.name = newName
            return documentUri
        }

        override fun openInput(documentUri: String): InputStream {
            val entry = entries[documentId(documentUri)] ?: error("Missing $documentUri")
            return ByteArrayInputStream(entry.bytes)
        }

        override fun openOutput(documentUri: String): OutputStream {
            val entry = entries[documentId(documentUri)] ?: error("Missing $documentUri")
            return object : ByteArrayOutputStream() {
                override fun close() {
                    super.close()
                    entry.bytes = toByteArray()
                }
            }
        }

        override fun deleteDocument(documentUri: String): Boolean {
            val targetId = documentId(documentUri)
            if (targetId !in entries) return false
            fun removeRec(id: String) {
                val kids = entries.values.filter { it.parentId == id }.map { it.id }
                kids.forEach(::removeRec)
                entries.remove(id)
            }
            removeRec(targetId)
            return true
        }

        override fun hasWriteGrant(treeUri: String): Boolean = treeUri in activeGrants

        override fun takeWriteGrant(treeUri: String) {
            activeGrants.add(treeUri)
        }

        override fun releaseWriteGrantIfUnused(treeUri: String) {
            activeGrants.remove(treeUri)
        }
    }

    private fun buildBundle(storage: FakeSafStorage, treeUri: String): String {
        val rootId = storage.createTree(treeUri)
        val dir = temp.newFolder("bundle-${System.nanoTime()}")
        val relAsset = "Resources/1.64.1/AssetBundle/150_trial.assetbundle"
        val relDatabin = "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"
        val mod = ModPackageBuilder.buildVersionedPack(
            dir.toPath().resolve("mod.zip"),
            "Mod 15009",
            "1.64.1",
            mapOf(relAsset to "mod-asset".toByteArray(), relDatabin to "mod-databin".toByteArray()),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        val original = ModPackageBuilder.buildVersionedPack(
            dir.toPath().resolve("original.zip"),
            "Original 150",
            "1.64.1",
            mapOf(relAsset to "orig-asset".toByteArray(), relDatabin to "orig-databin".toByteArray()),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        val catalogJson = StudioCatalog(
            listOf(
                StudioCatalogPack("mod", "Mod 15009", "1.64.1", 150, listOf(150), "mod.zip", mod.archiveSha256, mod.archiveBytes),
                StudioCatalogPack("orig", "Original 150", "1.64.1", 150, listOf(150), "original.zip", original.archiveSha256, original.archiveBytes, "mod"),
            ),
        ).encode().toByteArray(Charsets.UTF_8)
        storage.putRawFile(rootId, StudioCatalog.FILE_NAME, catalogJson)
        storage.putRawFile(rootId, "mod.zip", Files.readAllBytes(mod.outputZip))
        storage.putRawFile(rootId, "original.zip", Files.readAllBytes(original.outputZip))
        return rootId
    }

    private fun createTrial(storage: FakeSafStorage, store: InMemoryReceiptStore, repo: ModHubRepository, cache: File): SafPackTrial =
        SafPackTrial(
            storage = storage,
            receiptStore = store,
            cacheRoot = cache,
            importCatalogPayload = { bytes, open -> repo.importStudioCatalog(bytes, open) },
            stagePayload = { pack, dest -> repo.stageVaultPayload(pack, dest) },
        )

    @Test
    fun importsCatalogInstallsWithRawMimeAndRestoresCompanionOriginal() = runTest {
        val storage = FakeSafStorage(rejectCustomMime = false, appendBinOnOctetStream = true)
        val store = InMemoryReceiptStore()
        val repo = ModHubRepository(temp.newFolder("vault1"), temp.newFolder("cache1"))
        val trial = createTrial(storage, store, repo, temp.newFolder("saf-cache1"))

        val importTree = "content://com.android.externalstorage.documents/tree/primary:Download/StudioOut"
        buildBundle(storage, importTree)
        val imported = trial.importCatalog(importTree)
        assertEquals(2, imported.size)

        val targetTree = "content://com.android.externalstorage.documents/tree/primary:Download/SafTarget"
        val targetRoot = storage.createTree(targetTree, "primary:Download/SafTarget")
        val modEntry = imported.single { it.restoreForSha256 == null }
        val origEntry = imported.single { it.restoreForSha256 == modEntry.sha256 }

        val label = trial.install(targetTree, modEntry, imported)
        assertTrue(label.startsWith("LunarMod-thu-"))
        assertTrue(storage.createdMimeTypes.all { it == RAW_BINARY_MIME })
        assertEquals(label, trial.activeLabel)
        assertEquals(setOf(modEntry.sha256, origEntry.sha256), trial.protectedPackShas)
        assertTrue(targetTree in storage.activeGrants)

        val installedAsset = storage.findByPath(targetRoot, "$label/Resources/1.64.1/AssetBundle/150_trial.assetbundle")
        assertNotNull(installedAsset)
        assertEquals("mod-asset", installedAsset!!.second.decodeToString())

        val restoredLabel = trial.restore(repo.loadVaultPacks())
        assertNotNull(restoredLabel)
        assertTrue(restoredLabel!!.startsWith("LunarMod-goc-"))
        assertNull(trial.activeLabel)
        assertTrue(trial.protectedPackShas.isEmpty())
        assertFalse(targetTree in storage.activeGrants)
        assertFalse(label in storage.listChildren(targetTree, targetRoot))

        val restoredAsset = storage.findByPath(targetRoot, "$restoredLabel/Resources/1.64.1/AssetBundle/150_trial.assetbundle")
        assertEquals("orig-asset", restoredAsset?.second?.decodeToString())
    }

    @Test
    fun fallsBackAndRenamesWhenProviderAppendsBinExtension() = runTest {
        val storage = FakeSafStorage(rejectCustomMime = true, appendBinOnOctetStream = true, blockRename = false)
        val store = InMemoryReceiptStore()
        val repo = ModHubRepository(temp.newFolder("vault2"), temp.newFolder("cache2"))
        val trial = createTrial(storage, store, repo, temp.newFolder("saf-cache2"))

        val importTree = "content://com.android.externalstorage.documents/tree/primary:Download/StudioOut2"
        buildBundle(storage, importTree)
        val imported = trial.importCatalog(importTree)
        val modEntry = imported.single { it.restoreForSha256 == null }

        val targetTree = "content://com.android.externalstorage.documents/tree/primary:Download/SafTarget2"
        val targetRoot = storage.createTree(targetTree, "primary:Download/SafTarget2")

        val label = trial.install(targetTree, modEntry, imported)
        assertTrue(FALLBACK_BINARY_MIME in storage.createdMimeTypes)
        assertNotNull(storage.findByPath(targetRoot, "$label/Resources/1.64.1/AssetBundle/150_trial.assetbundle"))
        assertNull(storage.findByPath(targetRoot, "$label/Resources/1.64.1/AssetBundle/150_trial.assetbundle.bin"))
    }

    @Test
    fun failsClosedWhenProviderRefusesExactNameOrTrialTamperedOrCompanionDeleted() = runTest {
        // 1. Provider refuses custom MIME, appends .bin, AND refuses rename -> install fails closed and cleans up grant.
        val hostileStorage = FakeSafStorage(rejectCustomMime = true, appendBinOnOctetStream = true, blockRename = true)
        val repo = ModHubRepository(temp.newFolder("vault3"), temp.newFolder("cache3"))
        val trialHostile = createTrial(hostileStorage, InMemoryReceiptStore(), repo, temp.newFolder("saf-cache3"))
        val importTree = "content://com.android.externalstorage.documents/tree/primary:Download/StudioOut3"
        buildBundle(hostileStorage, importTree)
        val imported = trialHostile.importCatalog(importTree)
        val modEntry = imported.single { it.restoreForSha256 == null }

        val targetTree = "content://com.android.externalstorage.documents/tree/primary:Download/SafHostile"
        val targetRoot = hostileStorage.createTree(targetTree, "primary:Download/SafHostile")
        val renameErr = runCatching { trialHostile.install(targetTree, modEntry, imported) }.exceptionOrNull()
        assertTrue(renameErr?.message.orEmpty().contains("đổi tên"))
        assertTrue(hostileStorage.listChildren(targetTree, targetRoot).isEmpty())
        assertFalse(targetTree in hostileStorage.activeGrants)

        // 2. Tampered file & missing companion restore pack both fail closed without deleting trial folder.
        val storage = FakeSafStorage()
        val store = InMemoryReceiptStore()
        val trial = createTrial(storage, store, repo, temp.newFolder("saf-cache4"))
        val okTree = "content://com.android.externalstorage.documents/tree/primary:Download/SafOk"
        val okRoot = storage.createTree(okTree, "primary:Download/SafOk")
        val label = trial.install(okTree, modEntry, imported)

        // Missing companion restore pack in Vault -> restore must stop before deleting trial folder.
        val missingCompanionErr = runCatching { trial.restore(listOf(modEntry)) }.exceptionOrNull()
        assertTrue(missingCompanionErr?.message.orEmpty().contains("Thiếu 1 gói gốc liên kết"))
        assertTrue(label in storage.listChildren(okTree, okRoot))

        // Tampered file in trial folder -> restore must stop before deleting trial folder.
        storage.tamperFile(okRoot, "$label/Resources/1.64.1/AssetBundle/150_trial.assetbundle", "corrupted".toByteArray())
        val tamperedErr = runCatching { trial.restore(imported) }.exceptionOrNull()
        assertTrue(tamperedErr?.message.orEmpty().contains("không khớp"))
        assertTrue(label in storage.listChildren(okTree, okRoot))
    }
}
