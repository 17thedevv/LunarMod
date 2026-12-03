package com.lunarmod.asset

import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class AssetEngineTest {
    @TempDir lateinit var temp: Path
    private val context = TargetContext("sandbox-demo", "1.0.0", 34)

    private fun freshTarget(): Path = temp.resolve("target").also(Files::createDirectories)

    private fun packageFile(
        pathOverride: String? = null,
        resourcesOverride: List<AssetResource>? = null,
        archiveEntriesOverride: Map<String, ByteArray>? = null,
        schemaVersion: Int = 1,
        targetVersion: String = "1.0.0",
        manifestOverride: String? = null,
    ): Path {
        val payloads = linkedMapOf(
            "resources/blue.texture" to "synthetic-texture-blue".toByteArray(),
            "resources/blue.material" to "synthetic-material-blue".toByteArray(),
        )
        val resources = resourcesOverride ?: listOf(
            resource("texture-blue", "resources/blue.texture", "TEXTURE", payloads.getValue("resources/blue.texture"), emptyList()),
            resource("material-blue", pathOverride ?: "resources/blue.material", "MATERIAL", payloads.getValue("resources/blue.material"), listOf("texture-blue")),
        )
        if (pathOverride != null) payloads[pathOverride] = payloads.remove("resources/blue.material")!!
        val json = manifestOverride ?: Gson().toJson(
            AssetManifest(
                packageId = "synthetic.blue", schemaVersion = schemaVersion, packageVersion = "1.0.0",
                targetId = "sandbox-demo", compatibleTargetVersions = listOf(targetVersion), minimumAndroidApi = 23,
                resources = resources,
                provenance = Provenance("Fixture author", "LunarMod test", "https://example.invalid/fixture", "self-created-fixture"),
                license = AssetLicense("CC0-1.0", "https://creativecommons.org/publicdomain/zero/1.0/"),
            ),
        )
        val entries = archiveEntriesOverride ?: payloads
        return temp.resolve("package-${System.nanoTime()}.lmpkg").also { out ->
            ZipOutputStream(Files.newOutputStream(out)).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json")); zip.write(json.toByteArray()); zip.closeEntry()
                entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            }
        }
    }

    private fun resource(id: String, path: String, type: String, bytes: ByteArray, dependencies: List<String>) = AssetResource(
        id = id, path = path, type = type, sizeBytes = bytes.size.toLong(),
        sha256 = bytes.sha256(), dependencies = dependencies,
    )

    private fun ByteArray.sha256() = java.security.MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

    @Test fun T01_validPackageIsAppliedAndVerified() {
        val target = freshTarget(); val pkg = packageFile()
        val states = mutableListOf<OperationState>()
        val result = AssetEngine(stateListener = states::add).applyPackage(pkg, target, context)
        assertEquals(OperationState.COMPLETED, result.state)
        assertEquals(listOf(OperationState.VALIDATING, OperationState.STAGING, OperationState.BACKING_UP,
            OperationState.APPLYING, OperationState.VERIFYING, OperationState.COMPLETED), states)
        assertEquals("synthetic-texture-blue", Files.readString(target.resolve("resources/blue.texture")))
        assertTrue(Files.exists(target.resolve(".lunarmod/backups/${result.operationId}/restore.json")))
    }

    @Test fun T02_invalidManifestIsRejected() {
        val result = AssetEngine().applyPackage(packageFile(manifestOverride = "{broken"), freshTarget(), context)
        assertEquals(EngineError.INVALID_MANIFEST, result.error)
    }

    @Test fun T03_unsupportedSchemaIsRejected() {
        val result = AssetEngine().applyPackage(packageFile(schemaVersion = 9), freshTarget(), context)
        assertEquals(EngineError.UNSUPPORTED_SCHEMA, result.error)
    }

    @Test fun T04_incorrectChecksumIsRejected() {
        val pkg = packageFile()
        val entries = readZip(pkg).toMutableMap()
        val manifest = entries.getValue("manifest.json").decodeToString().replace(Regex("[0-9a-f]{64}"), "0".repeat(64))
        entries["manifest.json"] = manifest.toByteArray()
        val corrupt = zipFrom(entries)
        assertEquals(EngineError.INTEGRITY_FAILURE, AssetEngine().applyPackage(corrupt, freshTarget(), context).error)
    }

    @Test fun T05_incompatibleTargetVersionIsRejected() {
        val result = AssetEngine().applyPackage(packageFile(targetVersion = "2.0.0"), freshTarget(), context)
        assertEquals(EngineError.INCOMPATIBLE_TARGET, result.error)
    }

    @Test fun T06_missingResourceIsRejected() {
        val all = readZip(packageFile()); all.remove("resources/blue.material")
        val result = AssetEngine().applyPackage(zipFrom(all), freshTarget(), context)
        assertEquals(EngineError.MISSING_RESOURCE, result.error)
    }

    @Test fun T07_insufficientStorageIsReported() {
        val result = AssetEngine().applyPackage(packageFile(), freshTarget(), context, FailurePoint.INSUFFICIENT_STORAGE)
        assertEquals(EngineError.INSUFFICIENT_STORAGE, result.error)
    }

    @Test fun T08_permissionDeniedIsReported() {
        val result = AssetEngine().applyPackage(packageFile(), freshTarget(), context, FailurePoint.DENY_PERMISSION)
        assertEquals(EngineError.PERMISSION_DENIED, result.error)
    }

    @Test fun T09_permissionRevocationAfterBackupLeavesTargetUntouched() {
        val target = freshTarget(); val destination = target.resolve("resources/blue.texture")
        Files.createDirectories(destination.parent); Files.writeString(destination, "original")
        val result = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.REVOKE_AFTER_BACKUP)
        assertEquals(EngineError.PERMISSION_REVOKED, result.error)
        assertEquals("original", Files.readString(destination))
    }

    @Test fun T10_interruptedOperationIsRecoverable() {
        val target = freshTarget(); val destination = target.resolve("resources/blue.texture")
        Files.createDirectories(destination.parent); Files.writeString(destination, "original")
        val result = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE)
        assertEquals(OperationState.RECOVERY_REQUIRED, result.state)
        assertEquals(OperationState.ROLLED_BACK, AssetEngine().recover(target).state)
        assertEquals("original", Files.readString(destination))
    }

    @Test fun T11_failedReplacementIsReported() {
        val target = freshTarget(); Files.createDirectories(target.resolve("resources")); Files.writeString(target.resolve("resources/blue.texture"), "original")
        val result = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.REPLACE_AFTER_FIRST)
        assertEquals(OperationState.ROLLED_BACK, result.state)
        assertEquals(EngineError.REPLACEMENT_FAILED, result.error)
        assertEquals("original", Files.readString(target.resolve("resources/blue.texture")))
        assertFalse(Files.exists(target.resolve("resources/blue.material")))
    }

    @Test fun T12_successfulRollbackRestoresEveryPriorResource() {
        val target = freshTarget(); Files.createDirectories(target.resolve("resources"))
        Files.writeString(target.resolve("resources/blue.texture"), "old-texture")
        Files.writeString(target.resolve("resources/blue.material"), "old-material")
        val result = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.REPLACE_AFTER_FIRST)
        assertEquals(OperationState.ROLLED_BACK, result.state)
        assertEquals("old-texture", Files.readString(target.resolve("resources/blue.texture")))
        assertEquals("old-material", Files.readString(target.resolve("resources/blue.material")))
    }

    @Test fun T13_failedRollbackRetainsRecoveryData() {
        val target = freshTarget(); Files.createDirectories(target.resolve("resources")); Files.writeString(target.resolve("resources/blue.texture"), "old")
        val result = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.FAIL_ROLLBACK)
        assertEquals(OperationState.RECOVERY_REQUIRED, result.state)
        assertTrue(Files.exists(target.resolve(".lunarmod/operation.json")))
        assertTrue(Files.exists(target.resolve(".lunarmod/backups/${result.operationId}/resources/blue.texture")))
    }

    @Test fun T14_repeatedApplyAndExplicitRestoreWork() {
        val target = freshTarget(); val pkg = packageFile(); val engine = AssetEngine()
        val first = engine.applyPackage(pkg, target, context)
        val second = engine.applyPackage(pkg, target, context)
        assertEquals(OperationState.COMPLETED, first.state); assertEquals(OperationState.COMPLETED, second.state)
        assertEquals(OperationState.ROLLED_BACK, engine.restore(target, second.operationId!!).state)
        assertEquals("synthetic-texture-blue", Files.readString(target.resolve("resources/blue.texture")))
    }

    @Test fun T15_concurrentTargetOperationIsRejected() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val engine = AssetEngine(afterLock = { entered.countDown(); release.await(5, TimeUnit.SECONDS) })
        val executor = Executors.newSingleThreadExecutor()
        try {
            val target = freshTarget(); val pkg = packageFile()
            val first = executor.submit<EngineResult> { engine.applyPackage(pkg, target, context) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val second = engine.applyPackage(pkg, target, context)
            assertEquals(EngineError.OPERATION_CONFLICT, second.error)
            release.countDown(); assertEquals(OperationState.COMPLETED, first.get(10, TimeUnit.SECONDS).state)
        } finally { release.countDown(); executor.shutdownNow() }
    }

    @Test fun T16_malformedZipIsRejected() {
        val malformed = temp.resolve("broken.lmpkg"); Files.writeString(malformed, "not a zip")
        assertEquals(EngineError.INVALID_MANIFEST, AssetEngine().applyPackage(malformed, freshTarget(), context).error)
    }

    @Test fun T17_archivePathTraversalIsRejected() {
        val all = readZip(packageFile()).toMutableMap(); all["../escape.txt"] = "bad".toByteArray()
        assertEquals(EngineError.UNSAFE_ARCHIVE, AssetEngine().applyPackage(zipFrom(all), freshTarget(), context).error)
    }

    @Test fun T18_excessiveExpandedSizeIsRejected() {
        val result = AssetEngine(maxExpandedBytes = 8).applyPackage(packageFile(), freshTarget(), context)
        assertEquals(EngineError.SIZE_LIMIT_EXCEEDED, result.error)
    }

    @Test fun T19_missingDependencyIsRejected() {
        val badResources = listOf(
            AssetResource("texture-blue", "resources/blue.texture", "TEXTURE", 22, "0".repeat(64), listOf("missing-resource")),
            AssetResource("material-blue", "resources/blue.material", "MATERIAL", 23, "0".repeat(64), emptyList()),
        )
        val result = AssetEngine().applyPackage(packageFile(resourcesOverride = badResources), freshTarget(), context)
        assertEquals(EngineError.DEPENDENCY_FAILURE, result.error)
    }

    @Test fun T20_newEngineRecoversJournalAfterRestart() {
        val target = freshTarget(); val original = target.resolve("resources/blue.texture")
        Files.createDirectories(original.parent); Files.writeString(original, "pre-restart")
        val interrupted = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE)
        assertEquals(OperationState.RECOVERY_REQUIRED, interrupted.state)
        val afterRestart = AssetEngine().recover(target)
        assertEquals(OperationState.ROLLED_BACK, afterRestart.state)
        assertEquals("pre-restart", Files.readString(original))
    }

    @Test fun T21_partialRollbackKeepsConsumedBackupsForRetry() {
        val target = freshTarget(); Files.createDirectories(target.resolve("resources"))
        val texture = target.resolve("resources/blue.texture")
        val material = target.resolve("resources/blue.material")
        Files.writeString(texture, "old-texture")
        Files.writeString(material, "old-material")
        val failed = AssetEngine().applyPackage(packageFile(), target, context, FailurePoint.FAIL_ROLLBACK_AFTER_FIRST)
        assertEquals(OperationState.RECOVERY_REQUIRED, failed.state)
        assertEquals("old-texture", Files.readString(texture))
        val backupTexture = target.resolve(".lunarmod/backups/${failed.operationId}/resources/blue.texture")
        assertTrue(Files.exists(backupTexture))
        assertEquals("old-texture", Files.readString(backupTexture))
        assertEquals(OperationState.ROLLED_BACK, AssetEngine().recover(target).state)
        assertEquals("old-texture", Files.readString(texture))
        assertEquals("old-material", Files.readString(material))
        assertTrue(Files.exists(backupTexture), "backup remains available after recovery")
    }

    @Test fun T22_corruptBackupIsRejectedBeforeReplacingInstalledFile() {
        val target = freshTarget()
        val texture = target.resolve("resources/blue.texture")
        Files.createDirectories(texture.parent)
        Files.writeString(texture, "old-texture")
        val engine = AssetEngine()
        val installed = engine.applyPackage(packageFile(), target, context)
        assertEquals(OperationState.COMPLETED, installed.state)
        val operationId = checkNotNull(installed.operationId)
        val appliedText = Files.readString(texture)
        val backup = target.resolve(".lunarmod/backups/$operationId/resources/blue.texture")
        Files.writeString(backup, "bad-backup")
        val restore = engine.restore(target, operationId)
        assertEquals(OperationState.RECOVERY_REQUIRED, restore.state)
        assertEquals(appliedText, Files.readString(texture))
        Files.writeString(backup, "old-texture")
        assertEquals(OperationState.ROLLED_BACK, engine.recover(target).state)
        assertEquals("old-texture", Files.readString(texture))
    }

    @Test fun T23_completedRecoveryHasAReproducibleMarkerForRoomReconciliation() {
        val target = freshTarget()
        val texture = target.resolve("resources/blue.texture")
        Files.createDirectories(texture.parent)
        Files.writeString(texture, "pre-recovery")
        val interrupted = AssetEngine().applyPackage(packageFile(), target, context,
            FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE)
        assertEquals(OperationState.RECOVERY_REQUIRED, interrupted.state)

        assertEquals(OperationState.ROLLED_BACK, AssetEngine().recover(target).state)
        val marker = target.resolve(".lunarmod/backups/${interrupted.operationId}/recovery.json")
        assertTrue(Files.isRegularFile(marker))
        assertEquals(OperationState.COMPLETED, AssetEngine().verifyRestored(target, marker).state)
        assertEquals("pre-recovery", Files.readString(texture))

        Files.writeString(texture, "changed-after-marker")
        val invalid = AssetEngine().verifyRestored(target, marker)
        assertEquals(OperationState.FAILED, invalid.state)
        assertEquals(EngineError.VERIFICATION_FAILED, invalid.error)
    }

    private fun readZip(path: Path): MutableMap<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        java.util.zip.ZipFile(path.toFile()).use { zip -> zip.entries().asSequence().forEach { entry -> result[entry.name] = zip.getInputStream(entry).use { it.readBytes() } } }
        return result
    }

    private fun zipFrom(entries: Map<String, ByteArray>): Path = temp.resolve("altered-${System.nanoTime()}.lmpkg").also { path ->
        ZipOutputStream(Files.newOutputStream(path)).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }
}
