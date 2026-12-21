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
 * Executes the exact same [UnifiedPackageInstaller] pipeline (import, validate, backup, install,
 * checksum verify, restore, rollback) and persists state into the shared LunarMod UI registry.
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

        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                when (op) {
                    "STATUS" -> {
                        val states = installer.inspectAllBackends()
                        for ((backend, st) in states) {
                            Log.i(
                                TAG,
                                "BACKEND=${backend.name} readiness=${st.readiness} uid=${st.executorUid} dest=${st.destinationLabel} adb=${st.discoveredAdbEndpoint} summary=${st.summary}",
                            )
                        }
                    }
                    "LIST" -> {
                        val vault = repo.loadVaultPacks()
                        val installed = installer.loadInstalledPacks()
                        Log.i(TAG, "VAULT_COUNT=${vault.size} INSTALLED_COUNT=${installed.size}")
                        vault.forEach { v ->
                            Log.i(TAG, "VAULT id=${v.id} title=${v.title} sha256=${v.sha256.take(12)} restoreFor=${v.restoreForSha256 != null}")
                        }
                        installed.forEach { rec ->
                            Log.i(
                                TAG,
                                "INSTALLED tx=${rec.transactionId} pack=${rec.packTitle} backend=${rec.backend} uid=${rec.executorUid} files=${rec.files.size} state=${rec.state} dest=${rec.destinationLabel}",
                            )
                        }
                    }
                    "INSTALL" -> {
                        val zipPath = intent.getStringExtra("zipPath")
                        val packId = intent.getStringExtra("packId")
                        val pack = when {
                            !zipPath.isNullOrBlank() -> {
                                val file = File(zipPath)
                                require(file.isFile && file.canRead()) { "Không đọc được ZIP tại $zipPath" }
                                repo.importZipToVault(file.name, { file.inputStream() }, sourceLabel = "ADB Wi-Fi")
                            }
                            !packId.isNullOrBlank() -> repo.loadVaultPacks().firstOrNull { it.id == packId }
                                ?: error("Không tìm thấy gói packId=$packId trong Kho.")
                            else -> repo.loadVaultPacks().firstOrNull { it.restoreForSha256 == null }
                                ?: error("Kho chưa có gói mod nào để cài.")
                        }
                        val targetBackend = backendExtra ?: AccessBackend.WIRELESS_ADB
                        val outcome = installer.install(pack, backendOverride = targetBackend)
                        Log.i(
                            TAG,
                            "INSTALL_OK tx=${outcome.record.transactionId} pack=${outcome.record.packTitle} backend=${outcome.record.backend} uid=${outcome.record.executorUid} files=${outcome.record.files.size} backedUp=${outcome.backedUpFileCount} created=${outcome.createdFileCount} dest=${outcome.record.destinationLabel}",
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
                    else -> Log.e(TAG, "Unsupported operation=$op. Use STATUS, LIST, INSTALL, VERIFY, or RESTORE.")
                }
            }.onFailure { err ->
                Log.e(TAG, "OPERATION_FAILED op=$op error=${err.message}", err)
            }
            runOnUiThread { finish() }
        }
    }

    private companion object {
        const val TAG = "LunarModAdbInstaller"
    }
}
