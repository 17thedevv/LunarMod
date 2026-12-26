package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkinGenerationEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val version = "1.64.1"
    private val patch = "1.64.1.15"
    private val prefix = "Resources/$version/"
    private val assetRef = prefix + "AssetRefs/Hero/150_AssetRef.bytes"
    private val task = SkinTransformTask(15000, 15009)

    @Test
    fun resolvesExactKeysAndRetainsFailuresAndClosedCycles() {
        val fixture = temp.newFile().toPath()
        Files.write(fixture, byteArrayOf(3, 7))
        val path = prefix + "assetbundle/model.assetbundle"
        val digest = VerifiedModPayload.sha256(fixture)
        fun key(value: String) = SkinDependencyKey(SkinDependencyKind.PREFAB, value)
        fun binding(
            name: String,
            file: String = path,
            version: String = patch,
            id: String = name,
            status: SkinDependencyStatus = SkinDependencyStatus.RESOLVED,
            dependencies: List<SkinDependencyKey> = emptyList(),
        ) = SkinDependencyBinding(key(name), version, file, digest, id, "Fixture object index", dependencies, true, status)
        val graph = SkinDependencyResolver.resolve(
            150, 15009, patch,
            listOf("present", "unscanned", "model.assetbundle", "absent", "other-revision", "duplicate", "protected", "unsupported")
                .map { SkinDependencySeed(key(it), SkinDependencyOrigin(assetRef, "Exact fixture key")) },
            listOf(
                binding("present", dependencies = listOf(key("child"))), binding("child", dependencies = listOf(key("present"))),
                binding("absent", file = prefix + "assetbundle/absent.assetbundle"),
                binding("other-revision", version = "1.64.1.16"), binding("duplicate", id = "Object A"),
                binding("duplicate", id = "Object B"),
                binding("protected", status = SkinDependencyStatus.PROTECTED),
                binding("unsupported", status = SkinDependencyStatus.UNSUPPORTED),
                binding("unscanned", file = prefix + "assetbundle/no-digest.assetbundle"),
            ),
            SkinResourceInventory(mapOf(path to fixture), setOf(prefix + "assetbundle/no-digest.assetbundle"), true),
        )
        val states = graph.nodes.associate { it.key.logicalPath to it.status }
        assertEquals(SkinDependencyStatus.RESOLVED, states["present"])
        assertEquals(SkinDependencyStatus.RESOLVED, states["child"])
        assertEquals(SkinDependencyStatus.UNVERIFIED, states["model.assetbundle"])
        assertEquals(SkinDependencyStatus.UNVERIFIED, states["unscanned"])
        assertEquals(SkinDependencyStatus.MISSING, states["absent"])
        assertEquals(SkinDependencyStatus.VERSION_MISMATCH, states["other-revision"])
        assertEquals(SkinDependencyStatus.AMBIGUOUS, states["duplicate"])
        assertEquals(SkinDependencyStatus.PROTECTED, states["protected"])
        assertEquals(SkinDependencyStatus.UNSUPPORTED, states["unsupported"])
        assertFalse(graph.complete)
        assertTrue(SkinDependencyEdge(key("child"), key("present")) in graph.edges)
    }

    @Test
    fun actionUpdatesOnlyTypedFieldsAndPreservesOpaqueMembers() {
        val source = """
            <Project>
              <!-- value="old" -->
              <Track eventType="TriggerParticle">
                <String value='old' name='resourceName' optional='opaque'/>
                <String name="prefabName" value="next"/>
                <String name="unknownField" value="old"/>
                <Int name="resourceName" value="old"/>
              </Track>
              <Other><String name="resourceName" value="old"/></Other>
            </Project>
        """.trimIndent().encodeToByteArray()
        val opaque = AovZstdEnvelope.PROTECTED_PREFIX + byteArrayOf(1, 2, 3)
        val archive = nestedZip(mapOf("project.xml" to AovZstdEnvelope.encode(source, null), "opaque" to opaque))
        val changes = mapOf("old" to "next", "next" to "last & final")
        val output = SkinModTransformer.transformActionPackage(archive, changes, null, "fixture")
        assertArrayEquals(output.outputZipBytes, SkinModTransformer.transformActionPackage(archive, changes, null, "fixture").outputZipBytes)
        assertEquals(listOf("next", "last & final"), output.diffs.map { it.after })
        val members = PrefabReferenceIndexer.readZipMembersSafely(output.outputZipBytes)
        assertArrayEquals(opaque, members["opaque"])
        val doc = PrefabReferenceIndexer.parseActionXml(AovZstdEnvelope.decode(members.getValue("project.xml"), null))
        val fields = PrefabReferenceIndexer.actionStrings(doc).map { it.second }
        assertEquals(listOf("next", "last & final", "old"), fields.map { it.getAttribute("value") })
        assertEquals("opaque", fields.first().getAttribute("optional"))
        assertEquals(4, doc.getElementsByTagName("String").length)
        assertArrayEquals(source, AovZstdEnvelope.decode(PrefabReferenceIndexer.readZipMembersSafely(archive).getValue("project.xml"), null))
    }

    @Test
    fun generatesClassificationsFromVerifiedFixtureDependenciesAndRepeatsBytes() {
        val effect = "prefab_skill_effects/hero_skill_effects/150_fixture/fixture_hurt"
        val before = AovZstdEnvelope.encode(assetRef(effect), null)
        val transformed = SkinModTransformer.transformAssetRef(assetRef(effect), 150, 15009, assetRef)
        val after = AovZstdEnvelope.encode(transformed.outputBinaryX, null)
        val plan = SkinBuildPlan(version, listOf(task), mapOf(assetRef to after), transformed.diffs, emptyList())
        val effectKey = SkinDependencyKey(SkinDependencyKind.SKILL_EFFECT, transformed.pathRewriteMap.getValue(effect))
        val modelKey = SkinDependencyKey(SkinDependencyKind.MESH, "fixture/model/mesh")
        val textureKey = SkinDependencyKey(SkinDependencyKind.TEXTURE, "fixture/model/texture")
        val animationKey = SkinDependencyKey(SkinDependencyKind.ANIMATION, "fixture/model/idle")
        val materialKey = SkinDependencyKey(SkinDependencyKind.MATERIAL, "fixture/model/material")
        val bankOne = SkinDependencyKey(SkinDependencyKind.SOUND_BANK, "Fixture_15009_VO")
        val bankTwo = SkinDependencyKey(SkinDependencyKind.SOUND_BANK, "Fixture_15009_SFX")
        val soundEvent = SkinDependencyKey(SkinDependencyKind.SOUND_EVENT, "Fixture_cast")
        val root = SkinDependencyKey(SkinDependencyKind.SKIN, "15009")
        val physicalKeys = listOf(effectKey, modelKey, textureKey, animationKey, materialKey, bankOne, bankTwo)
        val files = physicalKeys.associateWith { key ->
            temp.newFile().toPath().also { Files.writeString(it, "LunarMod test fixture: ${key.logicalPath}") }
        }
        fun destination(key: SkinDependencyKey): String = if (key.kind == SkinDependencyKind.SOUND_BANK) {
            prefix + "Sound/${key.logicalPath}.bnk"
        } else prefix + "assetbundle/${key.kind.name.lowercase()}.assetbundle"
        fun binding(key: SkinDependencyKey, path: String, hash: String, dependencies: List<SkinDependencyKey>) =
            SkinDependencyBinding(key, patch, path, hash, key.logicalPath, "LunarMod authored graph fixture", dependencies, true)
        val resident = files.mapKeys { (key, _) -> destination(key) }
        val bindings = listOf(
            binding(root, assetRef, VerifiedModPayload.sha256(after), listOf(effectKey, modelKey, soundEvent)),
            binding(soundEvent, destination(bankTwo), VerifiedModPayload.sha256(files.getValue(bankTwo)), listOf(bankOne, bankTwo)),
        ) + files.map { (key, file) ->
            val children = when (key) {
                effectKey -> listOf(modelKey)
                modelKey -> listOf(materialKey, animationKey)
                materialKey -> listOf(textureKey)
                else -> emptyList()
            }
            binding(key, destination(key), VerifiedModPayload.sha256(file), children)
        }
        val stockAudio = SkinSoundDatabin.transformablePaths.filter { it.contains("/Sound/") }.associate { path ->
            prefix + path to emptyDatabin()
        }
        fun build(
            name: String,
            supplied: Map<String, Path>,
            catalog: List<SkinDependencyBinding>,
            baseline: Map<String, Path> = emptyMap(),
            format: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        ): GeneratedSkinPackage {
            return SkinGenerationEngine.build(
                temp.root.toPath().resolve("$name.zip"), "LunarMod authored fixture", plan, patch, null, null,
                SkinResourceInventory(supplied, baseline.keys + assetRef, true, baselineHash = { path ->
                    if (path == assetRef) VerifiedModPayload.sha256(before) else baseline[path]?.let(VerifiedModPayload::sha256)
                }),
                catalog, format,
            ) { path -> if (path == assetRef) before else stockAudio[path] }
        }

        val referenceOnly = build("reference", emptyMap(), emptyList())
        val residentOnly = build("resident-reference", emptyMap(), bindings, resident, ModPackExportFormat.RAW_RESOURCES_ONLY)
        val absent = build("dangling", emptyMap(), bindings, resident - destination(modelKey))
        val wrongPatch = build(
            "wrong-patch", emptyMap(), bindings.map {
                if (it.key == modelKey) it.copy(version = "1.64.1.99") else it
            }, resident,
        )
        val incomplete = build("incomplete", resident, emptyList())
        val overlay = build("overlay", resident.filterKeys { it == destination(effectKey) }, bindings, resident)
        val full = build("full", resident, bindings)
        val repeat = build("full-repeat", resident.toList().reversed().toMap(), bindings.reversed())
        assertEquals(SkinPackageKind.REFERENCE_ONLY, referenceOnly.evidence.kind)
        assertFalse(referenceOnly.evidence.dependenciesComplete)
        assertEquals(SkinPackageKind.REFERENCE_ONLY, residentOnly.evidence.kind)
        assertTrue(residentOnly.evidence.dependenciesComplete)
        assertEquals(ModPackExportFormat.VERSIONED_WITH_MANIFEST, residentOnly.archive.exportFormat)
        assertEquals(resident.keys, residentOnly.archive.manifest.generation?.closure.orEmpty()
            .filter { it.source == SkinDependencySource.TARGET_BASELINE }.map { it.path }.toSet())
        assertEquals(SkinPackageKind.INCOMPLETE_PACKAGE, absent.evidence.kind)
        assertTrue(absent.evidence.closure.unresolved.any { it.key == modelKey && it.status == SkinDependencyStatus.MISSING })
        assertEquals(SkinPackageKind.INCOMPLETE_PACKAGE, wrongPatch.evidence.kind)
        assertTrue(wrongPatch.evidence.closure.unresolved.any { it.key == modelKey && it.status == SkinDependencyStatus.VERSION_MISMATCH })
        assertEquals(SkinPackageKind.INCOMPLETE_PACKAGE, incomplete.evidence.kind)
        assertEquals(SkinPackageKind.RESOURCE_OVERLAY, overlay.evidence.kind)
        assertEquals(SkinPackageKind.FULL_RESOURCE_PACKAGE, full.evidence.kind)
        assertTrue(full.evidence.dependenciesComplete)
        assertTrue(full.evidence.graphs.single().complete)
        assertEquals(setOf(SkinPackageFileChange.ADDED, SkinPackageFileChange.CHANGED), full.evidence.files.map { it.change }.toSet())
        assertEquals(SkinPackageFileChange.UNCHANGED, overlay.evidence.files.first { it.path == destination(effectKey) }.change)
        assertArrayEquals(Files.readAllBytes(full.archive.outputZip), Files.readAllBytes(repeat.archive.outputZip))
        assertEquals(full.evidence.encode(), repeat.evidence.encode())
        val unpacked = VerifiedModPayload.unpack(full.archive.outputZip, temp.newFolder().toPath(), version)
        assertEquals(full.evidence.files.map { it.sha256 to it.crc32 }, unpacked.sortedBy { it.relativePath }.map { it.sha256 to it.crc32 })
        assertThrows(IllegalArgumentException::class.java) { build("conflict", mapOf(assetRef to files.getValue(modelKey)), bindings) }

        generationEvidenceDirectory()?.let { out ->
            Files.copy(referenceOnly.archive.outputZip, out.resolve("lunarmod-authored-reference.zip"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            Files.write(out.resolve("lunarmod-authored-baseline.zip"), nestedZip(mapOf(assetRef to before)))
            Files.writeString(out.resolve("authored-fixture.json"), full.evidence.encode())
            Files.writeString(out.resolve("reference-only-closure.json"), residentOnly.evidence.encode())
        }
    }

    private fun assetRef(path: String): ByteArray {
        val value = BinaryXNode("v1", listOf(BinaryXAttribute("Type", "System.String".encodeToByteArray()), BinaryXAttribute("V", path.encodeToByteArray())))
        val root = BinaryXNode(
            "AssetRef", listOf(BinaryXAttribute("Type", "AssetRefAnalyser.AssetReferenceSet".encodeToByteArray())),
            children = listOf(BinaryXNode("baseSubset", children = listOf(BinaryXNode("particlesInFirstLayer", children = listOf(
                BinaryXNode("Element", children = listOf(value)),
            ))))),
        )
        return BinaryX.serialize(root)
    }

    private fun nestedZip(members: Map<String, ByteArray>): ByteArray {
        val sink = ByteArrayOutputStream()
        ZipOutputStream(sink).use { zip ->
            for ((name, bytes) in members) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return sink.toByteArray()
    }

    private fun emptyDatabin(): ByteArray = ByteArray(MsesHeroSkinTable.HEADER_SIZE).also {
        "MSES".encodeToByteArray().copyInto(it)
        AovZstdEnvelope.writeInt32LE(it, 4, 7)
        AovZstdEnvelope.writeInt32LE(it, 132, it.size)
    }
}

internal fun generationEvidenceDirectory(): Path? =
    System.getProperty("lunarmod.generationEvidenceDir").orEmpty().takeIf(String::isNotBlank)
        ?.let { Files.createDirectories(Path.of(it)) }
