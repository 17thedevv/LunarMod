package com.lunarmod.studio

import android.app.Application
import java.io.File

class StudioApplication : Application() {
    val repository: ModStudioRepository by lazy {
        ModStudioRepository(
            studioRoot = File(filesDir, "lunarmod-studio"),
            cacheRoot = File(cacheDir, "lunarmod-studio-cache"),
        )
    }
}
