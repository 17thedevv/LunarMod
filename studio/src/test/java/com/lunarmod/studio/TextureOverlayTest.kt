package com.lunarmod.studio

import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextureOverlayTest {
    @get:Rule val temp = TemporaryFolder()

    private val path = "Resources/1.0.0/assetbundle/preview.assetbundle"
    private val original = "UnityFS\u0000test fixture".encodeToByteArray()
    private val edited = "UnityFS\u0000test replacement".encodeToByteArray()

    private fun handoff(
        sha: String = VerifiedModPayload.sha256(edited),
        extra: String = "[]",
        change: (String) -> String = { it },
        corruptMember: String? = null,
    ): StudioOverlay.Archive {
        val content = """{
            "schemaVersion":1,"profile":"unityfs-bc1-inline-mip1","resourceVersion":"1.0.0","resourcePath":"$path",
            "inputSha256":"${VerifiedModPayload.sha256(original)}","outputSha256":"$sha",
            "object":{"class":"Texture2D","serializedFile":"CAB-example","pathId":"-1"},
            "pngSha256":"${"1".repeat(64)}","pixelSha256":"${"2".repeat(64)}","objectCount":2,
            "texture":{"name":"Test","format":10,"mipCount":1,"width":4,"height":4,
            "completeImageSize":8,"inlineBytes":8,"stream":null},"externalDependencies":$extra,
            "checks":{"objectIdentity":true,"onlyTargetChanged":true,"decodedPixels":true,"textureMetadata":true,
            "catalogDependenciesAndPreloads":true,"externalReferences":true,"otherBundleMembers":true}
        }""".trimIndent()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, data) in mapOf(TEXTURE_RECEIPT_NAME to change(content).encodeToByteArray(), path to edited)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        val bytes = output.toByteArray()
        if (corruptMember != null) {
            val zipText = String(bytes, StandardCharsets.ISO_8859_1)
            val centralHeader = zipText.lastIndexOf(corruptMember) - 46
            check(centralHeader >= 0 && zipText.startsWith("PK\u0001\u0002", centralHeader))
            bytes[centralHeader + 16] = (bytes[centralHeader + 16].toInt() xor 1).toByte()
        }
        return StudioOverlay.Archive("test.zip") { ByteArrayInputStream(bytes) }
    }

    @Test
    fun packagesOnlyEditedResourceWithoutHeroMetadata() = runTest {
        val repository = ModStudioRepository(temp.newFolder(), temp.newFolder())
        val built = repository.buildTextureOverlay(handoff()) { original.inputStream() }
        assertEquals(ModPackExportFormat.RAW_RESOURCES_ONLY, built.exportFormat)
        ZipFile(built.outputZip.toFile()).use { zip ->
            assertEquals(1, zip.size())
            val entry = zip.getEntry(path)
            assertNotNull(entry)
            assertEquals(VerifiedModPayload.sha256(edited), VerifiedModPayload.sha256(zip.getInputStream(entry).use { it.readBytes() }))
        }
    }

    @Test
    fun rejectsWrongBaselineChangedBundleAndExternalDependency() {
        val repository = ModStudioRepository(temp.newFolder(), temp.newFolder())
        assertThrows(IllegalArgumentException::class.java) { runTest {
            repository.buildTextureOverlay(handoff()) { byteArrayOf(1).inputStream() }
        } }
        assertThrows(IllegalArgumentException::class.java) { runTest {
            repository.buildTextureOverlay(handoff(sha = "0".repeat(64))) { original.inputStream() }
        } }
        assertThrows(IllegalArgumentException::class.java) { runTest {
            repository.buildTextureOverlay(handoff(extra = "[\"missing-bundle\"]")) { original.inputStream() }
        } }
    }

    @Test
    fun rejectsAmbiguousReceiptInvalidProfileAndCorruptZipMetadata() {
        val repository = ModStudioRepository(temp.newFolder(), temp.newFolder())
        val cases = listOf(
            handoff(change = { it.replace("\"mipCount\":1", "\"mipCount\":2,\"mipCount\":1") }),
            handoff(change = { it.replace("\"inlineBytes\":8", "\"inlineBytes\":16") }),
            handoff(change = { it.replace("\"pixelSha256\"", "\"notAPixelHash\"") }),
            handoff(corruptMember = TEXTURE_RECEIPT_NAME),
            handoff(corruptMember = path),
        )
        for (archive in cases) {
            assertThrows(IllegalArgumentException::class.java) { runTest {
                repository.buildTextureOverlay(archive) { original.inputStream() }
            } }
        }
    }

    @Test
    fun packagesAdapterOutputWhenTrialDirectoryIsProvided() = runTest {
        val root = System.getenv("LUNARMOD_TEXTURE_TRIAL_DIR")
        assumeTrue(root != null)
        val folder = File(requireNotNull(root))
        val repository = ModStudioRepository(temp.newFolder(), temp.newFolder())
        val built = repository.buildTextureOverlay(StudioOverlay.Archive("texture-overlay.zip") {
            File(folder, "edited/texture-overlay.zip").inputStream()
        }) { File(folder, "preview.assetbundle").inputStream() }
        val receiptHash = VerifiedModPayload.sha256(File(folder, "edited/texture.assetbundle").toPath())
        assertEquals(receiptHash, built.manifest.entries.single().sha256)
        built.outputZip.toFile().copyTo(File(folder, "studio-package.zip"), overwrite = true)
    }
}
