package com.lunarmod.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.feature.installer.AccessBackend
import com.lunarmod.app.feature.installer.BackendReadiness
import com.lunarmod.app.feature.installer.BackendStatus
import com.lunarmod.app.feature.installer.InstallerConfigStore
import com.lunarmod.app.feature.installer.InstallStage
import com.lunarmod.app.feature.installer.PackageFileSession
import com.lunarmod.app.feature.installer.UnifiedPackageInstaller
import com.lunarmod.resourcekit.AovZstdEnvelope
import com.lunarmod.resourcekit.BinaryX
import com.lunarmod.resourcekit.BinaryXAttribute
import com.lunarmod.resourcekit.BinaryXNode
import com.lunarmod.resourcekit.SkinBuildPlan
import com.lunarmod.resourcekit.SkinDependencyBinding
import com.lunarmod.resourcekit.SkinDependencyKey
import com.lunarmod.resourcekit.SkinDependencyKind
import com.lunarmod.resourcekit.SkinGenerationEngine
import com.lunarmod.resourcekit.SkinModTransformer
import com.lunarmod.resourcekit.SkinPackageKind
import com.lunarmod.resourcekit.SkinResourceInventory
import com.lunarmod.resourcekit.SkinTransformTask
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReferenceResourceRuntimeTest {
    @Test
    fun referenceOnlyPackageLoadsResidentGraphicsAndAudioAndRestores(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val work = Files.createTempDirectory(context.cacheDir.toPath(), "phase42-").toFile()
        try {
            val target = File(work, "target").apply { mkdirs() }
            val version = "1.0.0"
            val revision = "1.0.0.1"
            val prefix = "Resources/$version/"
            val marker = prefix + "version.txt"
            val reference = prefix + "AssetRefs/Hero/150_AssetRef.bytes"
            val oldKey = "prefab_skill_effects/hero_skill_effects/150_fixture/local"
            val newKey = "prefab_skill_effects/hero_skill_effects/150_fixture/15009/local"
            val graphics = prefix + "assetbundle/local.png"
            val audio = prefix + "Sound/local.wav"
            fun file(path: String) = File(target, path).apply { parentFile?.mkdirs() }
            val original = AovZstdEnvelope.encode(prefabReference(oldKey), null)
            file(marker).writeText("$revision|1")
            file(reference).writeBytes(original)
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }.let { bitmap ->
                file(graphics).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                bitmap.recycle()
            }
            file(audio).writeBytes(waveFixture())
            val originalHash = VerifiedModPayload.sha256(original)
            val hash = { path: String -> File(target, path).takeIf(File::isFile)?.toPath()?.let(VerifiedModPayload::sha256) }
            val task = SkinTransformTask(15000, 15009)
            val transformed = SkinModTransformer.transformAssetRef(prefabReference(oldKey), 150, 15009, reference)
            val after = AovZstdEnvelope.encode(transformed.outputBinaryX, null)
            val root = SkinDependencyKey(SkinDependencyKind.SKIN, "15009")
            val effect = SkinDependencyKey(SkinDependencyKind.SKILL_EFFECT, newKey)
            val texture = SkinDependencyKey(SkinDependencyKind.TEXTURE, "fixture/local/graphics")
            val sound = SkinDependencyKey(SkinDependencyKind.SOUND_BANK, "fixture/local/audio")
            val bindings = listOf(
                SkinDependencyBinding(root, revision, reference, VerifiedModPayload.sha256(after), "fixture-root", "Authored fixture", listOf(effect), true),
                SkinDependencyBinding(effect, revision, graphics, checkNotNull(hash(graphics)), "fixture-effect", "Authored fixture", listOf(texture, sound), true),
                SkinDependencyBinding(texture, revision, graphics, checkNotNull(hash(graphics)), "fixture-texture", "Authored fixture", dependenciesComplete = true),
                SkinDependencyBinding(sound, revision, audio, checkNotNull(hash(audio)), "fixture-sound", "Authored fixture", dependenciesComplete = true),
            )
            val baselinePaths = setOf(reference, graphics, audio, marker)
            val baseline = baselinePaths.associateWith(hash)
            val generated = SkinGenerationEngine.build(
                File(work, "reference.zip").toPath(), "LunarMod Phase 4.2", SkinBuildPlan(
                    version, listOf(task), mapOf(reference to after), transformed.diffs, emptyList(),
                ),
                revision, null, null, SkinResourceInventory(baselinePaths = baselinePaths, baselineComplete = true, baselineHash = hash),
                bindings,
            ) { path -> original.takeIf { path == reference } }
            assertTrue(generated.evidence.dependenciesComplete)
            assertEquals(SkinPackageKind.REFERENCE_ONLY, generated.evidence.kind)
            assertEquals(listOf(reference), generated.archive.manifest.entries.map { it.path })

            val repo = ModHubRepository(File(work, "vault"), File(work, "repo-cache"))
            val installer = UnifiedPackageInstaller(
                installerRoot = File(work, "transactions"), cacheRoot = File(work, "stage"), config = RuntimeConfig(),
                stageVaultPayload = { pack, dir -> repo.stageVaultPayload(pack, dir) },
                resolveVaultArchive = { pack -> repo.vaultArchiveFile(pack) },
                openSessionFor = { _, _, _ -> PrivateResourceSession(target) },
                inspectBackendImpl = { BackendStatus(it, BackendReadiness.READY, "Android test workspace") },
            )
            val zip = generated.archive.outputZip.toFile()
            val pack = repo.importZipToVault(zip.name, { zip.inputStream() })
            val originalAudio = file(audio).readBytes()
            file(audio).appendBytes(byteArrayOf(0))
            val mismatched = installer.checkCompatibility(pack, backendOverride = AccessBackend.SAF, targetGameVersion = version)
            assertTrue(mismatched.packageVerified)
            assertFalse(mismatched.canInstall)
            assertEquals(listOf(audio), mismatched.missingDependencies)
            Log.i("LunarModPhase42", "TARGET_HASH_MISMATCH packageVerified=true canInstall=false")
            file(audio).writeBytes(originalAudio)
            file(marker).writeText("1.0.0.2|2")
            val stale = installer.checkCompatibility(pack, backendOverride = AccessBackend.SAF, targetGameVersion = version)
            assertTrue(stale.packageVerified)
            assertFalse(stale.canInstall)
            assertEquals(listOf(marker), stale.missingDependencies)
            file(marker).writeText("$revision|1")
            Log.i("LunarModPhase42", "TARGET_REVISION_MISMATCH packageVerified=true canInstall=false")
            val ready = installer.checkCompatibility(pack, backendOverride = AccessBackend.SAF, targetGameVersion = version)
            assertTrue(ready.checks.toString(), ready.canInstall)
            val interrupted = runCatching {
                installer.install(pack, backendOverride = AccessBackend.SAF, targetGameVersion = version) { step ->
                    if (step == InstallStage.VERIFYING) file(audio).appendBytes(byteArrayOf(0))
                }
            }
            val failure = interrupted.exceptionOrNull()?.message.orEmpty()
            assertTrue(failure, failure.contains("Phụ thuộc đổi trong lúc cài"))
            assertEquals(originalHash, hash(reference))
            assertTrue(installer.loadInstalledPacks().isEmpty())
            file(audio).writeBytes(originalAudio)
            Log.i("LunarModPhase42", "DEPENDENCY_CHANGED_DURING_INSTALL rollbackVerified=true")

            val tx = installer.install(pack, backendOverride = AccessBackend.SAF, targetGameVersion = version)
            val txId = tx.record.transactionId
            assertEquals(1, tx.backedUpFileCount)
            assertTrue(installer.verifyInstalled(txId).passed)
            Log.i("LunarModPhase42", "TRANSACTION_VERIFIED archiveSha256=${generated.archive.archiveSha256} installedSha256=${hash(reference)}")
            try {
                // This consumer resolves the installed logical key before invoking Android media APIs.
                val installed = BinaryX.parse(AovZstdEnvelope.decode(file(reference).readBytes(), null))
                val key = installed.collectTypedStringPaths().single().first
                assertNotEquals(oldKey, key)
                val runtimeFiles = mapOf(newKey to (graphics to audio)).getValue(key)
                val decoded = checkNotNull(BitmapFactory.decodeFile(file(runtimeFiles.first).absolutePath))
                val frame = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                Canvas(frame).drawBitmap(decoded, 0f, 0f, null)
                val color = frame.getPixel(1, 1)
                assertEquals(Color.MAGENTA, color)
                decoded.recycle()
                frame.recycle()
                val extractor = MediaExtractor()
                val pcmBytes: Int
                try {
                    extractor.setDataSource(file(runtimeFiles.second).absolutePath)
                    val stream = extractor.getTrackFormat(0)
                    assertEquals(8_000, stream.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    extractor.selectTrack(0)
                    val pcm = ByteBuffer.allocateDirect(400)
                    pcmBytes = extractor.readSampleData(pcm, 0)
                    assertTrue(pcmBytes > 2)
                    assertEquals(0x34.toByte(), pcm.get(0))
                    assertEquals(0x12.toByte(), pcm.get(1))
                } finally {
                    extractor.release()
                }
                Log.i("LunarModPhase42", "RUNTIME_LOAD key=$key pixel=${Integer.toHexString(color)} pcmBytes=$pcmBytes")
            } finally {
                assertEquals(1, installer.restoreInstalled(txId).restoredBackupCount)
            }
            assertEquals(baseline, baselinePaths.associateWith(hash))
            Log.i("LunarModPhase42", "RESTORE_VERIFIED referenceSha256=$originalHash baselineFiles=4 zipFiles=1")
        } finally {
            work.deleteRecursively()
        }
    }

    private fun prefabReference(value: String): ByteArray {
        val entry = BinaryXNode("v1", listOf(BinaryXAttribute.ofString("Type", "System.String"), BinaryXAttribute.ofString("V", value)))
        val element = BinaryXNode("Element", children = listOf(entry))
        val group = BinaryXNode("particlesInFirstLayer", children = listOf(element))
        val base = BinaryXNode("baseSubset", children = listOf(group))
        return BinaryX.serialize(BinaryXNode("AssetRef", listOf(BinaryXAttribute.ofString("Type", "AssetRefAnalyser.AssetReferenceSet")), children = listOf(base)))
    }

    private fun waveFixture(): ByteArray =
        ByteBuffer.allocate(44 + 320).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(356).put("WAVEfmt ".encodeToByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            .put("data".encodeToByteArray()).putInt(320).putShort(0x1234).array()

    private class RuntimeConfig : InstallerConfigStore {
        override var preferredBackend = AccessBackend.SAF
        override var userSelectedBackend = true
        override var safTreeUri: String? = "content://com.android.externalstorage.documents/tree/primary:Documents/Phase42Fixture"
        override var shizukuDestinationPath: String? = null
        override var rootDestinationPath: String? = null
    }

    private class PrivateResourceSession(private val root: File) : PackageFileSession {
        override val backend = AccessBackend.SAF
        override val executorUid: Int? = null
        override val destinationKey = root.absolutePath
        override val destinationLabel = "Phase 4.2 instrumentation workspace"

        private fun path(relative: String) = File(root, relative).canonicalFile.also {
            require(it.toPath().startsWith(root.canonicalFile.toPath()))
        }

        override fun exists(relativePath: String) = path(relativePath).isFile

        override fun readToFile(relativePath: String, destination: File, maxBytes: Long): Long {
            val source = path(relativePath)
            require(source.length() <= maxBytes)
            source.copyTo(destination, overwrite = true)
            return destination.length()
        }

        override fun writeFromFile(relativePath: String, source: File, expectedBytes: Long) {
            val file = path(relativePath)
            source.copyTo(file, overwrite = true)
            check(file.length() == expectedBytes)
        }

        override fun deleteAndPrune(relativePath: String) = path(relativePath).delete()
        override fun close() = Unit
    }
}
