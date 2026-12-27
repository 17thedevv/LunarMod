package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Offline evidence on existing local inputs. Writes JSON summaries, never assets, to the evidence directory. */
class FirstWorkingSkinAuditTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun auditsNakrothReferenceScope() {
        val dictionary = localDictionary()
        val root = Path.of(System.getProperty("lunarmod.localResourceTree"))
        val prefix = "Resources/1.64.1/"
        val markerPath = root.resolve("${prefix}version.txt")
        assumeTrue("Local Redmi resource snapshot is unavailable", Files.isRegularFile(markerPath))
        val marker = Files.readString(markerPath).trim()
        assertEquals("1.64.1.15|1823833", marker)
        val plan = SkinGenerationEngine.transform(root.resolve(prefix), "1.64.1", listOf(SkinTransformTask(15000, 15009)), dictionary)
        val generated = SkinGenerationEngine.build(
            temp.root.toPath().resolve("audit.zip"), "Nakroth 15009 reference study", plan, marker.substringBefore('|'), dictionary,
            "2022.V3", SkinResourceInventory(baselineHash = { path -> root.resolve(path).takeIf(Files::isRegularFile)?.let(VerifiedModPayload::sha256) }),
        ) { path -> read(root, path) }
        val graph = generated.evidence.graphs.single()
        assertEquals("54f8056fbb3bd4498a04e0b0390cb4b2243876959dc09df24dd6f6447fd7e5fa", generated.archive.archiveSha256)
        assertEquals(SkinPackageKind.REFERENCE_ONLY, generated.evidence.kind)
        assertFalse(generated.evidence.dependenciesComplete)

        val actorPath = "${prefix}Prefab_Characters/Actor_150_Infos.pkg.bytes"
        fun indexActor(data: ByteArray) = PrefabReferenceIndexer.indexHero(150, "1.64.1", null, data, null, null, dictionary)
        fun actorRoot(data: ByteArray): BinaryXNode {
            val primary = checkNotNull(PrefabReferenceIndexer.selectPrimaryActorInfoMember(PrefabReferenceIndexer.readZipMembersSafely(data), 150))
            return BinaryX.parse(AovZstdEnvelope.decode(primary.second, dictionary))
        }
        val before = Files.readAllBytes(root.resolve(actorPath))
        val after = plan.outputFiles.getValue(actorPath)
        val oldSlots = checkNotNull(actorRoot(before).child("SkinPrefab"))
        val newSlots = checkNotNull(actorRoot(after).child("SkinPrefab"))
        assertEquals("SkinPrefab subtree must be unchanged", oldSlots, newSlots)
        val table = readSkinTable(root.resolve(prefix), dictionary)
        val selected = checkNotNull(table.findSkin(15009))
        val stock = indexActor(before)
        val targetSlot = checkNotNull(PrefabReferenceIndexer.mapSkinToActorSlot(150, selected, stock.actorSkinElements).matchedElementIndex)
        assertEquals(15, targetSlot)
        val targetChildIndex = oldSlots.children.withIndex().filter { it.value.name == "Element" }[targetSlot].index
        val beforeReferences = stock.references.associateBy { it.path }
        val afterReferences = indexActor(after).references.associateBy { it.path }
        val slotField = Regex("^/[^/]+/SkinPrefab\\[\\d+]/Element\\[(\\d+)]/")
        val topLevelIndex = Regex("(^/[^/]+/[^/]+)\\[\\d+](?=/|$)")
        fun fields(reference: IndexedReference?) = reference?.origins.orEmpty().map { it.fieldLocation }
        fun stableFields(fields: List<String>) = fields.map { topLevelIndex.replaceFirst(it, "\$1") }.toSet()
        val diffByPath = plan.diffs.groupBy { it.resourcePath }

        val findings = graph.nodes.filter { it.status != SkinDependencyStatus.RESOLVED }.map { node ->
            val key = node.key
            val oldFields = fields(beforeReferences[key.logicalPath])
            val newFields = fields(afterReferences[key.logicalPath])
            val oldLocations = stableFields(oldFields)
            val newLocations = stableFields(newFields)
            val slots = newFields.mapNotNull { slotField.find(it)?.groupValues?.get(1)?.toInt() }
            val actorOnly = node.origins.all { it.sourcePath == actorPath }
            val metadataFiles = node.origins.map { it.sourcePath }.distinct().sorted()
            val diffFields = metadataFiles.flatMap { path -> diffByPath[path].orEmpty() }.filter { diff ->
                key.logicalPath in diff.after.orEmpty().split(", ")
            }.map { it.fieldPath }.distinct().sorted()
            val scope = when {
                key.kind == SkinDependencyKind.SKIN -> "SCOPE_ATTESTATION"
                key.kind == SkinDependencyKind.SOUND_BANK || key.kind == SkinDependencyKind.SOUND_EVENT -> "TARGET_AUDIO_BINDING"
                actorOnly && oldLocations == newLocations && slots.isNotEmpty() && slots.size == newFields.size && targetChildIndex !in slots ->
                    "OTHER_STOCK_SLOT_ONLY"
                actorOnly && oldLocations == newLocations -> "UNCHANGED_SHARED_ACTOR_METADATA"
                actorOnly && oldLocations.containsAll(newLocations) && slots.size == newFields.size && targetChildIndex !in slots ->
                    "REPLACED_BASE_BINDING_OTHER_SLOTS_RETAINED"
                actorOnly && (newLocations - oldLocations).isNotEmpty() -> "CHANGED_ACTOR_BINDING"
                diffFields.isNotEmpty() -> "CHANGED_EFFECT_BINDING"
                else -> "SCOPE_UNVERIFIED"
            }
            mapOf("kind" to key.kind.name, "path" to key.logicalPath, "closureStatus" to node.status.name,
                "scope" to scope, "metadataFiles" to metadataFiles, "changedFields" to diffFields,
                "actorFieldsBefore" to oldFields, "actorFieldsAfter" to newFields)
        }
        assertEquals(229, findings.size)
        assertEquals(135, findings.count { it["scope"] == "OTHER_STOCK_SLOT_ONLY" })
        assertEquals(9, findings.count { it["scope"] == "TARGET_AUDIO_BINDING" })
        writeEvidence("nakroth-scope-audit.json", mapOf(
            "marker" to marker, "markerSha256" to VerifiedModPayload.sha256(markerPath),
            "archiveSha256" to generated.archive.archiveSha256, "dependenciesComplete" to generated.evidence.dependenciesComplete,
            "actorInfoSha256" to VerifiedModPayload.sha256(before), "targetSlot" to targetSlot,
            "actorSkinPrefabUnchanged" to true, "scopeCounts" to findings.groupingBy { it.getValue("scope").toString() }.eachCount().toSortedMap(),
            "issues" to generated.evidence.issues, "findings" to findings,
        ))
    }

    @Test
    fun measuresCandidateReferencesInTheSameOfficialApk() {
        val dictionary = localDictionary()
        val apk = Path.of(System.getProperty("lunarmod.localApkPath"))
        assumeTrue("Local official split APK is unavailable", Files.isRegularFile(apk))
        val tasks = listOf(10501, 14114, 15009, 50111).map(SkinTransformTask::fromTargetSkinId)
        val paths = setOf("version.txt", "Databin/Client/Actor/heroSkin.bytes") + SkinSoundDatabin.transformablePaths + tasks.flatMap { task ->
            val hero = task.heroId
            listOf("AssetRefs/Hero/${hero}_AssetRef.bytes", "Prefab_Characters/Actor_${hero}_Infos.pkg.bytes",
                "Ages/Prefab_Characters/Prefab_Hero/Actor_${hero}_Actions.pkg.bytes")
        }
        val input = temp.root.toPath().resolve("candidate-metadata.zip")
        val root = temp.newFolder().toPath()
        val prefix = "Resources/1.64.1/"
        SevenZipGameResourcesExtractor.extractFromPublicApk(apk, "1.64.1", input) { it in paths }
        ZipFile(input.toFile()).use { zip ->
            for (path in paths) {
                val entry = zip.getEntry(prefix + path) ?: continue
                val target = root.resolve(prefix + path)
                Files.createDirectories(target.parent)
                zip.getInputStream(entry).use { Files.copy(it, target) }
            }
        }
        val layoutRoot = root.resolve(prefix)
        val marker = Files.readString(layoutRoot.resolve("version.txt")).trim()
        val table = readSkinTable(layoutRoot, dictionary)
        val candidates = tasks.map { task ->
            val hero = task.heroId
            assertNotNull("Missing official heroSkin row for ${task.targetSkinId}", table.findSkin(task.targetSkinId))
            val stock = PrefabReferenceIndexer.indexHero(hero, "1.64.1", table,
                read(layoutRoot, "Prefab_Characters/Actor_${hero}_Infos.pkg.bytes"), null, null, dictionary)
            val slot = stock.skinSlotMappings.single { it.skinId == task.targetSkinId }
            val actorElement = stock.actorSkinElements.singleOrNull { it.elementIndex == slot.matchedElementIndex }
            val plan = SkinGenerationEngine.transform(layoutRoot, "1.64.1", listOf(task), dictionary)
            assertTrue(plan.outputFiles.isNotEmpty())
            val report = OverlayDependencyInspector.inspectFiles(
                plan.outputFiles.keys, "1.64.1", dictionary, setOf(task.targetSkinId), setOf(task.sourceSkinId),
                readBaseline = { path -> read(root, path) }, requireStockAudioTables = false, readOutput = plan.outputFiles::getValue,
            )
            val graph = SkinGenerationEngine.resolve(task.targetSkinId, marker.substringBefore('|'), report, issues = plan.warnings)
            assertFalse(graph.complete)
            if (task.targetSkinId == 10501) {
                val closure = PackageDependencyClosure.classify(listOf(graph), emptySet())
                assertEquals(81, graph.nodes.count { it.status != SkinDependencyStatus.RESOLVED })
                writeEvidence("candidate-10501-closure.json", mapOf(
                    "marker" to marker, "resourceScope" to "Official split APK metadata",
                    "packageGenerated" to false, "stockActorSlot" to slot, "stockActorFields" to actorElement,
                    "scopeAttested" to graph.closureAttested, "closure" to closure, "nodes" to graph.nodes, "issues" to graph.issues,
                ))
            }
            mapOf("heroId" to hero, "skinId" to task.targetSkinId, "comparedFiles" to report.comparedFiles,
                "closureComplete" to graph.complete,
                "stockActorSlot" to slot, "stockActorFields" to actorElement,
                "filesChanged" to plan.outputFiles.size, "semanticDiffCount" to plan.diffs.size,
                "diffCountsByFile" to plan.diffs.groupingBy { it.resourcePath }.eachCount().toSortedMap(),
                "unresolvedKinds" to graph.nodes.filter { it.status != SkinDependencyStatus.RESOLVED }.groupingBy { it.key.kind.name }.eachCount().toSortedMap(),
                "issues" to (plan.warnings + report.issues).distinct())
        }
        writeEvidence("official-apk-candidate-comparison.json", mapOf(
            "clientVersion" to "1.64.1.14", "marker" to marker, "apkSha256" to VerifiedModPayload.sha256(apk),
            "inputHashes" to paths.sorted().mapNotNull { path -> layoutRoot.resolve(path).takeIf(Files::isRegularFile)
                ?.let { path to VerifiedModPayload.sha256(it) } }.toMap(), "candidates" to candidates,
        ))
    }

    private fun read(root: Path, path: String): ByteArray? = root.resolve(path).takeIf(Files::isRegularFile)?.let(Files::readAllBytes)

    private fun readSkinTable(root: Path, dictionary: ByteArray) = MsesHeroSkinTable.parse(AovZstdEnvelope.decode(
        Files.readAllBytes(root.resolve("Databin/Client/Actor/heroSkin.bytes")), dictionary,
    ))

    private fun localDictionary(): ByteArray {
        assumeTrue("Enable only for local audit inputs", java.lang.Boolean.getBoolean("lunarmod.verifyLocalSamples"))
        val path = Path.of("D:/Games/LunarMod-research-direct-client/experiments/sandbox-target/direct-client/input/public-aov-mod-repo/zstd_dict.bin")
        assumeTrue("Local dictionary is unavailable", Files.isRegularFile(path))
        return Files.readAllBytes(path)
    }

    private fun writeEvidence(file: String, value: Any) {
        generationEvidenceDirectory()?.let { directory ->
            Files.writeString(directory.resolve(file), GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(value) + "\n")
        }
    }
}
