package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResourceKitTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun unpackRejectsStoredMemberWithChangedBytesAndOriginalCrc() {
        val name = "Resources/1.64.1/AssetBundle/trial.assetbundle"
        val payload = byteArrayOf(10, 11, 12)
        val archive = temp.newFile("damaged.zip").toPath()
        ZipOutputStream(Files.newOutputStream(archive)).use { output ->
            val entry = ZipEntry(name).apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                crc = CRC32().apply { update(payload) }.value
            }
            output.putNextEntry(entry)
            output.write(payload)
            output.closeEntry()
        }
        assertEquals(1, VerifiedModPayload.unpack(archive, temp.newFolder().toPath(), "1.64.1").size)
        val bytes = Files.readAllBytes(archive)
        val extraLength = (bytes[28].toInt() and 255) or ((bytes[29].toInt() and 255) shl 8)
        bytes[30 + name.length + extraLength] = 20
        Files.write(archive, bytes)

        val error = runCatching { VerifiedModPayload.unpack(archive, temp.newFolder().toPath(), "1.64.1") }.exceptionOrNull()
        assertTrue(error?.message, error?.message?.contains("CRC32") == true)
    }

    @Test
    fun zstdEnvelopeRoundTripsAndRejectsProtectedMarker() {
        val raw = "synthetic-aov-payload-1234567890".repeat(20).toByteArray(Charsets.UTF_8)
        val wrapped = AovZstdEnvelope.encode(raw, dictionary = null)
        val header = AovZstdEnvelope.inspect(wrapped)
        assertEquals(AovEnvelopeKind.ZSTD_WRAPPED, header.kind)
        assertEquals(raw.size, header.declaredDecodedSize)
        assertEquals(0L, header.zstdDictId)

        val decoded = AovZstdEnvelope.decode(wrapped, dictionary = null)
        assertArrayEquals(raw, decoded)

        // Protected 22 4A 67 marker must fail closed without attempting decryption.
        val protectedPayload = byteArrayOf(0x22, 0x4A, 0x67, 0x00, 0x10, 0x00, 0x00, 0x00, 0xAA.toByte(), 0xBB.toByte())
        assertEquals(AovEnvelopeKind.PROTECTED_LIKELY, AovZstdEnvelope.inspect(protectedPayload).kind)
        try {
            AovZstdEnvelope.decode(protectedPayload, dictionary = null)
            fail("Expected ProtectedPayloadException")
        } catch (_: ProtectedPayloadException) {
            // Expected
        }

        // Bomb guard rejects oversized declared lengths.
        try {
            AovZstdEnvelope.decode(wrapped, dictionary = null, maxDecodedBytes = 16)
            fail("Expected ResourceFormatException for size limit")
        } catch (_: ResourceFormatException) {
            // Expected
        }
    }

    @Test
    fun msesV7RoundTripsAndRebasesSkinPreservingLengthPrefixes() {
        val rawTable = buildSyntheticMsesTable(
            listOf(
                buildSyntheticHeroSkinRecord(15000, 150, 0, "HERO_150", "SKIN_15000", "301500", "15000.jpg", "BG_Base/Platform"),
                buildSyntheticHeroSkinRecord(15009, 150, 9, "HERO_150", "SKIN_15009", "301509", "15009.jpg", "Skin_Icon_Special"),
                buildSyntheticHeroSkinRecord(59500, 595, 0, "HERO_595", "SKIN_59500", "305950", "59500.jpg", "Hero_5950.png"),
            ),
        )
        val parsed = MsesHeroSkinTable.parse(rawTable)
        assertEquals(3, parsed.records.size)
        assertEquals(listOf(150, 595), parsed.heroIds())
        assertEquals("Hero_5950.png", parsed.findSkin(59500)?.assetTokens?.last())
        assertArrayEquals(rawTable, parsed.serialize())

        val rebased = parsed.rebaseSkin(15000, 15009)
        val serialized = rebased.serialize()
        val reparsed = MsesHeroSkinTable.parse(serialized)
        assertEquals(3, reparsed.records.size)
        val slot0 = reparsed.findSkin(15000)!!
        assertEquals(150, slot0.heroId)
        assertEquals(0, slot0.structured?.skinIndex)
        assertEquals("301500", slot0.structured?.skinPicId)
        assertTrue("15009.jpg" in slot0.assetTokens)
        assertTrue("Skin_Icon_Special" in slot0.assetTokens)
        // Unrelated hero record remains byte-exact.
        assertArrayEquals(parsed.findSkin(59500)!!.rawPayload, reparsed.findSkin(59500)!!.rawPayload)

        // Reject cross-hero rebase by default.
        try {
            parsed.rebaseSkin(15000, 59500)
            fail("Expected cross-hero rebase rejection")
        } catch (_: ResourceFormatException) {
            // Expected
        }
    }

    @Test
    fun binaryXRoundTripsByteExactAndRejectsTruncation() {
        val node = buildSyntheticAssetRefNode(150)
        val bytes = BinaryX.serialize(node)
        val reparsed = BinaryX.parse(bytes)
        assertEquals(node, reparsed)
        assertArrayEquals(bytes, BinaryX.serialize(reparsed))

        try {
            BinaryX.parse(bytes.copyOf(bytes.size - 1))
            fail("Expected truncation failure")
        } catch (_: ResourceFormatException) {
            // Expected
        }
    }

    @Test
    fun indexerPreservesProvenanceSkipsProtectedActionsAndMatchesManifest() {
        val mses = MsesHeroSkinTable.parse(
            buildSyntheticMsesTable(
                listOf(
                    buildSyntheticHeroSkinRecord(15000, 150, 0, "HERO_150", "SKIN_0", "301500", "15000.jpg", "BG_Base"),
                    buildSyntheticHeroSkinRecord(15009, 150, 9, "HERO_150", "SKIN_9", "301509", "15009.jpg", "Skin_Icon_Special"),
                ),
            ),
        )
        val actorZip = packZip(
            mapOf(
                "Prefab_Hero/150_HanXin/150_HanXin_actorinfo.bytes" to AovZstdEnvelope.encode(
                    BinaryX.serialize(buildSyntheticActorInfoNode(150)), null,
                ),
                "Prefab_Hero/150_HanXin/150_HanXin_Tutorial3_actorinfo.bytes" to AovZstdEnvelope.encode(
                    BinaryX.serialize(buildSyntheticActorInfoNode(150)), null,
                ),
            ),
        )
        val assetRefWrapped = AovZstdEnvelope.encode(BinaryX.serialize(buildSyntheticAssetRefNode(150)), null)
        val actionXml = """
            <Project>
              <Track eventType="TriggerParticle">
                <String name="resourceName" value="prefab_skill_effects/hero_skill_effects/150_hanxin/hanxin_attack_01" />
              </Track>
              <Track eventType="PlayHeroSoundTick">
                <String name="eventName" value="Play_HanXin_Skill1" />
              </Track>
            </Project>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val protectedMember = byteArrayOf(0x22, 0x4A, 0x67, 0x00, 0x20, 0x00, 0x00, 0x00, 0x01, 0x02, 0x03, 0x04)
        val actionsZip = packZip(
            mapOf(
                "150_HanXin/skill/A1.xml" to AovZstdEnvelope.encode(actionXml, null),
                "150_HanXin/skill/Protected.xml" to protectedMember,
            ),
        )
        val manifest = """
            ManifestFileVersion: 0
            Assets:
            - Assets/Prefabs/Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1.prefab
            Dependencies: []
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val catalog = PrefabReferenceIndexer.parseUnityTextManifest(manifest, "assetbundle/battle/hero/150_test.assetbundle")

        val index = PrefabReferenceIndexer.indexHero(
            heroId = 150,
            resourceVersion = "1.64.1",
            heroSkinTable = mses,
            actorInfoPkgZip = actorZip,
            assetRefWrapped = assetRefWrapped,
            actionsPkgZip = actionsZip,
            dictionary = null,
            bundleCatalog = catalog,
        )

        assertEquals("Prefab_Hero/150_HanXin/150_HanXin_actorinfo.bytes", index.actorMemberName)
        assertEquals(1, index.protectedActionCount)
        assertEquals(listOf("Play_HanXin_Skill1"), index.soundEvents)
        assertEquals(listOf(15013), index.assetRefSkinSubsetIds)
        val mapping15009 = index.skinSlotMappings.first { it.skinId == 15009 }
        assertEquals(SlotMappingConfidence.MATCHED_BY_PREFIX, mapping15009.confidence)
        assertEquals(1, mapping15009.matchedElementIndex)

        val resolvedRef = index.references.first { it.path == "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1" }
        assertEquals(ResolutionStatus.RESOLVED, resolvedRef.status)
        assertEquals(setOf(ReferenceSource.ACTOR_INFO), resolvedRef.origins.map { it.source }.toSet())

        val sharedEffect = index.references.first { it.path == "prefab_skill_effects/hero_skill_effects/150_hanxin/hanxin_attack_01" }
        assertEquals(ResolutionStatus.UNRESOLVED, sharedEffect.status)
        assertEquals(
            setOf(ReferenceSource.ASSET_REF_BASE, ReferenceSource.ACTION_XML),
            sharedEffect.origins.map { it.source }.toSet(),
        )
    }

    @Test
    fun endToEndTransformBuildBothExportFormatsAndInspect() {
        val version = "1.64.1"
        val sourceRoot = temp.newFolder("source-resources").toPath()
        val versionDir = sourceRoot.resolve("Resources").resolve(version)
        Files.createDirectories(versionDir.resolve("Databin/Client/Actor"))
        Files.createDirectories(versionDir.resolve("AssetRefs/Hero"))
        Files.createDirectories(versionDir.resolve("Prefab_Characters"))
        Files.createDirectories(versionDir.resolve("Ages/Prefab_Characters/Prefab_Hero"))

        val rawMses = buildSyntheticMsesTable(
            listOf(
                buildSyntheticHeroSkinRecord(15000, 150, 0, "HERO_150", "SKIN_0", "301500", "15000.jpg", "BG_Base"),
                buildSyntheticHeroSkinRecord(15009, 150, 9, "HERO_150", "SKIN_9", "301509", "15009.jpg", "Skin_Icon_Special"),
            ),
        )
        Files.write(versionDir.resolve("Databin/Client/Actor/heroSkin.bytes"), AovZstdEnvelope.encode(rawMses, null))
        Files.write(
            versionDir.resolve("AssetRefs/Hero/150_AssetRef.bytes"),
            AovZstdEnvelope.encode(BinaryX.serialize(buildSyntheticAssetRefNode(150)), null),
        )
        val secondaryMemberBytes = AovZstdEnvelope.encode(BinaryX.serialize(buildSyntheticActorInfoNode(150)), null)
        Files.write(
            versionDir.resolve("Prefab_Characters/Actor_150_Infos.pkg.bytes"),
            packZip(
                mapOf(
                    "Prefab_Hero/150_HanXin/150_HanXin_actorinfo.bytes" to secondaryMemberBytes,
                    "Prefab_Hero/150_HanXin/150_HanXin_Tutorial3_actorinfo.bytes" to secondaryMemberBytes,
                ),
            ),
        )
        val actionXml = """
            <Project>
              <Track eventType="TriggerParticle">
                <String name="resourceName" value="prefab_skill_effects/hero_skill_effects/150_hanxin/hanxin_attack_01" />
              </Track>
            </Project>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val protectedBytes = byteArrayOf(0x22, 0x4A, 0x67, 0x00, 0x08, 0x00, 0x00, 0x00, 0x11, 0x22)
        Files.write(
            versionDir.resolve("Ages/Prefab_Characters/Prefab_Hero/Actor_150_Actions.pkg.bytes"),
            packZip(
                mapOf(
                    "150_HanXin/skill/A1.xml" to AovZstdEnvelope.encode(actionXml, null),
                    "150_HanXin/skill/Protected.xml" to protectedBytes,
                ),
            ),
        )

        // Transform
        val plan = SkinModTransformer.transformVersionedResourceTree(
            resourcesVersionRoot = versionDir,
            resourceVersion = version,
            tasks = listOf(SkinTransformTask.fromTargetSkinId(15009)),
            dictionary = null,
        )
        assertEquals(4, plan.outputFiles.size)
        assertTrue(plan.warnings.any { "protected" in it.lowercase() })

        // Verify AssetRef transformed only hero effect paths (2 changed: 4-seg + 3-seg) and skipped exclusions.
        val outRef = BinaryX.parse(AovZstdEnvelope.decode(plan.outputFiles.getValue("Resources/$version/AssetRefs/Hero/150_AssetRef.bytes"), null))
        val outPaths = outRef.collectTypedStringPaths().map { it.first }.toSet()
        assertTrue("prefab_skill_effects/hero_skill_effects/150_hanxin/15009/hanxin_attack_01" in outPaths)
        assertTrue("prefab_skill_effects/hero_skill_effects/15009/150_Hanxin_spellC_01" in outPaths)
        assertTrue("prefab_characters/commonempty" in outPaths)
        assertTrue("prefab_skill_effects/tongyong_effects/tongyong_hurt/born_back_reborn/chusheng_01" in outPaths)
        assertTrue("prefab_skill_effects/common_effects/allhero_jiaxue_01" in outPaths)

        // Verify ActorInfo promoted 15010 without duplicating LookAt or mutating SkinPrefab/Element[1].
        val outActorMembers = PrefabReferenceIndexer.readZipMembersSafely(
            plan.outputFiles.getValue("Resources/$version/Prefab_Characters/Actor_150_Infos.pkg.bytes"),
        )
        assertArrayEquals(secondaryMemberBytes, outActorMembers["Prefab_Hero/150_HanXin/150_HanXin_Tutorial3_actorinfo.bytes"])
        val outActor = BinaryX.parse(AovZstdEnvelope.decode(outActorMembers.getValue("Prefab_Hero/150_HanXin/150_HanXin_actorinfo.bytes"), null))
        assertEquals(
            "Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1",
            outActor.child("ArtPrefabLOD")?.childrenNamed("Element")?.first()?.primitiveValue(),
        )
        assertEquals(1, outActor.childrenNamed("LookAt").size)
        assertNotNull(outActor.child("SkinPrefab")?.childrenNamed("Element")?.get(1)?.child("ArtSkinPrefabLOD"))

        // Verify Actions rewrote readable XML and kept 22 4A 67 byte-exact.
        val outActionMembers = PrefabReferenceIndexer.readZipMembersSafely(
            plan.outputFiles.getValue("Resources/$version/Ages/Prefab_Characters/Prefab_Hero/Actor_150_Actions.pkg.bytes"),
        )
        assertArrayEquals(protectedBytes, outActionMembers["150_HanXin/skill/Protected.xml"])
        val outActionXml = AovZstdEnvelope.decode(outActionMembers.getValue("150_HanXin/skill/A1.xml"), null).toString(Charsets.UTF_8)
        assertTrue("150_hanxin/15009/hanxin_attack_01" in outActionXml)

        // 1. Build versioned pack ZIP with manifest.json & inspect
        val packZip = temp.root.toPath().resolve("lunarmod-15009.zip")
        val built = ModPackageBuilder.buildVersionedPack(
            outputZip = packZip,
            title = "Synthetic Hero 150 -> 15009",
            resourceVersion = version,
            payloads = plan.outputFiles,
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
            exportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        )
        assertEquals(4, built.manifest.entries.size)
        val inspection = ModPackageInspector.inspectZip(packZip)
        assertEquals(ModArchiveFormat.LUNARMOD_VERSIONED_PACK, inspection.format)
        assertTrue(inspection.isSafeToExtract)
        assertEquals(listOf(150), inspection.detectedHeroIds)

        // 2. Build raw Resources-only ZIP (no manifest.json) & verify exact entries
        val rawZip = temp.root.toPath().resolve("lunarmod-15009-raw.zip")
        val builtRaw = ModPackageBuilder.buildVersionedPack(
            outputZip = rawZip,
            title = "Raw 15009",
            resourceVersion = version,
            payloads = plan.outputFiles,
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
            exportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
        )
        assertEquals(ModPackExportFormat.RAW_RESOURCES_ONLY, builtRaw.exportFormat)
        val rawInspect = ModPackageInspector.inspectZip(rawZip, version)
        assertEquals(ModArchiveFormat.EXTERNAL_MOD_ZIP, rawInspect.format)
        assertEquals(4, rawInspect.entries.size)
        assertNull(rawInspect.manifest)
    }

    @Test
    fun inspectorDetectsEncryptedAndTraversalArchivesAndFailsClosed() {
        // 1. Path traversal archive
        val traversalZip = temp.root.toPath().resolve("traversal.zip")
        ZipOutputStream(Files.newOutputStream(traversalZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../escape.bytes"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        val traversalReport = ModPackageInspector.inspectZip(traversalZip)
        assertFalse(traversalReport.isSafeToExtract)
        assertTrue(traversalReport.safetyIssues.any { "Unsafe archive path" in it })

        // 2. Simulated encrypted ZIP (bit 0 set in central directory general-purpose flags)
        val encZip = temp.root.toPath().resolve("encrypted-external.zip")
        val plainBytes = packZip(
            mapOf(
                "assetbundle/battle/hero/595_lixin_battle_base.assetbundle" to ByteArray(32),
                "Sound_DLC/Android/Hero_LiXin_SFX.bnk" to ByteArray(16),
                "HeroInfoLua.pkg.bytes" to ByteArray(16),
            ),
        )
        val patched = flipCentralDirEncryptedFlags(plainBytes)
        Files.write(encZip, patched)

        val encReport = ModPackageInspector.inspectZip(encZip, defaultResourceVersion = "1.64.1", defaultExtraDirectory = "2019.V2")
        assertEquals(ModArchiveFormat.EXTERNAL_MOD_ZIP, encReport.format)
        assertEquals(3, encReport.entries.size)
        assertEquals(3, encReport.encryptedEntryCount)
        assertFalse(encReport.isSafeToExtract)
        assertNull(encReport.manifest)
        assertEquals(listOf(595), encReport.detectedHeroIds)
        assertEquals(
            "Extra/2019.V2/Sound_DLC/Android/Hero_LiXin_SFX.bnk",
            encReport.entries.first { it.category == ModResourceCategory.SOUND_DLC }.projectedDestination,
        )

        // 3. Selective seekable extraction skips non-matching bundles and rejects encrypted matches
        val mixedZip = temp.root.toPath().resolve("mixed-resources.zip")
        val heroSkinPayload = "fake-hero-skin-bytes-12345".toByteArray(Charsets.UTF_8)
        Files.write(
            mixedZip,
            packZip(
                mapOf(
                    "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes" to heroSkinPayload,
                    "Resources/1.64.1/assetbundle/big_skip.assetbundle" to ByteArray(64 * 1024),
                ),
            ),
        )
        val slimZip = temp.root.toPath().resolve("slim.zip")
        java.nio.channels.FileChannel.open(mixedZip, java.nio.file.StandardOpenOption.READ).use { ch ->
            val extracted = ModPackageInspector.extractMatchingEntriesFromChannel(
                channel = ch,
                outputSlimZip = slimZip,
                shouldExtract = { it.endsWith("heroSkin.bytes") },
            )
            assertEquals(2, extracted.totalArchiveEntries)
            assertEquals(listOf("Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"), extracted.extractedArchivePaths)
            assertEquals(heroSkinPayload.size.toLong(), extracted.extractedTotalBytes)
        }
        ZipFile(slimZip.toFile()).use { zf ->
            assertEquals(1, zf.size())
            val readBack = zf.getInputStream(zf.getEntry("Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes")).use { it.readBytes() }
            assertArrayEquals(heroSkinPayload, readBack)
        }
        java.nio.channels.FileChannel.open(encZip, java.nio.file.StandardOpenOption.READ).use { ch ->
            try {
                ModPackageInspector.extractMatchingEntriesFromChannel(
                    channel = ch,
                    outputSlimZip = temp.root.toPath().resolve("fail.zip"),
                    shouldExtract = { true },
                )
                fail("Expected encrypted matching entry rejection")
            } catch (_: ResourceFormatException) {
                // Expected
            }
        }
    }

    @Test
    fun modPackMergerCombinesDistinctHeroesAndMergesSharedMsesTable() {
        val version = "1.64.1"
        val baseMses = MsesHeroSkinTable.parse(
            buildSyntheticMsesTable(
                listOf(
                    buildSyntheticHeroSkinRecord(15000, 150, 0, "H150", "S0", "301500", "15000.jpg", "Base150"),
                    buildSyntheticHeroSkinRecord(15009, 150, 9, "H150", "S9", "301509", "15009.jpg", "Skin15009"),
                    buildSyntheticHeroSkinRecord(19000, 190, 0, "H190", "S0", "301900", "19000.jpg", "Base190"),
                    buildSyntheticHeroSkinRecord(19005, 190, 5, "H190", "S5", "301905", "19005.jpg", "Skin19005"),
                ),
            ),
        )
        val packA = temp.root.toPath().resolve("pack-150.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = packA,
            title = "Pack 150",
            resourceVersion = version,
            payloads = mapOf(
                "Resources/$version/Databin/Client/Actor/heroSkin.bytes" to AovZstdEnvelope.encode(baseMses.rebaseSkin(15000, 15009).serialize(), null),
                "Resources/$version/AssetRefs/Hero/150_AssetRef.bytes" to byteArrayOf(1, 2, 3),
            ),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        val packB = temp.root.toPath().resolve("pack-190.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = packB,
            title = "Pack 190",
            resourceVersion = version,
            payloads = mapOf(
                "Resources/$version/Databin/Client/Actor/heroSkin.bytes" to AovZstdEnvelope.encode(baseMses.rebaseSkin(19000, 19005).serialize(), null),
                "Resources/$version/AssetRefs/Hero/190_AssetRef.bytes" to byteArrayOf(4, 5, 6),
            ),
            skinMappings = listOf(VersionedSkinMapping(190, 19000, 19005)),
        )

        val mergedZip = temp.root.toPath().resolve("merged-mix.zip")
        val merged = ModPackMerger.mergePacks(
            inputZips = listOf(packA, packB),
            outputZip = mergedZip,
            title = "Mix 150 + 190",
            dictionary = null,
        )
        assertEquals(2, merged.mergedPackCount)
        assertEquals(listOf(15000, 19000), merged.mergedHeroSkinRecordIds)
        assertEquals(listOf(150, 190), merged.builtPackage.manifest.heroIds)

        ZipFile(mergedZip.toFile()).use { zf ->
            val hsRaw = zf.getInputStream(zf.getEntry("Resources/$version/Databin/Client/Actor/heroSkin.bytes")).use { it.readBytes() }
            val parsed = MsesHeroSkinTable.parse(AovZstdEnvelope.decode(hsRaw, null))
            assertTrue("15009.jpg" in parsed.findSkin(15000)!!.assetTokens)
            assertTrue("19005.jpg" in parsed.findSkin(19000)!!.assetTokens)
        }

        // Same-hero conflicting AssetRef fails closed
        val packAConflict = temp.root.toPath().resolve("pack-150-conflict.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = packAConflict,
            title = "Pack 150 Alt",
            resourceVersion = version,
            payloads = mapOf("Resources/$version/AssetRefs/Hero/150_AssetRef.bytes" to byteArrayOf(9, 9, 9)),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        try {
            ModPackMerger.mergePacks(listOf(packA, packAConflict), temp.root.toPath().resolve("fail-merge.zip"), "Fail")
            fail("Expected conflicting same-hero AssetRef rejection")
        } catch (_: ResourceFormatException) {
            // Expected
        }
    }

    private fun buildSyntheticMsesTable(records: List<ByteArray>): ByteArray {
        val header = ByteArray(MsesHeroSkinTable.HEADER_SIZE)
        "MSES".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        AovZstdEnvelope.writeInt32LE(header, 4, 7)
        AovZstdEnvelope.writeInt32LE(header, 8, 877)
        AovZstdEnvelope.writeInt32LE(header, 12, records.size)
        AovZstdEnvelope.writeInt32LE(header, 132, MsesHeroSkinTable.HEADER_SIZE)
        val out = ByteArrayOutputStream()
        out.write(header)
        for (rec in records) {
            val len = ByteArray(4)
            AovZstdEnvelope.writeInt32LE(len, 0, rec.size)
            out.write(len)
            out.write(rec)
        }
        return out.toByteArray()
    }

    private fun buildSyntheticHeroSkinRecord(
        skinId: Int,
        heroId: Int,
        skinIndex: Int,
        heroName: String,
        skinName: String,
        picId: String,
        img: String,
        extra: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeU32(v: Int) {
            val b = ByteArray(4)
            AovZstdEnvelope.writeInt32LE(b, 0, v)
            out.write(b)
        }
        fun writeLStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeU32(b.size + 1)
            out.write(b)
            out.write(0)
        }
        writeU32(skinId)
        writeU32(heroId)
        writeLStr(heroName)
        writeU32(skinIndex)
        writeLStr(skinName)
        writeLStr(picId)
        writeLStr(img)
        writeLStr(extra)
        return out.toByteArray()
    }

    private fun strNode(name: String, value: String) = BinaryXNode(
        name = name,
        attributes = listOf(
            BinaryXAttribute.ofString("JT", "Pri"),
            BinaryXAttribute.ofString("Type", "System.String"),
            BinaryXAttribute.ofString("V", value),
        ),
    )

    private fun intNode(name: String, type: String, value: String) = BinaryXNode(
        name = name,
        attributes = listOf(
            BinaryXAttribute.ofString("JT", "Pri"),
            BinaryXAttribute.ofString("Type", type),
            BinaryXAttribute.ofString("V", value),
        ),
    )

    private fun pairElement(v1: String, v2: Int) = BinaryXNode(
        name = "Element",
        attributes = listOf(BinaryXAttribute.ofString("JT", "Com")),
        children = listOf(strNode("v1", v1), intNode("v2", "System.Int32", v2.toString())),
    )

    private fun buildSyntheticAssetRefNode(heroId: Int): BinaryXNode {
        val particles = BinaryXNode(
            name = "particlesInFirstLayer",
            attributes = listOf(BinaryXAttribute.ofString("JT", "Arr")),
            children = listOf(
                pairElement("prefab_characters/commonempty", 1),
                pairElement("prefab_skill_effects/common_effects/allhero_jiaxue_01", 1),
                pairElement("prefab_skill_effects/hero_skill_effects/${heroId}_hanxin/hanxin_attack_01", 2),
                pairElement("prefab_skill_effects/hero_skill_effects/${heroId}_Hanxin_spellC_01", 1),
            ),
        )
        val hurt = BinaryXNode(
            name = "hurtParticlesInFirstLayer",
            attributes = listOf(BinaryXAttribute.ofString("JT", "Arr")),
            children = listOf(
                pairElement("prefab_skill_effects/tongyong_effects/tongyong_hurt/born_back_reborn/chusheng_01", 1),
            ),
        )
        val baseSubset = BinaryXNode(
            name = "baseSubset",
            attributes = listOf(
                BinaryXAttribute.ofString("JT", "Com"),
                BinaryXAttribute.ofString("Type", "AssetRefAnalyser.AssetReferenceSubset"),
            ),
            children = listOf(particles, hurt),
        )
        val skinSubset = BinaryXNode(
            name = "skinSubset",
            attributes = listOf(BinaryXAttribute.ofString("JT", "Arr")),
            children = listOf(
                BinaryXNode(
                    name = "Element",
                    children = listOf(
                        intNode("v1", "System.UInt32", "${heroId}13"),
                        BinaryXNode("v2", children = listOf(strNode("path", "Prefab_Characters/Prefab_Hero/${heroId}_HanXin/special"))),
                    ),
                ),
            ),
        )
        return BinaryXNode(
            name = "ROOT",
            attributes = listOf(
                BinaryXAttribute.ofString("JT", "Com"),
                BinaryXAttribute.ofString("Type", "AssetRefAnalyser.AssetReferenceSet"),
            ),
            children = listOf(baseSubset, skinSubset),
        )
    }

    private fun buildSyntheticActorInfoNode(heroId: Int): BinaryXNode {
        fun strArray(name: String, items: List<String>) = BinaryXNode(
            name = name,
            attributes = listOf(
                BinaryXAttribute.ofString("JT", "Arr"),
                BinaryXAttribute.ofString("Type", "System.String[]"),
            ),
            children = items.map { strNode("Element", it) },
        )
        val skin0 = BinaryXNode(
            name = "Element",
            children = listOf(
                strArray("ArtSkinPrefabLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}2_HanXin_LOD1")),
                strArray("ArtSkinLobbyShowLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}2_HanXin_Show1")),
            ),
        )
        val skin9 = BinaryXNode(
            name = "Element",
            children = listOf(
                strArray("ArtSkinPrefabLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}10_HanXin_LOD1")),
                strArray("ArtSkinLobbyShowLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}10_HanXin_Show1")),
                strNode("ArtSkinLobbyShowCamera", "Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}10_HanXin_Cam"),
                strNode("ArtSkinLobbyNode", "Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}10_HanXin_Show1_node"),
                BinaryXNode("LookAt", listOf(BinaryXAttribute.ofString("JT", "Com")), children = listOf(intNode("CameraFOV", "System.Single", "17"))),
            ),
        )
        return BinaryXNode(
            name = "ROOT",
            attributes = listOf(
                BinaryXAttribute.ofString("JT", "Com"),
                BinaryXAttribute.ofString("Type", "Assets.Scripts.GameLogic.CActorInfo"),
            ),
            children = listOf(
                strArray("ArtPrefabLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}1_HanXin_LOD1")),
                strArray("ArtLobbyShowLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}1_HanXin_Show1")),
                strNode("ArtSkinLobbyShowCamera", "Prefab_Characters/Prefab_Hero/${heroId}_HanXin/${heroId}1_HanXin_Cam"),
                BinaryXNode("SkinPrefab", listOf(BinaryXAttribute.ofString("JT", "Arr")), children = listOf(skin0, skin9)),
                BinaryXNode("LookAt", listOf(BinaryXAttribute.ofString("JT", "Com")), children = listOf(intNode("CameraFOV", "System.Single", "12"))),
            ),
        )
    }

    private fun packZip(members: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in members) {
                zos.putNextEntry(ZipEntry(name).apply { time = 0L })
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun flipCentralDirEncryptedFlags(zipBytes: ByteArray): ByteArray {
        val copy = zipBytes.copyOf()
        for (i in 0 until copy.size - 10) {
            if (copy[i] == 0x50.toByte() && copy[i + 1] == 0x4B.toByte() &&
                copy[i + 2] == 0x01.toByte() && copy[i + 3] == 0x02.toByte()
            ) {
                copy[i + 8] = (copy[i + 8].toInt() or 0x01).toByte()
            }
        }
        return copy
    }

    @Test
    fun skinResourceProfilerSummarizesCoverageProfilesSkinAndExportsRawZip() {
        val msesRaw = buildSyntheticMsesTable(
            listOf(
                buildSyntheticHeroSkinRecord(15000, 150, 0, "HERO_150_KEY", "SKIN_15000_KEY", "301500", "15000.jpg", "Hero_1500.png"),
                buildSyntheticHeroSkinRecord(15009, 150, 9, "HERO_150_KEY", "SKIN_15009_KEY", "301509", "15009.jpg", "Hero_1509.png"),
            ),
        )
        val mses = MsesHeroSkinTable.parse(msesRaw)
        val msesBytes = AovZstdEnvelope.encode(msesRaw, dictionary = null)
        val refBytes = AovZstdEnvelope.encode(BinaryX.serialize(buildSyntheticAssetRefNode(150)), dictionary = null)
        val actorPkg = packZip(
            mapOf(
                "Prefab_Hero/150_HanXin/150_HanXin_actorinfo.bytes" to
                    AovZstdEnvelope.encode(BinaryX.serialize(buildSyntheticActorInfoNode(150)), dictionary = null),
            ),
        )
        val actionXml = """<Project><Action><Event eventName="Play_15009_Skill1" /></Action></Project>"""
        val actionsPkg = packZip(
            mapOf(
                "150_HanXin/skill/A1.xml" to AovZstdEnvelope.encode(actionXml.toByteArray(Charsets.UTF_8), dictionary = null),
                "150_HanXin/skill/Protected.xml" to byteArrayOf(0x22, 0x4A, 0x67, 0x01, 0x02),
            ),
        )
        val soundBytes = AovZstdEnvelope.encode("VO_150_Skin15009_Lobby\u0000".toByteArray(Charsets.UTF_8), dictionary = null)
        val files = mapOf(
            "Databin/Client/Actor/heroSkin.bytes" to msesBytes,
            "Databin/Client/Sound/HeroSound.bytes" to soundBytes,
            "AssetRefs/Hero/150_AssetRef.bytes" to refBytes,
            "Prefab_Characters/Actor_150_Infos.pkg.bytes" to actorPkg,
            "Ages/Prefab_Characters/Prefab_Hero/Actor_150_Actions.pkg.bytes" to actionsPkg,
        )

        val coverage = SkinResourceProfiler.summarizeCoverage(
            relativePaths = files.keys,
            totalArchiveEntries = 100,
            playableHeroIds = setOf(150, 190),
            msesRecords = mses.records,
            languageMap = mapOf("SKIN_15009_KEY" to "Thứ nguyên vệ thần"),
        )
        assertEquals(1, coverage.playableHeroesCovered)
        assertEquals(listOf(190), coverage.missingPlayableHeroIds)
        assertEquals(1, coverage.soundDatabinCount)

        val profile = SkinResourceProfiler.profileSkin(
            heroId = 150,
            skinId = 15009,
            heroName = "Nakroth",
            skinName = "Thứ nguyên vệ thần",
            resourceVersion = "1.64.1",
            msesTable = mses,
            msesRecord = mses.findSkin(15009),
            availableRelativePaths = files.keys,
            readResource = { files[it] },
            dictionary = null,
        )
        assertEquals(5, profile.presentFileCount)
        assertTrue(profile.assetRefAllPaths.isNotEmpty())
        assertTrue(profile.actorInfoMatchedElement?.startsWith("Element[") == true)
        assertEquals(1, profile.actionXmlCount)
        assertEquals(1, profile.actionProtectedCount)
        assertTrue(profile.soundDatabinHints.any { "15009" in it })

        val outZip = temp.root.toPath().resolve("raw-hero-150.zip")
        val exported = SkinResourceProfiler.exportRawResourcePack(
            outputZip = outZip,
            resourceVersion = "1.64.1",
            filesByRelativePath = files,
            inventoryJsonName = "skin-inventory.json",
            inventoryObject = profile,
        )
        assertEquals(6, exported.fileCount)
        assertEquals(64, exported.archiveSha256.length)
        val inspected = ModPackageInspector.inspectZip(outZip, "1.64.1")
        assertTrue(inspected.isSafeToExtract)
        assertTrue(inspected.entries.any { it.archivePath == "skin-inventory.json" })
    }

    @Test
    fun smartRestorePlannerMatchesApkPathsAndFlagsOutOfApkDlcResiduals() {
        val modEntries = listOf(
            "manifest.json",
            "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes",
            "Resources/1.64.1/AssetRefs/Hero/595_AssetRef.bytes",
            "Resources/1.64.1/Prefab_Characters/Actor_595_Infos.pkg.bytes",
            "Resources/1.64.1/Databin/Client/Sound/HeroSound.bytes",
            "Resources/1.64.1/AssetBundle/Battle/Hero/595_edras_skin9.assetbundle",
            "Extra/2019.V2/Sound_DLC/Android/Hero_595_Skin9.bnk",
        )
        val apkPaths = listOf(
            "Databin/Client/Actor/heroSkin.bytes",
            "AssetRefs/Hero/595_AssetRef.bytes",
            "Prefab_Characters/Actor_595_Infos.pkg.bytes",
            "Databin/Client/Sound/HeroSound.bytes",
        )
        val plan = OriginalRestorePackBuilder.planSmartRestoreFromModEntries(modEntries, apkPaths)
        assertEquals(4, plan.matchedApkPaths.size)
        assertEquals(2, plan.residualOutsideApk.size)
        assertTrue(plan.residualOutsideApk.any { it.endsWith("595_edras_skin9.assetbundle") })
        assertTrue(plan.residualOutsideApk.any { it.endsWith("Hero_595_Skin9.bnk") })
    }

    @Test
    fun skinAuxDatabinsHasNoDuplicateEntries() {
        assertEquals(
            SkinResourceProfiler.SKIN_AUX_DATABINS.distinct(),
            SkinResourceProfiler.SKIN_AUX_DATABINS,
        )
    }

    @Test
    fun soundDatabinWarnsOnMultiComponentBankAndAuxInnerSkinId() {
        fun buildBankRow(key: Int, components: Int, skinId: Int, bankName: String): ByteArray {
            val nameBytes = bankName.toByteArray(Charsets.UTF_8)
            val row = ByteArray(35 + nameBytes.size + 1)
            AovZstdEnvelope.writeInt32LE(row, 0, key)
            AovZstdEnvelope.writeInt32LE(row, 4, components)
            AovZstdEnvelope.writeInt32LE(row, 9, skinId)
            AovZstdEnvelope.writeInt32LE(row, 31, nameBytes.size + 1)
            nameBytes.copyInto(row, 35)
            return row
        }

        val singleRow = buildBankRow(150091, components = 1, skinId = 15009, bankName = "Hero_15009_SFX")
        val multiRow = buildBankRow(150092, components = 2, skinId = 15009, bankName = "Hero_15009_Multi")
        val bankRaw = buildSyntheticMsesTable(listOf(singleRow, multiRow))
        val bankResult = SkinSoundDatabin.rebase(
            "Databin/Client/Sound/BattleBank.bytes",
            bankRaw,
            listOf(SkinTransformTask(15000, 15009)),
        )
        assertEquals(1, bankResult.diffs.size)
        assertTrue(bankResult.warnings.any { "150092" in it && "2 thành phần" in it })
        val bankParsed = DatabinRows.parse(bankResult.bytes).rows.associateBy { AovZstdEnvelope.readInt32LE(it, 0) }
        assertArrayEquals(multiRow, bankParsed.getValue(150092))
        assertNotNull(bankParsed[150001])

        val auxRow = ByteArray(16).also {
            AovZstdEnvelope.writeInt32LE(it, 0, 15009)
            AovZstdEnvelope.writeInt32LE(it, 8, 15009)
        }
        val auxRaw = buildSyntheticMsesTable(listOf(auxRow))
        val auxResult = SkinSoundDatabin.rebase(
            "Databin/Client/Huanhua/ResSkinExclusiveBattleEffectCfg.bytes",
            auxRaw,
            listOf(SkinTransformTask(15000, 15009)),
        )
        assertEquals(1, auxResult.diffs.size)
        assertTrue(auxResult.warnings.any { "offset 8" in it })
    }

    @Test
    fun modPackMergerFailsClosedOnHeroSkinSlotConflictAndBaselineMismatch() {
        val version = "1.64.1"
        val baseMses = MsesHeroSkinTable.parse(
            buildSyntheticMsesTable(
                listOf(
                    buildSyntheticHeroSkinRecord(10500, 105, 0, "H105", "S0", "301050", "10500.jpg", "Base105"),
                    buildSyntheticHeroSkinRecord(15000, 150, 0, "H150", "S0", "301500", "15000.jpg", "Base150"),
                    buildSyntheticHeroSkinRecord(15008, 150, 8, "H150", "S8", "301508", "15008.jpg", "Skin15008"),
                    buildSyntheticHeroSkinRecord(15009, 150, 9, "H150", "S9", "301509", "15009.jpg", "Skin15009"),
                    buildSyntheticHeroSkinRecord(19000, 190, 0, "H190", "S0", "301900", "19000.jpg", "Base190"),
                    buildSyntheticHeroSkinRecord(19005, 190, 5, "H190", "S5", "301905", "19005.jpg", "Skin19005"),
                ),
            ),
        )
        val hsPath = "Resources/$version/Databin/Client/Actor/heroSkin.bytes"
        fun buildPack(name: String, mses: MsesHeroSkinTable, mapping: VersionedSkinMapping): Path {
            val out = temp.root.toPath().resolve("$name.zip")
            ModPackageBuilder.buildVersionedPack(
                outputZip = out,
                title = name,
                resourceVersion = version,
                payloads = mapOf(hsPath to AovZstdEnvelope.encode(mses.serialize(), null)),
                skinMappings = listOf(mapping),
            )
            return out
        }

        val pack150A = buildPack("p150a", baseMses.rebaseSkin(15000, 15009), VersionedSkinMapping(150, 15000, 15009))
        val pack150B = buildPack("p150b", baseMses.rebaseSkin(15000, 15008), VersionedSkinMapping(150, 15000, 15008))
        val pack190 = buildPack("p190", baseMses.rebaseSkin(19000, 19005), VersionedSkinMapping(190, 19000, 19005))

        // Direct 2-pack same-slot conflict must fail closed (not silently overwrite).
        val conflict2 = runCatching {
            ModPackMerger.mergePacks(listOf(pack150A, pack150B), temp.root.toPath().resolve("c2.zip"), "Conflict 2")
        }.exceptionOrNull()
        assertTrue(conflict2 is ResourceFormatException && "15000" in conflict2.message.orEmpty())

        // 3-pack conflict between pack 2 and pack 3 must fail closed too.
        val conflict3 = runCatching {
            ModPackMerger.mergePacks(listOf(pack190, pack150A, pack150B), temp.root.toPath().resolve("c3.zip"), "Conflict 3")
        }.exceptionOrNull()
        assertTrue(conflict3 is ResourceFormatException && "15000" in conflict3.message.orEmpty())

        // Different untouched baseline row (slot 10500) must fail closed.
        val driftedMses = MsesHeroSkinTable.parse(
            buildSyntheticMsesTable(
                listOf(
                    buildSyntheticHeroSkinRecord(10500, 105, 0, "H105", "S0", "301050", "10500_v2.jpg", "Base105"),
                    buildSyntheticHeroSkinRecord(15000, 150, 0, "H150", "S0", "301500", "15000.jpg", "Base150"),
                    buildSyntheticHeroSkinRecord(15008, 150, 8, "H150", "S8", "301508", "15008.jpg", "Skin15008"),
                    buildSyntheticHeroSkinRecord(15009, 150, 9, "H150", "S9", "301509", "15009.jpg", "Skin15009"),
                    buildSyntheticHeroSkinRecord(19000, 190, 0, "H190", "S0", "301900", "19000.jpg", "Base190"),
                    buildSyntheticHeroSkinRecord(19005, 190, 5, "H190", "S5", "301905", "19005.jpg", "Skin19005"),
                ),
            ),
        )
        val pack190Drifted = buildPack("p190d", driftedMses.rebaseSkin(19000, 19005), VersionedSkinMapping(190, 19000, 19005))
        val driftErr = runCatching {
            ModPackMerger.mergePacks(listOf(pack150A, pack190Drifted), temp.root.toPath().resolve("drift.zip"), "Drift")
        }.exceptionOrNull()
        assertTrue(driftErr is ResourceFormatException && "10500" in driftErr.message.orEmpty())
    }
}
