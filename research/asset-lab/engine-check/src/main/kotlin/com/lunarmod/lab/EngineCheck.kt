package com.lunarmod.lab

import com.google.gson.Gson
import com.lunarmod.asset.AssetEngine
import com.lunarmod.asset.EngineError
import com.lunarmod.asset.OperationState
import com.lunarmod.asset.TargetContext
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID

fun main() {
    val repo = Path.of("").toAbsolutePath().normalize()
    check(Files.isRegularFile(repo.resolve("AGENTS.md")))
    val sandbox = repo.resolve("experiments/sandbox-target/phase-2.5").normalize()
    val target = sandbox.resolve(UUID.randomUUID().toString())
    check(target.startsWith(sandbox))
    val original = "self-created-baseline\n".toByteArray()
    Files.createDirectories(target.resolve("resources"))
    Files.write(target.resolve("resources/triangle.obj"), original)
    val pkg = repo.resolve("research/asset-lab/output/synthetic-asset-lab.lmpkg")
    val engine = AssetEngine()
    val rejected = engine.applyPackage(pkg, target, TargetContext("sandbox-demo", "9.0.0", 34))
    check(rejected.error == EngineError.INCOMPATIBLE_TARGET)
    check(Files.readAllBytes(target.resolve("resources/triangle.obj")).contentEquals(original))
    check(!Files.exists(target.resolve("resources/checker.ppm")))
    val applied = engine.applyPackage(pkg, target, TargetContext("sandbox-demo", "1.0.0", 34))
    check(applied.state == OperationState.COMPLETED) { applied.toString() }
    val report = Gson().fromJson(Files.readString(repo.resolve("docs/research/phase-2.5/evidence/synthetic-package-analysis.json")), Map::class.java)
    @Suppress("UNCHECKED_CAST")
    val resources = (report["manifest"] as Map<String, Any>)["resources"] as List<Map<String, Any>>
    resources.forEach { resource ->
        val file = target.resolve(resource["path"].toString())
        val hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)).joinToString("") { "%02x".format(it) }
        check(hash == resource["sha256"])
    }
    val restored = engine.restore(target, applied.operationId!!)
    check(restored.state == OperationState.ROLLED_BACK) { restored.toString() }
    check(Files.readAllBytes(target.resolve("resources/triangle.obj")).contentEquals(original))
    check(!Files.exists(target.resolve("resources/checker.ppm")))
    val result = mapOf("scope" to "SYNTHETIC_ONLY", "target" to repo.relativize(target).toString(), "checks" to listOf("incompatible-target-rejected-without-mutation", "package-applied-and-each-hash-verified", "original-restored-and-new-resources-removed"), "result" to "PASS", "gameCompatibility" to "NOT RUN")
    Files.writeString(repo.resolve("docs/research/phase-2.5/evidence/engine-check.json"), Gson().toJson(result) + "\n")
    println("ASSET_LAB_ENGINE_PASS " + Gson().toJson(result))
}
