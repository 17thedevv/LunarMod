package com.lunarmod.app.feature.fileaccess

import android.app.Activity
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AdbFixtureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = FixtureAction.entries.find { it.name == intent.getStringExtra("operation") }
        if (action == null) {
            Log.e(TAG, "Choose one of ${FixtureAction.entries.joinToString()}")
            finish()
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            runCatching { FileAccessManager(applicationContext).run(FileBackend.ADB, action) }
                .onSuccess { Log.i(TAG, "$action before=${it.before} after=${it.after} details=${it.details}") }
                .onFailure { Log.e(TAG, "$action failed", it) }
            finish()
        }
    }

    private companion object { const val TAG = "LunarModAdbFixture" }
}
