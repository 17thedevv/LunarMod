package com.lunarmod.studio

import com.lunarmod.resourcekit.AovZstdEnvelope
import com.lunarmod.resourcekit.BinaryX
import com.lunarmod.resourcekit.BinaryXAttribute
import com.lunarmod.resourcekit.BinaryXNode
import com.lunarmod.resourcekit.ModArchiveFormat
import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.MsesHeroSkinTable
import com.lunarmod.resourcekit.SkinTransformTask
import com.lunarmod.resourcekit.SkinPackageKind
import com.lunarmod.resourcekit.SkinDependencyStatus
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.VerifiedModPayload
import java.nio.file.Files
import java.io.ByteArrayOutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModStudioRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun buildsPacksAndDecodesZstdLanguageMap() = runTest {
        val files = mapOf(
            ResolvedResourceTree.HERO_SKIN_REL to AovZstdEnvelope.encode(
                buildMses(
                    listOf(
                        buildSkinRec(15000, 150, 0, "H150", "S0", "301500", "15000.jpg"),
                        buildSkinRec(15009, 150, 9, "H150", "S9", "301509", "15009.jpg"),
                    ),
                ),
                null,
            ),
            "AssetRefs/Hero/150_AssetRef.bytes" to AovZstdEnvelope.encode(BinaryX.serialize(buildAssetRef(150)), null),
            "Prefab_Characters/Actor_150_Infos.pkg.bytes" to packZip(
                mapOf(
                    "Prefab_Hero/150_Demo/150_Demo_actorinfo.bytes" to AovZstdEnvelope.encode(
                        BinaryX.serialize(buildActorInfo(150)), null,
                    ),
                ),
            ),
        )

        val repo = ModStudioRepository(temp.newFolder("studio"), temp.newFolder("cache"))
        val withManifest = repo.buildModPack(
            title = "Nakroth TNVT",
            resourceVersion = "1.64.1",
            tasks = listOf(SkinTransformTask(15000, 15009)),
            readResource = { rel -> files[rel] },
            dictionaryBytes = null,
            exportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
            overlay = StudioOverlay.Archive("overlay.zip") {
                packZip(mapOf("Sound/test-resource.wem" to byteArrayOf(1, 2, 3))).inputStream()
            },
            includeRestore = true,
        )
        assertEquals(ModArchiveFormat.LUNARMOD_VERSIONED_PACK, withManifest.inspection.format)
        assertEquals(SkinPackageKind.INCOMPLETE_PACKAGE, withManifest.generation.kind)
        assertFalse(withManifest.generation.dependenciesComplete)
        assertTrue(withManifest.generation.encode().contains("dependency mapping"))
        assertTrue(withManifest.catalogEntryJson.contains("15009"))
        assertTrue(withManifest.catalogEntryJson.contains(withManifest.builtPackage.archiveSha256))
        val catalog = StudioCatalog.decode(withManifest.catalogJson.encodeToByteArray())
        val original = withManifest.restorePackages.single()
        assertEquals(catalog.packs.first().id, catalog.packs.last().restoreFor)
        assertEquals(original.archiveSha256, catalog.packs.last().sha256)
        val staged = temp.newFolder("verify-studio").toPath()
        val unpacked = VerifiedModPayload.unpack(withManifest.builtPackage.outputZip, staged, "1.64.1")
        assertTrue(unpacked.any { it.relativePath == "Resources/1.64.1/Sound/test-resource.wem" && it.crc32 == 1438416925L })
        val restored = temp.newFolder("verify-original").toPath()
        VerifiedModPayload.unpack(original.outputZip, restored, "1.64.1")
        assertTrue(Files.readAllBytes(restored.resolve("Resources/1.64.1/${ResolvedResourceTree.HERO_SKIN_REL}"))
            .contentEquals(files.getValue(ResolvedResourceTree.HERO_SKIN_REL)))

        val rawPack = repo.buildModPack(
            title = "Raw",
            resourceVersion = "1.64.1",
            tasks = listOf(SkinTransformTask(15000, 15009)),
            readResource = { rel -> files[rel] },
            dictionaryBytes = null,
            exportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
        )
        assertEquals(SkinPackageKind.REFERENCE_ONLY, rawPack.generation.kind)
        assertFalse(rawPack.inspection.manifest!!.generation!!.dependenciesComplete)
        assertTrue(rawPack.warnings.any { it.contains("manifest") })

        val zipFile = temp.newFile("big-resources.zip")
        zipFile.writeBytes(packZip(files.mapKeys { (k, _) -> "Wrapper/Resources/1.64.1/$k" }))
        val indexed = repo.importResourcesZip(
            displayName = "Resources.zip",
            openChannel = {
                val ch = FileChannel.open(zipFile.toPath(), StandardOpenOption.READ)
                ch to ch
            },
            openStream = { zipFile.inputStream() },
        )
        assertEquals("1.64.1", indexed.tree.detectedVersion)
        assertEquals(setOf(150), indexed.tree.availableHeroIds)

        val zstdLang = AovZstdEnvelope.encode("K1 = Thứ nguyên vệ thần\nK2 = Bỏ qua\n".toByteArray(Charsets.UTF_8), null)
        val parsedLang = repo.loadLanguageMap(
            readResource = { rel -> if (rel == "Languages/VN_Garena_VN/languageMap_Xls.txt") zstdLang else null },
            dictionaryBytes = null,
            filterKeys = setOf("K1"),
        )
        assertEquals(mapOf("K1" to "Thứ nguyên vệ thần"), parsedLang)

        // Hotfix overlay merge: add Sound Databin & update heroSkin without losing existing AssetRef/ActorInfo
        val hotfixZip = temp.newFile("hotfix-1.64.1.zip")
        hotfixZip.writeBytes(
            packZip(
                mapOf(
                    "Resources/1.64.1/Databin/Client/Sound/HeroSound.bytes" to AovZstdEnvelope.encode("VO_150_15009".toByteArray(), null),
                    "Resources/1.64.1/Databin/Client/Actor/ResSkinSeniorLabelCfg.bytes" to byteArrayOf(1, 2, 3),
                ),
            ),
        )
        val merged = repo.mergeHotfixResourcesZip(
            baseIndexed = indexed,
            hotfixDisplayName = "Hotfix-1.64.1",
            openStream = { hotfixZip.inputStream() },
        )
        assertEquals(0, merged.updatedCount)
        assertEquals(2, merged.addedCount)
        assertEquals(1, merged.indexedZip.tree.soundDatabinCount)
        assertEquals(1, merged.indexedZip.tree.skinAuxDatabinCount)

        // Profile Nakroth 15009 & export hero raw resources + full game resources
        val msesSummary = repo.inspectHeroSkinBytes(
            "heroSkin.bytes",
            repo.readEntryFromResourcesZip(merged.indexedZip, ResolvedResourceTree.HERO_SKIN_REL)!!,
            null,
        )
        val profile = repo.profileSkinResources(
            heroId = 150,
            skinId = 15009,
            heroName = "Nakroth",
            skinName = "Thứ nguyên vệ thần",
            resourceVersion = "1.64.1",
            msesSummary = msesSummary,
            availableRelativePaths = merged.indexedZip.tree.relativePaths,
            readResource = { rel -> repo.readEntryFromResourcesZip(merged.indexedZip, rel) },
            dictionaryBytes = null,
        )
        assertEquals(5, profile.presentFileCount)
        assertTrue(profile.soundDatabinHints.any { "15009" in it })

        val heroRaw = repo.exportHeroRawResources(
            heroId = 150,
            skinId = 15009,
            resourceVersion = "1.64.1",
            profile = profile,
            availableRelativePaths = merged.indexedZip.tree.relativePaths,
            readResource = { rel -> repo.readEntryFromResourcesZip(merged.indexedZip, rel) },
        )
        assertEquals(6, heroRaw.fileCount) // 5 files + skin-inventory.json

        val coverage = repo.computeCoverageSummary(
            merged.indexedZip.tree.relativePaths,
            merged.indexedZip.totalArchiveEntries,
            msesSummary,
            parsedLang,
        )
        val allRaw = repo.exportAllExtractedResources(
            resourceVersion = "1.64.1",
            coverageSummary = coverage,
            availableRelativePaths = merged.indexedZip.tree.relativePaths,
            readResource = { rel -> repo.readEntryFromResourcesZip(merged.indexedZip, rel) },
        )
        assertEquals(6, allRaw.fileCount) // 5 files + game-coverage-report.json
    }

    @Test
    fun buildsFolderOverlayMultiHeroRestoreAndReportsHonestOverlayCoverage() = runTest {
        val files = mapOf(
            ResolvedResourceTree.HERO_SKIN_REL to AovZstdEnvelope.encode(
                buildMses(
                    listOf(
                        buildSkinRec(15000, 150, 0, "H150", "S0", "301500", "15000.jpg"),
                        buildSkinRec(15009, 150, 9, "H150", "S9", "301509", "15009.jpg"),
                        buildSkinRec(19000, 190, 0, "H190", "S0", "301900", "19000.jpg"),
                        buildSkinRec(19005, 190, 5, "H190", "S5", "301905", "19005.jpg"),
                    ),
                ),
                null,
            ),
            "AssetRefs/Hero/150_AssetRef.bytes" to AovZstdEnvelope.encode(BinaryX.serialize(buildAssetRef(150)), null),
            "Prefab_Characters/Actor_150_Infos.pkg.bytes" to packZip(
                mapOf(
                    "Prefab_Hero/150_Demo/150_Demo_actorinfo.bytes" to AovZstdEnvelope.encode(
                        BinaryX.serialize(buildActorInfo(150, skinIndex = 9)), null,
                    ),
                ),
            ),
            "AssetRefs/Hero/190_AssetRef.bytes" to AovZstdEnvelope.encode(BinaryX.serialize(buildAssetRef(190)), null),
            "Prefab_Characters/Actor_190_Infos.pkg.bytes" to packZip(
                mapOf(
                    "Prefab_Hero/190_Demo/190_Demo_actorinfo.bytes" to AovZstdEnvelope.encode(
                        BinaryX.serialize(buildActorInfo(190, skinIndex = 5)), null,
                    ),
                ),
            ),
        )
        val repo = ModStudioRepository(temp.newFolder("studio-multi"), temp.newFolder("cache-multi"))
        val folderOverlay = StudioOverlay.Folder(
            name = "custom-overlay",
            files = mapOf(
                "assetbundle/battle/hero/150_demo_battle.assetbundle" to { byteArrayOf(7, 8, 9).inputStream() },
                "Sound_DLC/Android/Hero_190_VO.bnk" to { byteArrayOf(4, 5, 6).inputStream() },
            ),
        )

        // 1. Metadata-only source (no physical AssetBundles in availableSourcePaths) reports honestly.
        val metaOnly = repo.buildModPack(
            title = "Multi 150 + 190",
            resourceVersion = "1.64.1",
            tasks = listOf(SkinTransformTask(15000, 15009), SkinTransformTask(19000, 19005)),
            readResource = { rel -> files[rel] },
            dictionaryBytes = null,
            overlay = folderOverlay,
            includeRestore = true,
            availableSourcePaths = files.keys,
        )
        assertEquals(SkinPackageKind.INCOMPLETE_PACKAGE, metaOnly.generation.kind)
        assertEquals(setOf(15009, 19005), metaOnly.generation.graphs.map { it.skinId }.toSet())
        assertEquals(2, metaOnly.restorePackages.size)
        val catalog = StudioCatalog.decode(metaOnly.catalogJson.encodeToByteArray())
        assertEquals(3, catalog.packs.size)
        assertEquals(2, catalog.packs.count { it.restoreFor == catalog.packs.first().id })

        val unpacked = VerifiedModPayload.unpack(metaOnly.builtPackage.outputZip, temp.newFolder("unpack-multi").toPath(), "1.64.1")
        assertTrue(unpacked.any { it.relativePath == "Resources/1.64.1/assetbundle/battle/hero/150_demo_battle.assetbundle" })
        assertTrue(unpacked.any { it.relativePath == "Extra/2019.V2/Sound_DLC/Android/Hero_190_VO.bnk" })

        // Filenames in the inventory do not attest which objects are present.
        val withPhysicalBaseline = repo.buildModPack(
            title = "Baseline Coverage Check",
            resourceVersion = "1.64.1",
            tasks = listOf(SkinTransformTask(15000, 15009)),
            readResource = { rel -> files[rel] },
            dictionaryBytes = null,
            overlay = StudioOverlay.Folder(
                name = "partial",
                files = mapOf("assetbundle/battle/hero/150_demo_battle.assetbundle" to { byteArrayOf(1).inputStream() }),
            ),
            availableSourcePaths = files.keys + setOf(
                "assetbundle/battle/hero/150_demo_battle.assetbundle",
                "assetbundle/show/150_demo_show.assetbundle",
            ),
        )
        assertEquals(SkinPackageKind.INCOMPLETE_PACKAGE, withPhysicalBaseline.generation.kind)
        assertTrue(withPhysicalBaseline.generation.graphs.single().nodes.any { it.status == SkinDependencyStatus.UNVERIFIED })
        assertTrue(withPhysicalBaseline.warnings.any { "No verified dependency mapping" in it })
    }

    @Test
    fun keepsResourcePatchMarkerAndExactDlcPathInTheBaseline() {
        val marker = "Resources/1.64.1/version.txt"
        val bank = "Extra/2022.V3/Sound_DLC/Android/English(US)/fixture.bnk"
        val bundle = "Resources/1.64.1/assetbundle/battle/skin/fixture.assetbundle"
        val (tree, paths) = ModStudioRepository.resolveResourcePaths("fixture", listOf(marker, bank, bundle))
        assertEquals("1.64.1", tree.detectedVersion)
        assertEquals(mapOf("version.txt" to marker, bank to bank, "assetbundle/battle/skin/fixture.assetbundle" to bundle), paths)
        assertThrows(IllegalArgumentException::class.java) {
            ModStudioRepository.resolveResourcePaths("fixture", listOf(marker, "Resources/1.64.2/version.txt"))
        }
    }

    @Test
    fun rejectsDuplicateFolderOverlayAndSameHeroMultiTasks() = runTest {
        val files = mapOf(
            ResolvedResourceTree.HERO_SKIN_REL to AovZstdEnvelope.encode(
                buildMses(
                    listOf(
                        buildSkinRec(15000, 150, 0, "H150", "S0", "301500", "15000.jpg"),
                        buildSkinRec(15001, 150, 1, "H150", "S1", "301501", "15001.jpg"),
                        buildSkinRec(15009, 150, 9, "H150", "S9", "301509", "15009.jpg"),
                    ),
                ),
                null,
            ),
            "AssetRefs/Hero/150_AssetRef.bytes" to AovZstdEnvelope.encode(BinaryX.serialize(buildAssetRef(150)), null),
            "Prefab_Characters/Actor_150_Infos.pkg.bytes" to packZip(
                mapOf(
                    "Prefab_Hero/150_Demo/150_Demo_actorinfo.bytes" to AovZstdEnvelope.encode(
                        BinaryX.serialize(buildActorInfo(150)), null,
                    ),
                ),
            ),
        )
        val repo = ModStudioRepository(temp.newFolder("studio-fail"), temp.newFolder("cache-fail"))

        // Duplicate case-folded overlay path fails closed.
        val dupOverlay = runCatching {
            repo.buildModPack(
                title = "Dup Overlay",
                resourceVersion = "1.64.1",
                tasks = listOf(SkinTransformTask(15000, 15009)),
                readResource = { rel -> files[rel] },
                dictionaryBytes = null,
                overlay = StudioOverlay.Folder(
                    name = "dup",
                    files = mapOf(
                        "Sound/Test.wem" to { byteArrayOf(1).inputStream() },
                        "Sound/test.wem" to { byteArrayOf(2).inputStream() },
                    ),
                ),
            )
        }.exceptionOrNull()
        assertTrue(dupOverlay is IllegalArgumentException && "trùng" in dupOverlay.message.orEmpty())

        // Two transforms for the same hero in one pack with AssetRef enabled fails closed.
        val sameHero = runCatching {
            repo.buildModPack(
                title = "Same Hero",
                resourceVersion = "1.64.1",
                tasks = listOf(SkinTransformTask(15000, 15009), SkinTransformTask(15001, 15009)),
                readResource = { rel -> files[rel] },
                dictionaryBytes = null,
            )
        }.exceptionOrNull()
        assertTrue(sameHero != null && "AssetRef" in sameHero.message.orEmpty())
    }

    private fun writeInt32LE(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value and 0xFF).toByte()
        data[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun buildMses(records: List<ByteArray>): ByteArray {
        val header = ByteArray(MsesHeroSkinTable.HEADER_SIZE)
        "MSES".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        writeInt32LE(header, 4, 7); writeInt32LE(header, 8, 877)
        writeInt32LE(header, 12, records.size); writeInt32LE(header, 132, MsesHeroSkinTable.HEADER_SIZE)
        val out = ByteArrayOutputStream().apply { write(header) }
        for (rec in records) {
            val len = ByteArray(4); writeInt32LE(len, 0, rec.size); out.write(len); out.write(rec)
        }
        return out.toByteArray()
    }

    private fun buildSkinRec(skinId: Int, heroId: Int, skinIndex: Int, hName: String, sName: String, pic: String, img: String): ByteArray {
        val out = ByteArrayOutputStream()
        fun u32(v: Int) { val b = ByteArray(4); writeInt32LE(b, 0, v); out.write(b) }
        fun lstr(s: String) { val b = s.toByteArray(Charsets.UTF_8); u32(b.size + 1); out.write(b); out.write(0) }
        u32(skinId); u32(heroId); lstr(hName); u32(skinIndex); lstr(sName); lstr(pic); lstr(img)
        return out.toByteArray()
    }

    private fun buildAssetRef(heroId: Int): BinaryXNode {
        fun str(n: String, v: String) = BinaryXNode(n, listOf(BinaryXAttribute.ofString("JT", "Pri"), BinaryXAttribute.ofString("Type", "System.String"), BinaryXAttribute.ofString("V", v)))
        fun i32(n: String, v: Int) = BinaryXNode(n, listOf(BinaryXAttribute.ofString("JT", "Pri"), BinaryXAttribute.ofString("Type", "System.Int32"), BinaryXAttribute.ofString("V", v.toString())))
        val el = BinaryXNode("Element", listOf(BinaryXAttribute.ofString("JT", "Com")), children = listOf(str("v1", "prefab_skill_effects/hero_skill_effects/${heroId}_demo/atk_01"), i32("v2", 1)))
        val grp = BinaryXNode("particlesInFirstLayer", listOf(BinaryXAttribute.ofString("JT", "Arr")), children = listOf(el))
        val base = BinaryXNode("baseSubset", listOf(BinaryXAttribute.ofString("JT", "Com"), BinaryXAttribute.ofString("Type", "AssetRefAnalyser.AssetReferenceSubset")), children = listOf(grp))
        return BinaryXNode("ROOT", listOf(BinaryXAttribute.ofString("JT", "Com"), BinaryXAttribute.ofString("Type", "AssetRefAnalyser.AssetReferenceSet")), children = listOf(base))
    }

    private fun buildActorInfo(heroId: Int, skinIndex: Int = 9): BinaryXNode {
        fun str(n: String, v: String) = BinaryXNode(n, listOf(BinaryXAttribute.ofString("JT", "Pri"), BinaryXAttribute.ofString("Type", "System.String"), BinaryXAttribute.ofString("V", v)))
        fun arr(n: String, vs: List<String>) = BinaryXNode(n, listOf(BinaryXAttribute.ofString("JT", "Arr"), BinaryXAttribute.ofString("Type", "System.String[]")), children = vs.map { str("Element", it) })
        val sk = BinaryXNode("Element", children = listOf(arr("ArtSkinPrefabLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_Demo/${heroId}${skinIndex + 1}_Demo_LOD1"))))
        return BinaryXNode("ROOT", listOf(BinaryXAttribute.ofString("JT", "Com"), BinaryXAttribute.ofString("Type", "Assets.Scripts.GameLogic.CActorInfo")), children = listOf(arr("ArtPrefabLOD", listOf("Prefab_Characters/Prefab_Hero/${heroId}_Demo/${heroId}1_Demo_LOD1")), BinaryXNode("SkinPrefab", listOf(BinaryXAttribute.ofString("JT", "Arr")), children = listOf(sk))))
    }

    private fun packZip(members: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in members) {
                zos.putNextEntry(ZipEntry(name).apply { time = 0L }); zos.write(bytes); zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
