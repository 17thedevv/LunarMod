package com.lunarmod.storagepoc

import android.app.Activity
import android.os.Bundle
import android.util.Log
import java.io.File

class StoragePocActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = File(filesDir, "controlled-sandbox")
        val resourceDir = File(root, "resources")
        val original = File(resourceDir, "synthetic.txt")
        val replacement = File(resourceDir, "synthetic.new")
        try {
            check(resourceDir.mkdirs() || resourceDir.isDirectory) { "directory creation failed" }
            original.writeText("synthetic-original")
            check(original.readText() == "synthetic-original") { "authorized read failed" }
            replacement.writeText("synthetic-replacement")
            check(replacement.renameTo(original)) { "replacement failed" }
            check(original.readText() == "synthetic-replacement") { "replacement verification failed" }
            Log.i(TAG, "STORAGE_POC_PASS private=${filesDir.absolutePath} directory=true read=true replace=true verify=true permissionsDeclared=none")
        } catch (error: Exception) {
            Log.e(TAG, "STORAGE_POC_FAIL ${error.javaClass.simpleName}: ${error.message}", error)
        }
        finish()
    }

    companion object { private const val TAG = "LunarStoragePoc" }
}
