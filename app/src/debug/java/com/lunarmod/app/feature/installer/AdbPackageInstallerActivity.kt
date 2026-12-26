package com.lunarmod.app.feature.installer

import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.lunarmod.app.LunarModApplication
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Debug-only Wireless/USB ADB bridge protected by `android.permission.DUMP`.
 * Executes the exact same [UnifiedPackageInstaller] pipeline (probe, compatibility check, import,
 * validate, backup, install, checksum verify, restore, rollback) and persists state into the shared
 * LunarMod UI registry.
 */
class AdbPackageInstallerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val op = intent.getStringExtra("operation")?.uppercase()
        val app = application as LunarModApplication
        val repo = app.modHubRepository
        val installer = app.packageInstaller
        val backendExtra = intent.getStringExtra("backend")?.uppercase()?.let { name ->
            AccessBackend.entries.firstOrNull { it.name == name }
        }
        val detectedGameVersion = detectGameVersion()

        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                when (op) {
                    "STATUS" -> {
                        val states = installer.inspectAllBackends()
                        for ((backend, st) in states) {
                            Log.i(
                                TAG,
                                "BACKEND=${backend.name} readiness=${st.readiness} layer=${st.controlLayer} errorCategory=${st.errorCategory} uid=${st.executorUid} dest=${st.destinationLabel} grant=${st.grantSource} adb=${st.discoveredAdbEndpoint} probeReadable=${st.probe?.readable} probeWritable=${st.probe?.writable} versions=${st.probe?.detectedResourceVersions} summary=${st.summary}",
                            )
                        }
                    }
                    "PROBE" -> {
                        val targetBackend = backendExtra ?: AccessBackend.SHIZUKU
                        val customDest = intent.getStringExtra("destination")
                        val createIfMissing = intent.getBooleanExtra("createIfMissing", false)
                        val verifyWrite = intent.getBooleanExtra("verifyWrite", createIfMissing)
                        val probe = installer.probeDestination(targetBackend, customDest, createIfMissing, verifyWrite)
                        Log.i(
                            TAG,
                            "PROBE backend=${targetBackend.name} dest=${probe.destinationRelPath} reachable=${probe.reachable} readable=${probe.readable} writable=${probe.writable} uid=${probe.executorUid} versions=${probe.detectedResourceVersions} extra=${probe.detectedExtraDirectories} layer=${probe.controlLayer} errorCategory=${probe.errorCategory} errno=${probe.errno} msg=${probe.message}",
                        )
                    }
                    "SET_DEST" -> {
                        val targetBackend = backendExtra ?: AccessBackend.SHIZUKU
                        val customDest = intent.getStringExtra("destination")
                            ?: error("Thiếu extra --es destination <relative-path>")
                        val probe = installer.setDestination(targetBackend, customDest, createIfMissing = true)
                        Log.i(
                            TAG,
                            "SET_DEST_OK backend=${targetBackend.name} dest=${probe.destinationRelPath} canonical=${probe.canonicalPath} uid=${probe.executorUid} versions=${probe.detectedResourceVersions}",
                        )
                    }
                    "GAME_INFO" -> {
                        val targetBackend = backendExtra ?: AccessBackend.SHIZUKU
                        logGameInventory(installer.inspectGameResources(targetBackend))
                    }
                    "CHECK", "GAME_CHECK" -> {
                        val pack = resolvePack(repo)
                        val targetBackend = backendExtra ?: installer.preferredBackend
                        val dictionary = intent.getStringExtra("zstdDictionaryPath")?.let { path ->
                            val file = File(path)
                            require(file.isFile && file.length() in 1..1024L * 1024) { "Zstandard dictionary không hợp lệ." }
                            file.readBytes()
                        }
                        val report = installer.checkCompatibility(
                            pack, targetBackend, detectedGameVersion, gameTargetOnly = op == "GAME_CHECK",
                            dictionaryOverride = dictionary,
                            targetSkinId = intent.getIntExtra("skinId", 0).takeIf { it > 0 },
                        )
                        Log.i(
                            TAG,
                            "CHECK pack=${report.packTitle} sha256=${report.packSha256} version=${report.detectedVersion} targetGame=${report.targetVersion} entries=${report.entryCount} packageVerified=${report.packageVerified} canInstall=${report.canInstall} conflicts=${report.conflictsWithInstalled.size} preExisting=${report.preExistingDestinationFiles.size} missingDeps=${report.missingDependencies.size} protectedInner=${report.protectedInnerEntryCount} canSuggestMix=${report.canSuggestMix}",
                        )
                        report.checks.forEach { item ->
                            Log.i(TAG, "CHECK_ITEM id=${item.id} severity=${item.severity} summary=${item.summary}")
                        }
                        report.gameInventory?.let(::logGameInventory)
                        report.overlayDependencies?.let { dependencies ->
                            Log.i(TAG, "GAME_REFERENCES compared=${dependencies.comparedFiles.size} introduced=${dependencies.introducedReferences.size} retargeted=${dependencies.retargetedReferences.size} stockAudio=${dependencies.stockAudioReferences.size} supplied=${dependencies.suppliedBundleAndAudioFiles.size} issues=${dependencies.issues.size}")
                            dependencies.introducedReferences.forEach { ref ->
                                Log.i(TAG, "GAME_REFERENCE kind=${ref.kind} key=${ref.key} source=${ref.sourcePath}")
                            }
                            dependencies.stockAudioReferences.forEach { ref ->
                                Log.i(TAG, "GAME_STOCK_AUDIO kind=${ref.kind} key=${ref.key} source=${ref.sourcePath}")
                            }
                            dependencies.issues.forEach { Log.w(TAG, "GAME_REFERENCE_ISSUE $it") }
                        }
                        report.checkedAudioBanks.forEach { (label, paths) ->
                            Log.i(TAG, "GAME_BANK_FILES label=$label present=$paths")
                        }
                    }
                    "LIST" -> {
                        val vault = repo.loadVaultPacks()
                        val installed = installer.loadInstalledPacks()
                        Log.i(TAG, "VAULT_COUNT=${vault.size} INSTALLED_COUNT=${installed.size} GAME_VERSION=$detectedGameVersion")
                        vault.forEach { v ->
                            Log.i(TAG, "VAULT id=${v.id} title=${v.title} ver=${v.resourceVersion} entries=${v.entryCount} sha256=${v.sha256.take(12)} restoreFor=${v.restoreForSha256 != null}")
                        }
                        installed.forEach { rec ->
                            Log.i(
                                TAG,
                                "INSTALLED tx=${rec.transactionId} pack=${rec.packTitle} backend=${rec.backend} uid=${rec.executorUid} files=${rec.files.size} state=${rec.state} dest=${rec.destinationLabel}",
                            )
                        }
                    }
                    "INSTALL" -> {
                        val pack = resolvePack(repo)
                        val targetBackend = backendExtra ?: AccessBackend.WIRELESS_ADB
                        val allowConflict = intent.getBooleanExtra("allowConflict", false)
                        val outcome = installer.install(
                            pack = pack,
                            backendOverride = targetBackend,
                            targetGameVersion = detectedGameVersion,
                            allowConflictOverwrite = allowConflict,
                        )
                        Log.i(
                            TAG,
                            "INSTALL_OK tx=${outcome.record.transactionId} pack=${outcome.record.packTitle} backend=${outcome.record.backend} uid=${outcome.record.executorUid} files=${outcome.record.files.size} backedUp=${outcome.backedUpFileCount} created=${outcome.createdFileCount} dest=${outcome.record.destinationLabel} compatChecks=${outcome.compatibilityReport?.checks?.size ?: 0}",
                        )
                    }
                    "VERIFY" -> {
                        val txId = intent.getStringExtra("transactionId")
                            ?: installer.loadInstalledPacks().firstOrNull()?.transactionId
                            ?: error("Chưa có gói nào đang cài để kiểm tra.")
                        val result = installer.verifyInstalled(txId)
                        Log.i(
                            TAG,
                            "VERIFY_${if (result.passed) "PASS" else "FAIL"} tx=${result.transactionId} backend=${result.backend} uid=${result.executorUid} verified=${result.verifiedCount} missing=${result.missingPaths.size} mismatched=${result.mismatchedPaths.size}",
                        )
                    }
                    "RESTORE" -> {
                        val txId = intent.getStringExtra("transactionId")
                        if (txId.equals("ALL", ignoreCase = true)) {
                            val results = installer.restoreAll()
                            Log.i(TAG, "RESTORE_ALL_OK count=${results.size}")
                            results.forEach { r ->
                                Log.i(TAG, "RESTORED tx=${r.transactionId} backend=${r.backend} uid=${r.executorUid} restoredBackups=${r.restoredBackupCount} deletedNew=${r.deletedNewFileCount}")
                            }
                        } else {
                            val targetTx = txId ?: installer.loadInstalledPacks().firstOrNull()?.transactionId
                                ?: error("Chưa có gói nào đang cài để khôi phục.")
                            val r = installer.restoreInstalled(targetTx)
                            Log.i(
                                TAG,
                                "RESTORE_OK tx=${r.transactionId} backend=${r.backend} uid=${r.executorUid} restoredBackups=${r.restoredBackupCount} deletedNew=${r.deletedNewFileCount}",
                            )
                        }
                    }
                    else -> Log.e(TAG, "Unsupported operation=$op. Use STATUS, PROBE, SET_DEST, GAME_INFO, GAME_CHECK, CHECK, LIST, INSTALL, VERIFY, or RESTORE.")
                }
            }.onFailure { err ->
                when (err) {
                    is AccessBackendException -> Log.w(
                        TAG,
                        "BLOCKED op=$op layer=${err.controlLayer} errorCategory=${err.category} errno=${err.errno} msg=${err.message}",
                    )
                    is PackageConflictException -> Log.w(
                        TAG,
                        "CONFLICT_BLOCKED op=$op conflicts=${err.report.conflictsWithInstalled.size} canSuggestMix=${err.report.canSuggestMix} msg=${err.message}",
                    )
                    is PackageIncompatibleException -> Log.e(
                        TAG,
                        "INCOMPATIBLE op=$op pack=${err.report.packTitle} msg=${err.message}",
                    )
                    else -> Log.e(TAG, "OPERATION_FAILED op=$op error=${err.message}", err)
                }
            }
            runOnUiThread { finish() }
        }
    }

    private fun logGameInventory(inventory: GameResourceInventory) {
        Log.i(
            TAG,
            "GAME_INFO package=${GameResourceTarget.PACKAGE_NAME} versionName=${inventory.clientVersion} versionCode=${inventory.clientVersionCode} resourceRoot=${GameResourceTarget.RESOURCE_ROOT} backend=${inventory.requestedBackend} executor=${inventory.executorBackend} uid=${inventory.executorUid} extra=${inventory.extraDirectories} layer=${inventory.controlLayer} errorCategory=${inventory.errorCategory} errno=${inventory.errno} msg=${inventory.accessMessage}",
        )
        inventory.resourceMarkers.forEach { marker ->
            Log.i(TAG, "GAME_RESOURCE directory=${marker.directory} patch=${marker.patchVersion} revision=${marker.revision} sha256=${marker.sha256} issue=${marker.issue}")
        }
    }

    private suspend fun resolvePack(repo: com.lunarmod.app.data.ModHubRepository) = when {
        !intent.getStringExtra("zipPath").isNullOrBlank() -> {
            val zipPath = intent.getStringExtra("zipPath")!!
            val file = File(zipPath)
            require(file.isFile && file.canRead()) { "Không đọc được ZIP tại $zipPath" }
            repo.importZipToVault(file.name, { file.inputStream() }, sourceLabel = "ADB Wi-Fi")
        }
        !intent.getStringExtra("packId").isNullOrBlank() -> {
            val packId = intent.getStringExtra("packId")!!
            repo.loadVaultPacks().firstOrNull { it.id == packId }
                ?: error("Không tìm thấy gói packId=$packId trong Kho.")
        }
        else -> repo.loadVaultPacks().firstOrNull { it.restoreForSha256 == null }
            ?: error("Kho chưa có gói mod nào để cài.")
    }

    private fun detectGameVersion(): String? {
        val packages = listOf("com.garena.game.kgvn", "com.garena.game.kgtw", "com.garena.game.kgth", "com.garena.game.kgid", "com.ngame.allstar.eu")
        for (pkg in packages) {
            val ver = runCatching { packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull() ?: continue
            return Regex("""\d+\.\d+\.\d+""").find(ver)?.value ?: ver
        }
        return null
    }

    private companion object {
        const val TAG = "LunarModAdbInstaller"
    }
}
