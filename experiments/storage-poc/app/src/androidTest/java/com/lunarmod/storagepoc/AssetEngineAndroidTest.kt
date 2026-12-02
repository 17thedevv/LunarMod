package com.lunarmod.storagepoc

import android.os.Build
import android.os.Debug
import android.os.StatFs
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.lunarmod.asset.AssetEngine
import com.lunarmod.asset.AssetLicense
import com.lunarmod.asset.AssetManifest
import com.lunarmod.asset.AssetResource
import com.lunarmod.asset.FailurePoint
import com.lunarmod.asset.OperationState
import com.lunarmod.asset.Provenance
import com.lunarmod.asset.TargetContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssetEngineAndroidTest {
    private data class Payload(val id: String, val path: String, val byteCount: Long, val seed: Long, val sha256: String)

    @Test fun sharedAssetEngineAppliesVerifiesRestoresAndRecoversInAndroidPrivateStorage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val work = File(context.filesDir, "asset-engine-android-check").apply { deleteRecursively(); mkdirs() }
        try {
            val target = File(work, "target").apply { mkdirs() }
            val resources = File(target, "resources").apply { mkdirs() }
            val texture = File(resources, "blue.texture")
            texture.writeText("android-original-resource")
            val archive = File(work, "android-small.lmpkg")
            val newPayload = payload("android-blue", "resources/blue.texture", "android-new-resource".toByteArray().size.toLong(), 7L)
            createPackage(archive.toPath(), listOf(newPayload))
            val engine = AssetEngine()
            val contextInfo = TargetContext("sandbox-android", "1.0.0", Build.VERSION.SDK_INT)
            val applied = engine.applyPackage(archive.toPath(), target.toPath(), contextInfo)
            assertEquals(OperationState.COMPLETED, applied.state)
            assertEquals(newPayload.sha256, sha256(texture))
            assertEquals(OperationState.ROLLED_BACK, engine.restore(target.toPath(), applied.operationId!!).state)
            assertEquals("android-original-resource", texture.readText())

            val interrupted = engine.applyPackage(archive.toPath(), target.toPath(), contextInfo, FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE)
            assertEquals(OperationState.RECOVERY_REQUIRED, interrupted.state)
            assertEquals(OperationState.ROLLED_BACK, AssetEngine().recover(target.toPath()).state)
            assertEquals("android-original-resource", texture.readText())
            Log.i(TAG, "ASSET_ENGINE_ANDROID_PASS api=${Build.VERSION.SDK_INT} apply=true verify=true restore=true journalRecovery=true")
        } finally { work.deleteRecursively() }
    }

    @Test fun benchmarkSyntheticPackagesAt10_50_100MiBOnEmulator() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val work = File(context.filesDir, "asset-engine-benchmark-android").apply { deleteRecursively(); mkdirs() }
        try {
            for (sizeMiB in listOf(10, 50, 100)) {
                runBenchmarkCase(work, sizeMiB)
            }
        } finally { work.deleteRecursively() }
    }

    private fun runBenchmarkCase(work: File, totalMiB: Int) {
        val caseRoot = File(work, "${totalMiB}mib").apply { mkdirs() }
        val target = File(caseRoot, "target").apply { mkdirs() }
        val targetResources = File(target, "resources").apply { mkdirs() }
        val chunksMiB = if (totalMiB <= 64) listOf(totalMiB) else listOf(totalMiB / 2, totalMiB - totalMiB / 2)
        val payloads = chunksMiB.mapIndexed { index, mib ->
            val resourcePath = "resources/payload-$index.bin"
            val byteCount = mib.toLong() * MIB
            val seed = 6000L + totalMiB * 10L + index
            val descriptor = payload("payload-$index", resourcePath, byteCount, seed)
            val original = File(targetResources, "payload-$index.bin")
            val originalBytes = ByteArray(32 * 1024) { (index + 13).toByte() }
            original.outputStream().buffered().use { output ->
                var remaining = byteCount
                while (remaining > 0) {
                    val amount = minOf(remaining, originalBytes.size.toLong()).toInt()
                    output.write(originalBytes, 0, amount)
                    remaining -= amount
                }
            }
            descriptor
        }
        val archive = File(caseRoot, "synthetic-${totalMiB}mib.lmpkg")
        createPackage(archive.toPath(), payloads)
        val fileBase = caseRoot.absolutePath
        val freeBefore = StatFs(fileBase).availableBytes
        val baselinePss = Debug.getPss()
        val peakPss = AtomicLong(baselinePss)
        val minimumFree = AtomicLong(freeBefore)
        val sampling = AtomicBoolean(true)
        val sampler = Thread({
            while (sampling.get()) {
                peakPss.accumulateAndGet(Debug.getPss()) { old, current -> maxOf(old, current) }
                minimumFree.accumulateAndGet(StatFs(fileBase).availableBytes) { old, current -> minOf(old, current) }
                try { Thread.sleep(20) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
            }
        }, "asset-engine-benchmark-sampler").apply { isDaemon = true; start() }
        val contextInfo = TargetContext("sandbox-android", "1.0.0", Build.VERSION.SDK_INT)
        val applyStart = System.nanoTime()
        val result = try { AssetEngine().applyPackage(archive.toPath(), target.toPath(), contextInfo) }
        finally { sampling.set(false); sampler.join() }
        val applyMillis = (System.nanoTime() - applyStart) / 1_000_000
        assertEquals("${totalMiB} MiB package apply", OperationState.COMPLETED, result.state)
        val backupRoot = File(target, ".lunarmod/backups/${result.operationId}")
        val backupBytes = backupRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val freeAfterApply = StatFs(fileBase).availableBytes
        val restoreStart = System.nanoTime()
        val restored = AssetEngine().restore(target.toPath(), result.operationId!!)
        val restoreMillis = (System.nanoTime() - restoreStart) / 1_000_000
        assertEquals("${totalMiB} MiB package restore", OperationState.ROLLED_BACK, restored.state)
        payloads.forEachIndexed { index, payload ->
            val original = File(targetResources, "payload-$index.bin")
            assertEquals("original resource size", payload.byteCount, original.length())
            assertTrue("original resource contents", original.inputStream().use { it.read() == (index + 13) })
        }
        val zipBytes = archive.length()
        val minimumFreeBytes = minOf(minimumFree.get(), freeAfterApply)
        val extraStorage = (freeBefore - minimumFreeBytes).coerceAtLeast(0)
        val pssDeltaKb = (peakPss.get() - baselinePss).coerceAtLeast(0)
        Log.i(TAG, "ANDROID_ASSET_ENGINE_BENCH sizeMiB=$totalMiB zipBytes=$zipBytes expandedBytes=${totalMiB.toLong() * MIB} applyMs=$applyMillis restoreMs=$restoreMillis peakPssKb=${peakPss.get()} pssDeltaKb=$pssDeltaKb extraStoragePeakBytes=$extraStorage retainedBackupBytes=$backupBytes api=${Build.VERSION.SDK_INT} device=emulator")
    }

    private fun payload(id: String, path: String, byteCount: Long, seed: Long): Payload =
        Payload(id, path, byteCount, seed, randomDigest(byteCount, seed))

    private fun randomDigest(byteCount: Long, seed: Long): String {
        val random = Random(seed)
        val buffer = ByteArray(32 * 1024)
        val digest = MessageDigest.getInstance("SHA-256")
        var remaining = byteCount
        while (remaining > 0) {
            random.nextBytes(buffer)
            val amount = minOf(remaining, buffer.size.toLong()).toInt()
            digest.update(buffer, 0, amount)
            remaining -= amount
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun createPackage(destination: Path, payloads: List<Payload>) {
        val resources = payloads.map { item ->
            AssetResource(item.id, item.path, "TEXTURE", item.byteCount, item.sha256, emptyList())
        }
        val manifest = AssetManifest(
            packageId = "synthetic.android.${payloads.sumOf { it.byteCount } / MIB}mib",
            schemaVersion = 1,
            packageVersion = "1.0.0",
            targetId = "sandbox-android",
            compatibleTargetVersions = listOf("1.0.0"),
            minimumAndroidApi = 26,
            resources = resources,
            provenance = Provenance("LunarMod test", "LunarMod project", "https://example.invalid/synthetic", "self-created-fixture"),
            license = AssetLicense("CC0-1.0", "https://creativecommons.org/publicdomain/zero/1.0/"),
        )
        Files.createDirectories(destination.parent)
        ZipOutputStream(destination.toFile().outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write(Gson().toJson(manifest).toByteArray()); zip.closeEntry()
            payloads.forEach { item ->
                zip.putNextEntry(ZipEntry(item.path))
                val random = Random(item.seed)
                val buffer = ByteArray(32 * 1024)
                var remaining = item.byteCount
                while (remaining > 0) {
                    random.nextBytes(buffer)
                    val amount = minOf(remaining, buffer.size.toLong()).toInt()
                    zip.write(buffer, 0, amount)
                    remaining -= amount
                }
                zip.closeEntry()
            }
        }
    }

    companion object {
        private const val TAG = "AndroidAssetEngine"
        private const val MIB = 1024L * 1024L
    }
}
