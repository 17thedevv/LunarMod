package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

enum class OverlayReferenceKind { CHARACTER_PREFAB, EFFECT_PREFAB, OTHER, AUDIO_EVENT, AUDIO_BANK }

data class OverlayReference(
    val sourcePath: String,
    val kind: OverlayReferenceKind,
    val key: String,
)

data class OverlayDependencyReport(
    val comparedFiles: List<String>,
    val introducedReferences: List<OverlayReference>,
    val retargetedReferences: List<OverlayReference>,
    val stockAudioReferences: List<OverlayReference>,
    val suppliedBundleAndAudioFiles: List<String>,
    val issues: List<String>,
)

/**
 * Diffs readable reference metadata against the selected baseline. These keys need a physical catalog
 * or verified bundle contents. A path-like string alone cannot attest to a Unity object or Wwise bank.
 */
object OverlayDependencyInspector {
    const val MAX_METADATA_BYTES = 8L * 1024 * 1024
    private val assetRef = Regex("AssetRefs/Hero/[0-9]{3}_AssetRef\\.bytes", RegexOption.IGNORE_CASE)
    private val actorInfo = Regex("Prefab_Characters/Actor_[0-9]{3}_Infos\\.pkg\\.bytes", RegexOption.IGNORE_CASE)
    private val actions = Regex("Ages/Prefab_Characters/Prefab_Hero/Actor_[0-9]{3}_Actions\\.pkg\\.bytes", RegexOption.IGNORE_CASE)
    private val audioFiles = SkinSoundDatabin.transformablePaths.filter { it.startsWith("Databin/Client/Sound/") }.sorted()

    fun inspect(
        archive: File,
        payloadPaths: List<String>,
        resourceVersion: String,
        dictionary: ByteArray?,
        targetSkinIds: Set<Int> = emptySet(),
        readBaseline: (String) -> ByteArray?,
    ): OverlayDependencyReport = ZipFile(archive).use { zip ->
        inspectFiles(payloadPaths, resourceVersion, dictionary, targetSkinIds, readBaseline = readBaseline) { path ->
            val entry = checkNotNull(zip.getEntry(path)) { "Thiếu mục ZIP $path" }
            val output = ByteArrayOutputStream()
            zip.getInputStream(entry).use { VerifiedModPayload.copyBounded(it, output, MAX_METADATA_BYTES) }
            output.toByteArray()
        }
    }

    internal fun inspectFiles(
        payloadPaths: Collection<String>,
        resourceVersion: String,
        dictionary: ByteArray?,
        targetSkinIds: Set<Int>,
        outputSkinIds: Set<Int> = targetSkinIds,
        readBaseline: (String) -> ByteArray?,
        requireStockAudioTables: Boolean = true,
        readOutput: (String) -> ByteArray,
    ): OverlayDependencyReport {
        val compared = mutableListOf<String>()
        val introduced = linkedSetOf<OverlayReference>()
        val retargeted = linkedSetOf<OverlayReference>()
        val stockAudio = linkedSetOf<OverlayReference>()
        val issues = mutableListOf<String>()
        val supplied = payloadPaths.filter {
            ModPackagePaths.classifyPath(it) in setOf(ModResourceCategory.ASSET_BUNDLE, ModResourceCategory.SOUND, ModResourceCategory.SOUND_DLC)
        }

        for (path in payloadPaths.sorted()) {
            val relative = ModPackagePaths.stripVersionRootPrefix(path)
            val heroId = ModPackagePaths.detectHeroId(relative)
            val indexable = relative.matches(assetRef) || relative.matches(actorInfo) || relative.matches(actions)
            if (!indexable && relative !in audioFiles) continue
            val beforeRaw = try {
                readBaseline(path)
            } catch (error: IllegalArgumentException) {
                issues.add("$path: ${error.message}")
                continue
            }
            if (beforeRaw == null) {
                issues.add("$path: thiếu bản nền để đối chiếu")
                continue
            }
            try {
                val afterRaw = readOutput(path)
                require(afterRaw.size.toLong() <= MAX_METADATA_BYTES) { "Tệp metadata vượt giới hạn: $path" }
                if (relative in audioFiles) {
                    if (outputSkinIds.isEmpty()) {
                        issues.add("$path: cần Skin ID đích để chọn bản ghi âm thanh")
                        continue
                    }
                    val before = audioReferences(relative, beforeRaw, dictionary, outputSkinIds)
                    val after = audioReferences(relative, afterRaw, dictionary, outputSkinIds)
                    for ((kind, key) in after - before) introduced.add(OverlayReference(path, kind, key))
                } else {
                    val before = index(checkNotNull(heroId), resourceVersion, relative, beforeRaw, dictionary)
                    val after = index(heroId, resourceVersion, relative, afterRaw, dictionary)
                    val beforeByKey = before.references.associateBy { it.path }
                    for (reference in after.references) {
                        val match = beforeByKey[reference.path]
                        val candidate = OverlayReference(path, referenceKind(reference.path), reference.path)
                        if (match == null) introduced.add(candidate)
                        else if (!match.origins.containsAll(reference.origins)) retargeted.add(candidate)
                    }
                    for (event in after.soundEvents - before.soundEvents.toSet()) {
                        introduced.add(OverlayReference(path, OverlayReferenceKind.AUDIO_EVENT, event))
                    }
                    val opaque = after.actionMembers.count { it.status != ActionMemberStatus.READABLE_XML }
                    if (opaque > 0) issues.add("$path: $opaque mục Actions chưa đọc được")
                }
                compared.add(path)
            } catch (error: Exception) {
                issues.add("$path: ${error.message ?: error.javaClass.simpleName}")
            }
        }

        // The target slot's stock bindings provide audio candidates even for a visual-only archive.
        for (relative in audioFiles.takeIf { targetSkinIds.isNotEmpty() }.orEmpty()) {
            val path = "Resources/$resourceVersion/$relative"
            val stock = try {
                readBaseline(path)
            } catch (error: IllegalArgumentException) {
                issues.add("$path: ${error.message}")
                continue
            }
            if (stock == null) {
                if (requireStockAudioTables) issues.add("$path: thiếu bảng âm thanh tại đích")
                continue
            }
            try {
                for ((kind, key) in audioReferences(relative, stock, dictionary, targetSkinIds)) {
                    stockAudio.add(OverlayReference(path, kind, key))
                }
            } catch (error: Exception) {
                issues.add("$path: ${error.message ?: error.javaClass.simpleName}")
            }
        }

        return OverlayDependencyReport(compared, introduced.toList(), retargeted.toList(), stockAudio.toList(), supplied, issues)
    }

    private fun index(heroId: Int, version: String, relative: String, raw: ByteArray, dictionary: ByteArray?) =
        PrefabReferenceIndexer.indexHero(
            heroId = heroId,
            resourceVersion = version,
            heroSkinTable = null,
            actorInfoPkgZip = raw.takeIf { relative.matches(actorInfo) },
            assetRefWrapped = raw.takeIf { relative.matches(assetRef) },
            actionsPkgZip = raw.takeIf { relative.matches(actions) },
            dictionary = dictionary,
        )

    private fun audioReferences(path: String, raw: ByteArray, dictionary: ByteArray?, skins: Set<Int>) =
        SkinSoundDatabin.readSkinLinks(path, AovZstdEnvelope.decode(raw, dictionary), skins)
            .mapTo(linkedSetOf()) { (isBank, label) ->
                (if (isBank) OverlayReferenceKind.AUDIO_BANK else OverlayReferenceKind.AUDIO_EVENT) to label
            }

    private fun referenceKind(path: String): OverlayReferenceKind = when {
        path.startsWith("prefab_skill_effects/", ignoreCase = true) -> OverlayReferenceKind.EFFECT_PREFAB
        path.startsWith("prefab_hero/", ignoreCase = true) ||
            path.startsWith("prefab_characters/", ignoreCase = true) -> OverlayReferenceKind.CHARACTER_PREFAB
        else -> OverlayReferenceKind.OTHER
    }
}
