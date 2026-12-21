package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class SkinBackingFile(
    val relativePath: String,
    val category: String,
    val sizeBytes: Int,
    val present: Boolean,
    val note: String = "",
)

data class SkinResourceProfile(
    val heroId: Int,
    val skinId: Int,
    val skinIndex: Int,
    val heroName: String,
    val skinName: String,
    val msesPicId: String?,
    val msesAssetTokens: List<String>,
    val backingFiles: List<SkinBackingFile>,
    val assetRefAllPaths: List<String>,
    val assetRefSkinPaths: List<String>,
    val actorInfoMatchedElement: String?,
    val actorInfoElementCount: Int,
    val actorInfoLodPaths: List<String>,
    val actionXmlCount: Int,
    val actionProtectedCount: Int,
    val actionSoundEvents: List<String>,
    val soundDatabinHints: List<String>,
    val warnings: List<String>,
) {
    val presentFileCount: Int get() = backingFiles.count { it.present }
}

data class GameSkinCoverageSummary(
    val totalSourceFiles: Int,
    val totalArchiveEntries: Int,
    val totalMsesSkins: Int,
    val totalMsesHeroes: Int,
    val playableHeroesTotal: Int,
    val playableHeroesCovered: Int,
    val missingPlayableHeroIds: List<Int>,
    val assetRefCount: Int,
    val actorInfoCount: Int,
    val actionPackageCount: Int,
    val soundDatabinCount: Int,
    val skinAuxDatabinCount: Int,
    val heroAssetBundleCount: Int,
    val soundWemCount: Int,
    val skinsWithVietnameseName: Int,
)

data class ExportedRawResourcePack(
    val outputZip: Path,
    val archiveBytes: Long,
    val archiveSha256: String,
    val fileCount: Int,
    val includedPaths: List<String>,
)

/**
 * Inspects and extracts complete per-hero / per-skin and full-game original resource inventories
 * from an extracted AoV resource set (APK or Resources.zip + optional hotfix overlay).
 */
object SkinResourceProfiler {
    private val prettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private val ASCII_TOKEN_REGEX = Regex("""[A-Za-z0-9_./-]{5,}""")

    val CORE_SOUND_DATABINS: List<String> = listOf(
        "Databin/Client/Sound/ACHeroBank.bytes",
        "Databin/Client/Sound/ACHeroSound.bytes",
        "Databin/Client/Sound/HeroSound.bytes",
        "Databin/Client/Sound/BattleBank.bytes",
        "Databin/Client/Sound/LobbyBank.bytes",
        "Databin/Client/Sound/LobbySound.bytes",
        "Databin/Client/Sound/ChatSound.bytes",
        "Databin/Client/Sound/CoupleSound.bytes",
        "Databin/Client/Sound/MonsterAndOrganSound.bytes",
        "Databin/Client/Sound/SceneBank.bytes",
        "Databin/Client/Sound/SceneSound.bytes",
    )

    val SKIN_AUX_DATABINS: List<String> = listOf(
        "Databin/Client/Actor/hero.bytes",
        "Databin/Client/Actor/ResSkinSeniorLabelCfg.bytes",
        "Databin/Client/Actor/ResAwakenBattleEffect.bytes",
        "Databin/Client/Actor/ResAwakenBattleSound.bytes",
        "Databin/Client/Actor/SkinWakeCondition.bytes",
        "Databin/Client/Actor/herowake.bytes",
        "Databin/Client/Actor/ResComponentPrefabReplace.bytes",
        "Databin/Client/Actor/ResComponentAnimReplace.bytes",
        "Databin/Client/Actor/ResComponentMeshReplace.bytes",
        "Databin/Client/Actor/BattleEffect.bytes",
        "Databin/Client/Huanhua/ResSkinExclusiveBattleEffectCfg.bytes",
        "Databin/Client/Motion/ResSkinMotionBaseCfg.bytes",
        "Databin/Client/Global/DLCConfig.bytes",
        "Databin/Client/Global/DLCConfigRegion.bytes",
        "Databin/Client/Global/HeadID.bytes",
        "Databin/Client/Global/HeadImage.bytes",
        "Databin/Client/Shop/HeroSkinShop.bytes",
        "Databin/Client/Shop/SkinPromotion.bytes",
    )

    fun summarizeCoverage(
        relativePaths: Set<String>,
        totalArchiveEntries: Int,
        playableHeroIds: Set<Int>,
        msesRecords: List<HeroSkinRecord>,
        languageMap: Map<String, String>,
    ): GameSkinCoverageSummary {
        val assetRefHeroIds = HashSet<Int>()
        val actorInfoHeroIds = HashSet<Int>()
        val actionHeroIds = HashSet<Int>()
        var soundDatabinCount = 0
        var auxDatabinCount = 0
        var heroBundleCount = 0
        var soundWemCount = 0

        for (p in relativePaths) {
            ASSET_REF_HERO_REGEX.find(p)?.groupValues?.get(1)?.toIntOrNull()?.let(assetRefHeroIds::add)
            ACTOR_INFO_HERO_REGEX.find(p)?.groupValues?.get(1)?.toIntOrNull()?.let(actorInfoHeroIds::add)
            ACTION_HERO_REGEX.find(p)?.groupValues?.get(1)?.toIntOrNull()?.let(actionHeroIds::add)
            if (p.startsWith("Databin/Client/Sound/")) soundDatabinCount++
            if (p in SKIN_AUX_DATABINS) auxDatabinCount++
            if (p.startsWith("assetbundle/", ignoreCase = true)) heroBundleCount++
            if (p.startsWith("Sound/", ignoreCase = true) && p.endsWith(".wem", ignoreCase = true)) soundWemCount++
        }

        val coveredPlayable = playableHeroIds.filter {
            it in assetRefHeroIds && it in actorInfoHeroIds && it in actionHeroIds
        }
        val missingPlayable = playableHeroIds.filterNot { it in coveredPlayable }.sorted()
        val namedSkins = msesRecords.count { rec ->
            rec.structured?.skinNameKey?.let { k -> !languageMap[k].isNullOrBlank() } == true
        }

        return GameSkinCoverageSummary(
            totalSourceFiles = relativePaths.size,
            totalArchiveEntries = totalArchiveEntries,
            totalMsesSkins = msesRecords.size,
            totalMsesHeroes = msesRecords.map { it.heroId }.distinct().size,
            playableHeroesTotal = playableHeroIds.size,
            playableHeroesCovered = coveredPlayable.size,
            missingPlayableHeroIds = missingPlayable,
            assetRefCount = assetRefHeroIds.size,
            actorInfoCount = actorInfoHeroIds.size,
            actionPackageCount = actionHeroIds.size,
            soundDatabinCount = soundDatabinCount,
            skinAuxDatabinCount = auxDatabinCount,
            heroAssetBundleCount = heroBundleCount,
            soundWemCount = soundWemCount,
            skinsWithVietnameseName = namedSkins,
        )
    }

    fun profileSkin(
        heroId: Int,
        skinId: Int,
        heroName: String,
        skinName: String,
        resourceVersion: String,
        msesTable: MsesHeroSkinTable?,
        msesRecord: HeroSkinRecord?,
        availableRelativePaths: Set<String>,
        readResource: (String) -> ByteArray?,
        dictionary: ByteArray?,
        codec: ZstdCodec = ZstdJniCodec,
    ): SkinResourceProfile {
        val skinIndex = msesRecord?.structured?.skinIndex ?: (skinId % 100)
        val warnings = ArrayList<String>()
        val backingFiles = ArrayList<SkinBackingFile>()

        val heroSkinRel = "Databin/Client/Actor/heroSkin.bytes"
        val assetRefRel = "AssetRefs/Hero/${heroId}_AssetRef.bytes"
        val actorInfoRel = "Prefab_Characters/Actor_${heroId}_Infos.pkg.bytes"
        val actionsRel = "Ages/Prefab_Characters/Prefab_Hero/Actor_${heroId}_Actions.pkg.bytes"

        fun recordFile(rel: String, category: String, note: String = ""): ByteArray? {
            val present = rel in availableRelativePaths
            val bytes = if (present) runCatching { readResource(rel) }.getOrNull() else null
            backingFiles.add(
                SkinBackingFile(
                    relativePath = rel,
                    category = category,
                    sizeBytes = bytes?.size ?: 0,
                    present = bytes != null,
                    note = note,
                ),
            )
            return bytes
        }

        recordFile(heroSkinRel, "MSES_SKIN", "Bảng định nghĩa skin toàn game")
        val assetRefRaw = recordFile(assetRefRel, "ASSET_REF", "Danh sách prefab/hiệu ứng tướng #$heroId")
        val actorInfoRaw = recordFile(actorInfoRel, "ACTOR_INFO", "Cấu trúc SkinPrefab/Element tướng #$heroId")
        val actionsRaw = recordFile(actionsRel, "ACTIONS", "Kịch bản chiêu thức & hiệu ứng tướng #$heroId")

        val soundHints = LinkedHashSet<String>()
        val skinIdStr = skinId.toString()
        val heroTag = "_${heroId}_"
        for (sndRel in CORE_SOUND_DATABINS) {
            val raw = recordFile(sndRel, "SOUND_DATABIN", "Bảng âm thanh / giọng nói skin")
            if (raw != null) {
                runCatching {
                    val env = AovZstdEnvelope.inspect(raw)
                    if (env.kind != AovEnvelopeKind.ZSTD_WRAPPED || (env.zstdDictId ?: 0L) == 0L || dictionary != null) {
                        val decoded = decodeIfZstd(raw, dictionary, codec)
                        val text = decoded.toString(Charsets.ISO_8859_1)
                        for (m in ASCII_TOKEN_REGEX.findAll(text)) {
                            val tok = m.value
                            if (tok.contains(skinIdStr) ||
                                (tok.contains(heroTag) && (tok.contains("skin", ignoreCase = true) || tok.contains("vo", ignoreCase = true) || tok.contains("sfx", ignoreCase = true) || tok.contains("hero", ignoreCase = true)))
                            ) {
                                soundHints.add("${sndRel.substringAfterLast('/')}: $tok")
                                if (soundHints.size >= 40) break
                            }
                        }
                    }
                }
            }
        }

        for (auxRel in SKIN_AUX_DATABINS) {
            if (auxRel in availableRelativePaths) {
                recordFile(auxRel, "SKIN_DATABIN", "Bảng phụ trợ skin/nhãn/hiệu ứng/DLC")
            }
        }

        val heroBundlePrefix = "assetbundle/battle/hero/${heroId}_"
        val showBundlePrefix = "assetbundle/show/"
        for (p in availableRelativePaths.sorted()) {
            val lower = p.lowercase()
            if (lower.startsWith(heroBundlePrefix) ||
                (lower.startsWith(showBundlePrefix) && lower.contains("${heroId}_"))
            ) {
                recordFile(p, "ASSET_BUNDLE", "Gói 3D/texture có sẵn trong nguồn")
            }
        }

        val heroIndex = runCatching {
            PrefabReferenceIndexer.indexHero(
                heroId = heroId,
                resourceVersion = resourceVersion,
                heroSkinTable = msesTable,
                actorInfoPkgZip = actorInfoRaw,
                assetRefWrapped = assetRefRaw,
                actionsPkgZip = actionsRaw,
                dictionary = dictionary,
                codec = codec,
            )
        }.onFailure { err ->
            warnings.add("Không lập được chỉ mục đầy đủ tướng #$heroId: ${err.message}")
        }.getOrNull()

        val allAssetRefPaths = heroIndex?.references
            ?.filter { ref ->
                ref.origins.any {
                    it.source == ReferenceSource.ASSET_REF_BASE || it.source == ReferenceSource.ASSET_REF_SKIN_SUBSET
                }
            }
            ?.map { it.path }
            .orEmpty()

        val altSkinTag = "${heroId}${skinIndex + 1}_"
        val skinAssetRefPaths = heroIndex?.references
            ?.filter { ref ->
                ref.origins.any { it.source == ReferenceSource.ASSET_REF_SKIN_SUBSET && it.skinId == skinId } ||
                    ref.path.contains("/$skinId/", ignoreCase = true) ||
                    ref.path.contains("${skinId}_", ignoreCase = true) ||
                    (skinIndex > 0 && ref.path.contains(altSkinTag, ignoreCase = true))
            }
            ?.map { it.path }
            .orEmpty()

        val slotMapping = heroIndex?.skinSlotMappings?.firstOrNull { it.skinId == skinId }
        val matchedElemSummary = slotMapping?.matchedElementIndex?.let { idx ->
            heroIndex.actorSkinElements.firstOrNull { it.elementIndex == idx }
        }
        val matchedLabel = when {
            skinIndex == 0 -> "Skin gốc (Base ActorInfo #$skinId)"
            matchedElemSummary != null -> {
                val sample = matchedElemSummary.prefabLodPaths.firstOrNull()
                    ?: matchedElemSummary.lobbyShowLodPaths.firstOrNull()
                    ?: slotMapping.matchedPrefix.orEmpty()
                "Element[${matchedElemSummary.elementIndex}] (${sample.substringAfterLast('/')})"
            }
            heroIndex != null -> "Chưa khớp tự động trong ${heroIndex.actorSkinElements.size} SkinPrefab/Element"
            else -> null
        }
        val lodPaths = matchedElemSummary?.let {
            (it.prefabLodPaths + it.lobbyShowLodPaths + listOfNotNull(it.lobbyCameraPath, it.lobbyNodePath)).distinct()
        }.orEmpty()

        val actionXmlCount = heroIndex?.actionMembers?.count { it.status == ActionMemberStatus.READABLE_XML } ?: 0
        val actionProtectedCount = heroIndex?.protectedActionCount ?: 0

        return SkinResourceProfile(
            heroId = heroId,
            skinId = skinId,
            skinIndex = skinIndex,
            heroName = heroName,
            skinName = skinName,
            msesPicId = msesRecord?.structured?.skinPicId,
            msesAssetTokens = msesRecord?.assetTokens.orEmpty(),
            backingFiles = backingFiles,
            assetRefAllPaths = allAssetRefPaths,
            assetRefSkinPaths = skinAssetRefPaths,
            actorInfoMatchedElement = matchedLabel,
            actorInfoElementCount = heroIndex?.actorSkinElements?.size ?: 0,
            actorInfoLodPaths = lodPaths,
            actionXmlCount = actionXmlCount,
            actionProtectedCount = actionProtectedCount,
            actionSoundEvents = heroIndex?.soundEvents.orEmpty(),
            soundDatabinHints = soundHints.toList(),
            warnings = warnings,
        )
    }

    /**
     * Writes a verified raw resource ZIP containing the selected original files under
     * `Resources/<resourceVersion>/...` plus an optional JSON inventory manifest.
     */
    fun exportRawResourcePack(
        outputZip: Path,
        resourceVersion: String,
        filesByRelativePath: Map<String, ByteArray>,
        inventoryJsonName: String? = null,
        inventoryObject: Any? = null,
    ): ExportedRawResourcePack {
        if (filesByRelativePath.isEmpty()) {
            throw ResourceFormatException("Không có tệp tài nguyên nào để xuất.")
        }
        Files.createDirectories(outputZip.toAbsolutePath().normalize().parent)
        val tempFile = outputZip.resolveSibling(".${outputZip.fileName}.${UUID.randomUUID()}.tmp")
        val included = ArrayList<String>(filesByRelativePath.size + 1)
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile.toFile()))).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                if (inventoryJsonName != null && inventoryObject != null) {
                    val jsonBytes = (prettyGson.toJson(inventoryObject) + "\n").toByteArray(Charsets.UTF_8)
                    zos.putNextEntry(ZipEntry(inventoryJsonName).apply { time = 0L })
                    zos.write(jsonBytes)
                    zos.closeEntry()
                    included.add(inventoryJsonName)
                }
                for ((rel, bytes) in filesByRelativePath.toSortedMap()) {
                    val clean = rel.trimStart('/').replace('\\', '/')
                    if (!ModPackagePaths.isSafeRelativePath(clean)) continue
                    val archivePath = "Resources/$resourceVersion/$clean"
                    zos.putNextEntry(ZipEntry(archivePath).apply { time = 0L })
                    zos.write(bytes)
                    zos.closeEntry()
                    included.add(archivePath)
                }
            }
            moveReplace(tempFile, outputZip)
        } finally {
            Files.deleteIfExists(tempFile)
        }
        val finalBytes = Files.readAllBytes(outputZip)
        return ExportedRawResourcePack(
            outputZip = outputZip,
            archiveBytes = finalBytes.size.toLong(),
            archiveSha256 = ModPackageBuilder.sha256Hex(finalBytes),
            fileCount = included.size,
            includedPaths = included,
        )
    }

    private fun decodeIfZstd(raw: ByteArray, dictionary: ByteArray?, codec: ZstdCodec): ByteArray {
        val env = AovZstdEnvelope.inspect(raw)
        return if (env.kind == AovEnvelopeKind.ZSTD_WRAPPED) {
            AovZstdEnvelope.decode(raw, dictionary, codec = codec)
        } else {
            raw
        }
    }

    private fun moveReplace(source: Path, destination: Path) {
        try {
            Files.move(source, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination, REPLACE_EXISTING)
        }
    }

    private val ASSET_REF_HERO_REGEX = Regex("""^AssetRefs/Hero/(\d+)_AssetRef\.bytes$""")
    private val ACTOR_INFO_HERO_REGEX = Regex("""^Prefab_Characters/Actor_(\d+)_Infos\.pkg\.bytes$""")
    private val ACTION_HERO_REGEX = Regex("""^Ages/Prefab_Characters/Prefab_Hero/Actor_(\d+)_Actions\.pkg\.bytes$""")
}
