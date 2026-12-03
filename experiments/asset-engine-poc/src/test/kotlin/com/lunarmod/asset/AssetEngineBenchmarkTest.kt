package com.lunarmod.asset

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir

class AssetEngineBenchmarkTest {
    @TempDir lateinit var target: Path

    @Test fun writeReproducibleSyntheticWorkloadMeasurements() {
        val root = Path.of(System.getProperty("user.dir")).resolve("../..").normalize()
        val pkg = root.resolve("fixtures/valid/synthetic-valid.lmpkg")
        val baseline = root.resolve("experiments/sandbox-target/resources")
        val resources = target.resolve("resources")
        Files.createDirectories(resources)
        val applyMillis = mutableListOf<Long>()
        val restoreMillis = mutableListOf<Long>()
        var backupBytes = 0L
        val packageBytes = Files.size(pkg)
        repeat(20) { index ->
            Files.copy(baseline.resolve("blue.texture"), resources.resolve("blue.texture"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            Files.copy(baseline.resolve("blue.material"), resources.resolve("blue.material"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            val apply = AssetEngine().applyPackage(pkg, target, TargetContext("sandbox-demo", "1.0.0", 34))
            assertEquals(OperationState.COMPLETED, apply.state)
            applyMillis += apply.elapsedMillis
            val backup = target.resolve(".lunarmod/backups/${apply.operationId}")
            backupBytes = Files.walk(backup).use { paths -> paths.filter(Files::isRegularFile).mapToLong(Files::size).sum() }
            val restoreStart = System.nanoTime()
            val restore = AssetEngine().restore(target, apply.operationId!!)
            assertEquals(OperationState.ROLLED_BACK, restore.state)
            restoreMillis += (System.nanoTime() - restoreStart) / 1_000_000
        }
        val out = Path.of(System.getProperty("user.dir")).resolve("build/benchmarks/asset-engine-benchmark.csv")
        Files.createDirectories(out.parent)
        val content = buildString {
            appendLine("metric,value,unit,notes")
            appendLine("iterations,20,count,synthetic fixture apply plus restore")
            appendLine("package_size,$packageBytes,bytes,valid fixture ZIP")
            appendLine("expanded_resource_bytes,${Files.size(baseline.resolve("blue.texture")) + Files.size(baseline.resolve("blue.material"))},bytes,synthetic fixture resources only")
            appendLine("apply_median,${percentile(applyMillis, 0.50)},milliseconds,includes validation staging backup replacement and verification")
            appendLine("apply_p95,${percentile(applyMillis, 0.95)},milliseconds,includes validation staging backup replacement and verification")
            appendLine("restore_median,${percentile(restoreMillis, 0.50)},milliseconds,backup restore on synthetic target")
            appendLine("restore_p95,${percentile(restoreMillis, 0.95)},milliseconds,backup restore on synthetic target")
            appendLine("last_operation_backup_size,$backupBytes,bytes,backup file bytes including restore metadata")
            appendLine("peak_memory,NOT_MEASURED,bytes,requires a profiler and was not inferred from heap snapshots")
        }
        Files.writeString(out, content)
    }

    private fun percentile(values: List<Long>, p: Double): Long = values.sorted().let { it[((it.size - 1) * p).toInt()] }
}
