package com.lunarmod.asset

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir

class FixturePackageTest {
    @TempDir lateinit var temp: Path
    private val context = TargetContext("sandbox-demo", "1.0.0", 34)
    private val fixtures = Path.of(System.getProperty("user.dir")).resolve("../../fixtures").normalize()

    @Test fun validSyntheticFixtureIsAccepted() {
        val result = AssetEngine().applyPackage(fixtures.resolve("valid/synthetic-valid.lmpkg"), temp.resolve("target"), context)
        assertEquals(OperationState.COMPLETED, result.state)
    }

    @Test fun invalidFixturesAreRejectedWithExpectedErrors() {
        val expected = mapOf(
            "invalid-manifest.lmpkg" to EngineError.INVALID_MANIFEST,
            "unsupported-schema.lmpkg" to EngineError.UNSUPPORTED_SCHEMA,
            "incorrect-checksum.lmpkg" to EngineError.INTEGRITY_FAILURE,
            "path-traversal.lmpkg" to EngineError.UNSAFE_ARCHIVE,
            "missing-dependency.lmpkg" to EngineError.DEPENDENCY_FAILURE,
            "missing-resource.lmpkg" to EngineError.MISSING_RESOURCE,
        )
        expected.forEach { (name, error) ->
            val target = temp.resolve(name.replace('.', '-'))
            Files.createDirectories(target)
            val result = AssetEngine().applyPackage(fixtures.resolve("invalid/$name"), target, context)
            assertEquals(error, result.error, name)
        }
    }
}
