package com.lunarmod.studio

import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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

    private fun handoff(sha: String = VerifiedModPayload.sha256(edited), extra: String = "[]"): StudioOverlay.Archive {
        val content = """{
            "schemaVersion":1,"profile":"unityfs-bc1-inline-mip1","resourceVersion":"1.0.0","resourcePath":"$path",
            "inputSha256":"${VerifiedModPayload.sha256(original)}","outputSha256":"$sha",
            "object":{"class":"Texture2D","serializedFile":"CAB-example","pathId":"-1"},
            "texture":{"name":"Test","format":10,"mipCount":1},"externalDependencies":$extra,
            "checks":{"objectIdentity":true,"onlyTargetChanged":true,"decodedPixels":true,"textureMetadata":true,
            "catalogDependenciesAndPreloads":true,"externalReferences":true,"otherBundleMembers":true}
        }""".trimIndent()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, data) in mapOf(TEXTURE_RECEIPT_NAME to content.encodeToByteArray(), path to edited)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return StudioOverlay.Archive("test.zip") { ByteArrayInputStream(output.toByteArray()) }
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
