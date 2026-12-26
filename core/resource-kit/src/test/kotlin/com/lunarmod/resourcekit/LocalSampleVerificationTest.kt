package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Opt-in read-only verification against local research samples outside Git.
 * Never mutates external inputs and skips automatically when `-Dlunarmod.verifyLocalSamples=true` is not set.
 */
class LocalSampleVerificationTest {
    @Test
    fun verifyNakrothOverlayReferencesAgainstRecordedBaseline() {
        val dictionary = Files.readAllBytes(requireLocalVerification())
        val archive = java.io.File(
            "D:/Games/LunarMod-Lab/artifacts/skin-15009-1.64.1/LunarMod-15009-1.64.1-reference-trial.zip",
        )
        assumeTrue("Nakroth reference archive not present", archive.isFile)
        val paths = ModPackageInspector.inspectZip(archive.toPath()).entries.map { it.archivePath }
        val liveCopy = System.getProperty("lunarmod.localResourceTree").orEmpty().takeIf { it.isNotBlank() }
            ?.let { java.io.File(it) }
        val baseline = liveCopy ?: java.io.File(archive.parentFile, "input")
        val report = OverlayDependencyInspector.inspect(
            archive, paths, "1.64.1", dictionary, if (liveCopy == null) emptySet() else setOf(15009),
        ) { path -> java.io.File(baseline, path).takeIf { it.isFile }?.readBytes() }
        assertEquals(report.issues.joinToString("\n"), 2, report.comparedFiles.size)
        assertTrue(report.suppliedBundleAndAudioFiles.isEmpty())
        assertTrue(report.introducedReferences.any {
            it.kind == OverlayReferenceKind.EFFECT_PREFAB &&
                it.key == "prefab_skill_effects/hero_skill_effects/150_hanxin/15009/hanxin_hurt_01"
        })
        // The prefab key already exists in stock SkinPrefab and is retargeted to base fields.
        assertTrue(report.retargetedReferences.any {
            it.kind == OverlayReferenceKind.CHARACTER_PREFAB &&
                it.key == "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1"
        })
        println("NAKROTH_REFERENCE_DIFF compared=${report.comparedFiles.size} introduced=${report.introducedReferences.size} retargeted=${report.retargetedReferences.size} supplied=${report.suppliedBundleAndAudioFiles.size}")
        report.introducedReferences.forEach { println("OVERLAY_REFERENCE ${it.kind} ${it.key}") }
        report.stockAudioReferences.forEach { println("STOCK_AUDIO ${it.kind} ${it.key}") }
        report.issues.forEach { println("REFERENCE_ISSUE $it") }
    }

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun recordsNakrothStockPrefabKeysForCatalogSearch() {
        val dictionary = Files.readAllBytes(requireLocalVerification())
        val root = Paths.get(System.getProperty("lunarmod.localResourceTree").orEmpty()).resolve("Resources/1.64.1")
        val marker = root.resolve("version.txt")
        assumeTrue("Physical Redmi snapshot is unavailable", Files.isRegularFile(marker))
        assertEquals("1.64.1.15|1823833", Files.readString(marker).trim())
        val tablePath = "Databin/Client/Actor/heroSkin.bytes"
        val actorPath = "Prefab_Characters/Actor_150_Infos.pkg.bytes"
        val table = MsesHeroSkinTable.parse(AovZstdEnvelope.decode(Files.readAllBytes(root.resolve(tablePath)), dictionary))
        val skin = checkNotNull(table.findSkin(15009))
        assertEquals(150, skin.heroId)
        assertEquals(9, skin.structured?.skinIndex)
        val index = PrefabReferenceIndexer.indexHero(
            150, "1.64.1", table, Files.readAllBytes(root.resolve(actorPath)), null, null, dictionary,
        )
        val match = index.skinSlotMappings.single { it.skinId == 15009 }
        assertEquals(SlotMappingConfidence.MATCHED_BY_PREFIX, match.confidence)
        assertEquals("15010_", match.matchedPrefix)
        assertEquals(15, match.matchedElementIndex)
        val slot = index.actorSkinElements.single { it.elementIndex == match.matchedElementIndex }
        val battle = "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1"
        val lobby = "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_Show1"
        assertTrue(battle in slot.prefabLodPaths)
        assertTrue(lobby in slot.lobbyShowLodPaths)
        val evidence = mapOf(
            "marker" to Files.readString(marker).trim(), "skinId" to skin.skinId, "heroId" to skin.heroId,
            "heroSkinSha256" to VerifiedModPayload.sha256(root.resolve(tablePath)),
            "actorInfoSha256" to VerifiedModPayload.sha256(root.resolve(actorPath)),
            "actorInfoMember" to index.actorMemberName, "slot" to match,
            "battlePrefabKeys" to slot.prefabLodPaths, "lobbyPrefabKeys" to slot.lobbyShowLodPaths,
        )
        generationEvidenceDirectory()?.let { out ->
            Files.writeString(out.resolve("nakroth-15009-prefab-seeds.json"), GsonBuilder().setPrettyPrinting().create().toJson(evidence) + "\n")
        }
    }

    @Test
    fun generatesReferencePackageAndEvidenceFromRealNakrothBaseline() {
        val dictionary = Files.readAllBytes(requireLocalVerification())
        val root = Paths.get(System.getProperty("lunarmod.localResourceTree").orEmpty())
        val version = "1.64.1"
        val prefix = "Resources/$version/"
        val baseline = root.resolve(prefix)
        val marker = baseline.resolve("version.txt")
        assumeTrue("Physical Redmi snapshot is unavailable", Files.isRegularFile(marker))
        val patch = Files.readString(marker).trim().substringBefore('|')
        assertEquals("1.64.1.15", patch)
        val task = SkinTransformTask(15000, 15009)
        val input = baseline.resolve("AssetRefs/Hero/150_AssetRef.bytes")
        val initial = VerifiedModPayload.sha256(input)
        val plan = SkinGenerationEngine.transform(baseline, version, listOf(task), dictionary)
        assertTrue(plan.diffs.isNotEmpty())
        val inventory = SkinResourceInventory(baselineHash = { path ->
            root.resolve(path).takeIf(Files::isRegularFile)?.let(VerifiedModPayload::sha256)
        })
        fun build(name: String) = SkinGenerationEngine.build(
            temp.root.toPath().resolve("$name.zip"), "Nakroth 15009 reference study", plan, patch, dictionary, "2022.V3", inventory,
        ) { path -> root.resolve(path).takeIf(Files::isRegularFile)?.let(Files::readAllBytes) }
        val result = build("game-reference")
        val repeat = build("game-reference-repeat")
        assertEquals(initial, VerifiedModPayload.sha256(input))
        assertEquals(SkinPackageKind.REFERENCE_ONLY, result.evidence.kind)
        assertFalse(result.evidence.dependenciesComplete)
        assertEquals(result.archive.archiveSha256, repeat.archive.archiveSha256)
        assertEquals(result.evidence.encode(), repeat.evidence.encode())
        assertTrue(result.evidence.graphs.single().nodes.any { it.key.kind == SkinDependencyKind.PREFAB })
        assertTrue(result.evidence.graphs.single().nodes.any { it.key.kind == SkinDependencyKind.SOUND_BANK })
        generationEvidenceDirectory()?.let { out -> Files.writeString(out.resolve("nakroth-redmi-reference.json"), result.evidence.encode()) }
    }

    @Test
    fun verifySoundRebaseOnPublicApk() {
        val dictionary = Files.readAllBytes(requireLocalVerification())
        val apk = Paths.get(System.getProperty("lunarmod.localApkPath", ""))
        assumeTrue("APK file not present", Files.isRegularFile(apk))
        val output = temp.root.toPath().resolve("sound-from-apk.zip")
        val metadata = setOf("Databin/Client/Actor/heroSkin.bytes", "AssetRefs/Hero/150_AssetRef.bytes",
            "Prefab_Characters/Actor_150_Infos.pkg.bytes", "Ages/Prefab_Characters/Prefab_Hero/Actor_150_Actions.pkg.bytes")
        SevenZipGameResourcesExtractor.extractFromPublicApk(apk, "1.64.1", output) {
            it.startsWith("Databin/Client/Sound/") || it in metadata || it in SkinResourceProfiler.SKIN_AUX_DATABINS
        }
        val inputs = temp.newFolder("resources").toPath()
        val expected = mapOf("HeroSound" to 5, "BattleBank" to 2, "LobbySound" to 1, "LobbyBank" to 1, "ChatSound" to 1)
        java.util.zip.ZipFile(output.toFile()).use { zip ->
            assertEquals(11, zip.entries().asSequence().count { it.name.startsWith("Resources/1.64.1/Databin/Client/Sound/") })
            for (member in zip.entries().asSequence().filterNot { it.isDirectory }) {
                val relative = member.name.removePrefix("Resources/1.64.1/")
                require(ModPackagePaths.isSafeRelativePath(relative))
                val target = inputs.resolve(relative)
                Files.createDirectories(target.parent)
                zip.getInputStream(member).use { Files.copy(it, target) }
            }
            for ((name, changes) in expected) {
                val path = "Databin/Client/Sound/$name.bytes"
                val input = zip.getInputStream(zip.getEntry("Resources/1.64.1/$path")).use { it.readBytes() }
                val raw = AovZstdEnvelope.decode(input, dictionary)
                val original = DatabinRows.parse(raw)
                assertArrayEquals(raw, original.encode())
                val result = SkinSoundDatabin.rebase(path, raw, listOf(SkinTransformTask(15000, 15009)))
                assertEquals(name, changes, result.diffs.size)
                val updated = DatabinRows.parse(result.bytes)
                assertTrue(updated.rows.size >= original.rows.size)
                val updatedByKey = updated.rows.associateBy { AovZstdEnvelope.readInt32LE(it, 0) }
                for (row in original.rows) {
                    val key = AovZstdEnvelope.readInt32LE(row, 0)
                    if (result.diffs.none { it.fieldPath == "row[$key]" }) assertArrayEquals(row, updatedByKey.getValue(key))
                }
                println("APK sound $name: ${original.rows.size} rows, ${result.diffs.size} rebased")
                if (name == "HeroSound") verifyMergedSoundPacks(path, raw, dictionary, result)
            }
        }
        val plan = SkinModTransformer.transformVersionedResourceTree(inputs, "1.64.1", listOf(SkinTransformTask(15000, 15009)), dictionary)
        assertEquals(expected, plan.diffs.filter { "/Databin/Client/Sound/" in it.resourcePath }
            .groupingBy { it.resourcePath.substringAfterLast('/').removeSuffix(".bytes") }.eachCount())
        assertTrue(plan.outputFiles.keys.containsAll(metadata.minus("Ages/Prefab_Characters/Prefab_Hero/Actor_150_Actions.pkg.bytes")
            .map { "Resources/1.64.1/$it" }))
        val pack = ModPackageBuilder.buildVersionedPack(temp.root.toPath().resolve("apk-15009.zip"), "Local skin verification",
            "1.64.1", plan.outputFiles, skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)))
        val staged = temp.newFolder("verified-pack").toPath()
        val files = VerifiedModPayload.unpack(pack.outputZip, staged, "1.64.1")
        assertEquals(plan.outputFiles.keys, files.map { it.relativePath }.toSet())
        files.forEach { assertArrayEquals(plan.outputFiles.getValue(it.relativePath), Files.readAllBytes(staged.resolve(it.relativePath))) }
        println("APK 15009 pack verified: ${files.size} payloads, ${plan.warnings.size} warnings")
        plan.warnings.forEach { println("APK 15009 warning: $it") }
    }

    private fun verifyMergedSoundPacks(path: String, raw: ByteArray, dictionary: ByteArray, nakroth: SkinSoundDatabin.Result) {
        val tasks = listOf(SkinTransformTask(15000, 15009), SkinTransformTask(10500, 10504))
        val other = SkinSoundDatabin.rebase(path, raw, listOf(tasks.last()))
        assertTrue("The second hero must supply changed sound rows", other.diffs.isNotEmpty())
        val destination = "Resources/1.64.1/$path"
        fun pack(name: String, task: SkinTransformTask, data: ByteArray) = ModPackageBuilder.buildVersionedPack(
            outputZip = temp.root.toPath().resolve("$name.zip"), title = name, resourceVersion = "1.64.1",
            payloads = mapOf(destination to AovZstdEnvelope.encode(data, dictionary)),
            skinMappings = listOf(VersionedSkinMapping(task.sourceSkinId / 100, task.sourceSkinId, task.targetSkinId)),
        ).outputZip
        val a = pack("nakroth", tasks.first(), nakroth.bytes)
        val b = pack("other-hero", tasks.last(), other.bytes)
        val output = temp.root.toPath().resolve("mixed-sound.zip")
        ModPackMerger.mergePacks(listOf(a, b), output, "Mixed sound", dictionary = dictionary)
        val actual = java.util.zip.ZipFile(output.toFile()).use { zip ->
            zip.getInputStream(zip.getEntry(destination)).use { AovZstdEnvelope.decode(it.readBytes(), dictionary) }
        }
        fun byKey(bytes: ByteArray) = DatabinRows.parse(bytes).rows.associateBy { AovZstdEnvelope.readInt32LE(it, 0) }
        val expected = byKey(SkinSoundDatabin.rebase(path, raw, tasks).bytes)
        val mixed = byKey(actual)
        assertEquals(expected.keys, mixed.keys)
        expected.forEach { (key, record) -> assertArrayEquals(record, mixed.getValue(key)) }
    }

    private fun requireLocalVerification(): Path {
        assumeTrue(
            "Skipped unless -Dlunarmod.verifyLocalSamples=true is passed",
            java.lang.Boolean.getBoolean("lunarmod.verifyLocalSamples"),
        )
        val dictPath = Paths.get(
            """D:\Games\LunarMod-research-direct-client\experiments\sandbox-target\direct-client\input\public-aov-mod-repo\zstd_dict.bin""",
        )
        assumeTrue("Local Zstd dictionary not present", Files.isRegularFile(dictPath))
        return dictPath
    }

    @Test
    fun verifyKiana1641AndAplexMsesHeroSkinTables() {
        val dict = Files.readAllBytes(requireLocalVerification())

        // 1. Kiana 1.64.1 heroSkin.bytes (3,075 records)
        val kianaPath = Paths.get(
            """D:\Games\LunarMod-Lab\artifacts\skin-15009-1.64.1\input\Resources\1.64.1\Databin\Client\Actor\heroSkin.bytes""",
        )
        assumeTrue("Kiana 1.64.1 heroSkin.bytes not present", Files.isRegularFile(kianaPath))
        val kianaWrapped = Files.readAllBytes(kianaPath)
        val kianaEnv = AovZstdEnvelope.inspect(kianaWrapped)
        assertEquals(AovEnvelopeKind.ZSTD_WRAPPED, kianaEnv.kind)
        assertEquals(188962279L, kianaEnv.zstdDictId)
        assertEquals(2_184_216, kianaEnv.declaredDecodedSize)

        val kianaRaw = AovZstdEnvelope.decode(kianaWrapped, dict)
        val kianaTable = MsesHeroSkinTable.parse(kianaRaw)
        assertEquals(3_075, kianaTable.records.size)
        assertArrayEquals(kianaRaw, kianaTable.serialize())

        val edrasSkins = kianaTable.skinsForHero(595).map { it.skinId }
        assertEquals((59500..59509).toList(), edrasSkins)
        assertTrue("Hero_5950.png" in kianaTable.findSkin(59500)!!.assetTokens)

        // Verify MSES rebase preserves 4-byte length prefixes & exact EOF (fixing skins-diffusion 0.1.0a3 bug).
        val rebased = kianaTable.rebaseSkin(15000, 15009)
        val rebasedEncoded = AovZstdEnvelope.encode(rebased.serialize(), dict)
        val reparsed = MsesHeroSkinTable.parse(AovZstdEnvelope.decode(rebasedEncoded, dict))
        assertEquals(3_075, reparsed.records.size)
        val slot0 = reparsed.findSkin(15000)!!
        assertEquals(150, slot0.heroId)
        assertEquals(0, slot0.structured?.skinIndex)
        assertEquals("301500", slot0.structured?.skinPicId)
        assertTrue("15009.jpg" in slot0.assetTokens)

        // 2. Aplex heroSkin.bytes (2,862 records)
        val aplexPath = Paths.get(
            """D:\Games\LunarMod-research-direct-client\experiments\sandbox-target\direct-client\input\public-aov-mod-repo\heroSkin.bytes""",
        )
        if (Files.isRegularFile(aplexPath)) {
            val aplexRaw = AovZstdEnvelope.decode(Files.readAllBytes(aplexPath), dict)
            val aplexTable = MsesHeroSkinTable.parse(aplexRaw)
            assertEquals(2_862, aplexTable.records.size)
            assertEquals(1_559_600, aplexRaw.size)
            assertArrayEquals(aplexRaw, aplexTable.serialize())
        }
    }

    @Test
    fun verifyKiana1641Hero150BinaryXAndTransformEquivalence() {
        val dict = Files.readAllBytes(requireLocalVerification())
        val runRoot = Paths.get("""D:\Games\LunarMod-Lab\artifacts\skin-15009-1.64.1""")
        val inRoot = runRoot.resolve("""input\Resources\1.64.1""")
        val refOutRoot = runRoot.resolve("""output\Resources\1.64.1""")
        assumeTrue("skin-15009-1.64.1 artifacts not present", Files.isDirectory(inRoot))

        // 1. AssetRef exact BinaryX round-trip & 71/71 exact equivalence with reference output
        val inAssetRefRaw = AovZstdEnvelope.decode(Files.readAllBytes(inRoot.resolve("AssetRefs/Hero/150_AssetRef.bytes")), dict)
        assertArrayEquals(inAssetRefRaw, BinaryX.serialize(BinaryX.parse(inAssetRefRaw)))

        val transformedRef = SkinModTransformer.transformAssetRef(inAssetRefRaw, 150, 15009)
        assertEquals(71, transformedRef.diffs.size)

        val expectedOutRefRaw = AovZstdEnvelope.decode(Files.readAllBytes(refOutRoot.resolve("AssetRefs/Hero/150_AssetRef.bytes")), dict)
        assertEquals(BinaryX.parse(expectedOutRefRaw), BinaryX.parse(transformedRef.outputBinaryX))
        assertArrayEquals(expectedOutRefRaw, transformedRef.outputBinaryX)

        // 2. ActorInfo exact BinaryX round-trip & clean promotion (Element[15] -> base, no duplicate LookAt)
        val inActorZip = Files.readAllBytes(inRoot.resolve("Prefab_Characters/Actor_150_Infos.pkg.bytes"))
        val inMembers = PrefabReferenceIndexer.readZipMembersSafely(inActorZip)
        for ((_, rawMember) in inMembers) {
            val decoded = AovZstdEnvelope.decode(rawMember, dict)
            assertArrayEquals(decoded, BinaryX.serialize(BinaryX.parse(decoded)))
        }

        val actorResult = SkinModTransformer.transformActorInfoPackage(
            inActorZip,
            SkinTransformTask.fromTargetSkinId(15009),
            dict,
        )
        assertEquals("Prefab_Hero/150_HanXin/150_HanXin_actorinfo.bytes", actorResult.changedMember)
        assertEquals(15, actorResult.matchedSkinElementIndex)

        val outMembers = PrefabReferenceIndexer.readZipMembersSafely(actorResult.outputZipBytes)
        assertArrayEquals(
            inMembers.getValue("Prefab_Hero/150_HanXin/150_HanXin_Tutorial3_actorinfo.bytes"),
            outMembers.getValue("Prefab_Hero/150_HanXin/150_HanXin_Tutorial3_actorinfo.bytes"),
        )
        val outActorRoot = BinaryX.parse(AovZstdEnvelope.decode(outMembers.getValue(actorResult.changedMember), dict))
        assertEquals(
            "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1",
            outActorRoot.child("ArtPrefabLOD")?.childrenNamed("Element")?.first()?.primitiveValue(),
        )
        assertEquals(
            "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_Show1",
            outActorRoot.child("ArtLobbyShowLOD")?.childrenNamed("Element")?.first()?.primitiveValue(),
        )
        assertEquals(
            "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_Cam",
            outActorRoot.child("ArtSkinLobbyShowCamera")?.primitiveValue(),
        )
        assertEquals(
            "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_Show1_node",
            outActorRoot.child("ArtSkinLobbyNode")?.primitiveValue(),
        )
        // Clean improvement over skins-diffusion 0.1.0a3: no duplicate LookAt/LightConfig and SkinPrefab[15] stays intact!
        assertEquals(1, outActorRoot.childrenNamed("LookAt").size)
        assertEquals(1, outActorRoot.childrenNamed("LightConfig").size)
        assertNotNull(outActorRoot.child("SkinPrefab")?.childrenNamed("Element")?.get(15)?.child("ArtSkinPrefabLOD"))

        // 3. Full versioned pack build (both manifest & raw formats) and verification
        val plan = SkinModTransformer.transformVersionedResourceTree(
            resourcesVersionRoot = inRoot,
            resourceVersion = "1.64.1",
            tasks = listOf(SkinTransformTask.fromTargetSkinId(15009)),
            dictionary = dict,
        )
        assertEquals(3, plan.outputFiles.size)
        val outZip = temp.root.toPath().resolve("lunarmod-15009-1.64.1-verified.zip")
        val built = ModPackageBuilder.buildVersionedPack(
            outputZip = outZip,
            title = "Local Verification 15000 -> 15009",
            resourceVersion = "1.64.1",
            payloads = plan.outputFiles,
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        assertEquals(3, built.manifest.entries.size)
        val inspected = ModPackageInspector.inspectZip(outZip, "1.64.1")
        assertEquals(ModArchiveFormat.LUNARMOD_VERSIONED_PACK, inspected.format)
        assertTrue(inspected.isSafeToExtract)
        assertEquals(listOf(150), inspected.detectedHeroIds)
    }

    @Test
    fun verifyAplexActionsProtectedSkipAndEdrasEncryptedCentralDir() {
        val dict = Files.readAllBytes(requireLocalVerification())

        // 1. Aplex Actor_105_Actions.pkg.bytes (20 XML + 2 protected 22 4A 67)
        val actions105 = Paths.get(
            """D:\Games\LunarMod-research-direct-client\experiments\sandbox-target\direct-client\input\public-aov-mod-repo\Actor_105_Actions.pkg.bytes""",
        )
        if (Files.isRegularFile(actions105)) {
            val idx = PrefabReferenceIndexer.indexHero(
                heroId = 105,
                resourceVersion = "aplex-sample",
                heroSkinTable = null,
                actorInfoPkgZip = null,
                assetRefWrapped = null,
                actionsPkgZip = Files.readAllBytes(actions105),
                dictionary = dict,
            )
            assertEquals(22, idx.actionMembers.size)
            assertEquals(20, idx.actionMembers.count { it.status == ActionMemberStatus.READABLE_XML })
            assertEquals(2, idx.protectedActionCount)
        }

        // 2. Edras encrypted ZIP central directory inspection (read-only, never decrypts)
        val edrasZip = Paths.get("""C:\Users\84387\Downloads\android_edras_van_tam_kiem_full.zip""")
        if (Files.isRegularFile(edrasZip)) {
            val report = ModPackageInspector.inspectZip(edrasZip, "1.64.1", "2019.V2")
            assertEquals(ModArchiveFormat.EXTERNAL_MOD_ZIP, report.format)
            assertEquals(36, report.entries.size)
            assertEquals(36, report.encryptedEntryCount)
            assertFalse(report.isSafeToExtract)
            assertEquals(listOf(595), report.detectedHeroIds)
            assertEquals(13, report.categoryCounts[ModResourceCategory.ASSET_BUNDLE])
            assertEquals(1, report.categoryCounts[ModResourceCategory.ASSET_REF])
            assertEquals(5, report.categoryCounts[ModResourceCategory.DATABIN])
            assertEquals(1, report.categoryCounts[ModResourceCategory.PREFAB_CHARACTER])
            assertEquals(3, report.categoryCounts[ModResourceCategory.AGES_ACTION])
            assertEquals(2, report.categoryCounts[ModResourceCategory.LANGUAGE])
            assertEquals(7, report.categoryCounts[ModResourceCategory.SOUND])
            assertEquals(1, report.categoryCounts[ModResourceCategory.SOUND_DLC])
            assertEquals(3, report.categoryCounts[ModResourceCategory.LUA_PACKAGE])
        }
    }

    @Test
    fun verifyPublicApkGameResourcesExtraction() {
        val dict = Files.readAllBytes(requireLocalVerification())
        val apkPathProp = System.getProperty("lunarmod.localApkPath", "")
        org.junit.Assume.assumeTrue("Set -Dlunarmod.localApkPath=<path>", apkPathProp.isNotBlank())
        val apkPath = Paths.get(apkPathProp)
        org.junit.Assume.assumeTrue("APK file not present", Files.isRegularFile(apkPath))

        val filter = Regex(
            """^(Databin/Client/(?:Actor/heroSkin|Actor/hero|Actor/ResSkinSeniorLabelCfg|Actor/ResAwakenBattleEffect|Actor/ResAwakenBattleSound|Actor/SkinWakeCondition|Actor/herowake|Actor/ResComponentPrefabReplace|Actor/ResComponentAnimReplace|Actor/ResComponentMeshReplace|Actor/BattleEffect|Sound/[^/]+|Huanhua/ResSkinExclusiveBattleEffectCfg|Motion/ResSkinMotionBaseCfg|Global/DLCConfig|Global/DLCConfigRegion|Global/HeadID|Global/HeadImage|Shop/HeroSkinShop|Shop/SkinPromotion)\.bytes|AssetRefs/Hero/\d+_AssetRef\.bytes|Prefab_Characters/Actor_\d+_Infos\.pkg\.bytes|Ages/Prefab_Characters/Prefab_Hero/Actor_\d+_Actions\.pkg\.bytes|Languages/(?:VN|EN)_Garena_VN/(?:languageMap|languageMap_Xls|lanMapIncremental)\.txt|assetbundle/battle/hero/106_xiaoqiao_battle_base_low\.assetbundle|assetbundle/show/106_xiaoqiao_show\.assetbundle)$""",
        )
        val outSlim = temp.root.toPath().resolve("apk-extracted-resources.zip")
        val t0 = System.nanoTime()
        val result = SevenZipGameResourcesExtractor.extractFromPublicApk(
            apkPath = apkPath,
            resourceVersion = "1.64.1",
            outputSlimZip = outSlim,
            shouldExtract = { filter.matches(it) },
        )
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        println("PURE KOTLIN MULTI-CHUNK OODLE EXTRACTED ${result.extractedCount}/${result.totalArchiveEntries} files (${result.extractedTotalBytes} B) in ${elapsedMs}ms")
        assertTrue("Expected >= 515 files, got ${result.extractedCount}", result.extractedCount >= 515)
        assertTrue(
            "Expected Chunk 1+ hero assetbundle extracted with verified CRC32",
            result.extractedPaths.any { it.endsWith("106_xiaoqiao_battle_base_low.assetbundle") },
        )

        java.util.zip.ZipFile(outSlim.toFile()).use { zf ->
            val hsRaw = zf.getInputStream(zf.getEntry("Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes")).use { it.readBytes() }
            val table = MsesHeroSkinTable.parse(AovZstdEnvelope.decode(hsRaw, dict))
            assertTrue("Expected > 3000 skins, got ${table.records.size}", table.records.size > 3000)

            val xlsRaw = zf.getInputStream(zf.getEntry("Resources/1.64.1/Languages/VN_Garena_VN/languageMap_Xls.txt")).use { it.readBytes() }
            val xlsText = AovZstdEnvelope.decode(xlsRaw, dict, maxDecodedBytes = 64 * 1024 * 1024).toString(Charsets.UTF_8)
            assertTrue("Expected Nakroth 15009 Vietnamese name in languageMap_Xls.txt", xlsText.contains("Thứ nguyên vệ thần"))

            val langMap = HashMap<String, String>()
            xlsText.lineSequence().forEach { line ->
                val eq = line.indexOf('=')
                if (eq > 0) langMap[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
            for (hid in listOf(577, 582, 584, 589, 593)) {
                val recs = table.skinsForHero(hid)
                val first = recs.firstOrNull()
                val hName = first?.structured?.heroNameKey?.let { langMap[it] }
                val sName = first?.structured?.skinNameKey?.let { langMap[it] }
                println("EXTRA_HERO_$hid: skins=${recs.size} heroKey=${first?.structured?.heroNameKey} heroName=$hName skinName=$sName")
            }

            // Profile Nakroth 15009 across all extracted files including Sound Databins
            val relPaths = result.extractedPaths.map { it.removePrefix("Resources/1.64.1/") }.toSet()
            val profile = SkinResourceProfiler.profileSkin(
                heroId = 150,
                skinId = 15009,
                heroName = "Nakroth",
                skinName = "Thứ nguyên vệ thần",
                resourceVersion = "1.64.1",
                msesTable = table,
                msesRecord = table.findSkin(15009),
                availableRelativePaths = relPaths,
                readResource = { rel ->
                    zf.getEntry("Resources/1.64.1/$rel")?.let { e -> zf.getInputStream(e).use { it.readBytes() } }
                },
                dictionary = dict,
            )
            println("NAKROTH_15009_PROFILE: backingFiles=${profile.presentFileCount}/${profile.backingFiles.size} assetRefAll=${profile.assetRefAllPaths.size} assetRefSkin=${profile.assetRefSkinPaths.size} actorElem=${profile.actorInfoMatchedElement} soundHints=${profile.soundDatabinHints.size} actionSound=${profile.actionSoundEvents.size}")
            assertTrue(profile.presentFileCount >= 10)
            assertTrue(profile.assetRefAllPaths.isNotEmpty())
            assertTrue(profile.actorInfoMatchedElement?.startsWith("Element[") == true)
        }

        // Also verify Chunk 4 (end of 237 MiB archive) extracts with exact CRC32 across all 5 Oodle chunks!
        val idx = SevenZipGameResourcesExtractor.inspectPublicApkIndex(apkPath)
        val lastEntry = idx.files.last()
        assertTrue("Expected last entry past 208 MiB (Chunk 4), got ${lastEntry.streamOffset}", lastEntry.streamOffset > 208L * 1024L * 1024L)
        val chunk4Zip = temp.root.toPath().resolve("apk-chunk4-verify.zip")
        val t4 = System.nanoTime()
        val res4 = SevenZipGameResourcesExtractor.extractFromPublicApk(
            apkPath = apkPath,
            resourceVersion = "1.64.1",
            outputSlimZip = chunk4Zip,
            shouldExtract = { it == lastEntry.path },
        )
        val ms4 = (System.nanoTime() - t4) / 1_000_000L
        println("ALL 5 OODLE CHUNKS (0..4) VERIFIED CRC32 -> ${lastEntry.path} (${lastEntry.size} B @ offset ${lastEntry.streamOffset}) in ${ms4}ms")
        assertEquals(1, res4.extractedCount)

        // Verify OriginalRestorePackBuilder Mode 1 (Hero Restore) + Mode 3 (Smart Restore from encrypted Edras DN Turbo ZIP)
        val heroRestoreZip = temp.root.toPath().resolve("restore-hero-150-595.zip")
        val heroRestore = OriginalRestorePackBuilder.buildHeroRestorePackFromApk(
            apkPath = apkPath,
            resourceVersion = "1.64.1",
            heroIds = setOf(150, 595),
            outputZip = heroRestoreZip,
            exportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        )
        println("HERO_RESTORE_150_595: files=${heroRestore.restoredPaths.size}, bytes=${heroRestore.archiveBytes}")
        assertTrue(heroRestore.restoredPaths.size >= 30)
        assertTrue(ModPackageInspector.inspectZip(heroRestoreZip, "1.64.1").isSafeToExtract)

        val edrasZip = Paths.get("""C:\Users\84387\Downloads\android_edras_van_tam_kiem_full.zip""")
        if (Files.isRegularFile(edrasZip)) {
            val edrasReport = ModPackageInspector.inspectZip(edrasZip, "1.64.1", "2019.V2")
            val smartZip = temp.root.toPath().resolve("restore-from-edras.zip")
            val smart = OriginalRestorePackBuilder.buildSmartRestoreFromModReport(
                apkPath = apkPath,
                resourceVersion = "1.64.1",
                modReport = edrasReport,
                outputZip = smartZip,
                exportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
            )
            println("SMART_RESTORE_EDRAS: restoredFromApk=${smart.restoredPaths.size}/${edrasReport.entries.size}, residualOutsideApk=${smart.residualFilesOutsideApk.size}, bytes=${smart.archiveBytes}")
            println("  RESTORED_SAMPLE: ${smart.restoredPaths.take(10)}")
            println("  RESIDUAL_SAMPLE: ${smart.residualFilesOutsideApk.take(10)}")
            assertTrue("Expected >= 10 Edras files restored directly from APK", smart.restoredPaths.size >= 10)
            assertTrue("Expected out-of-APK DLC bundles flagged honestly", smart.requiresInGameRepair)
        }
    }
}
