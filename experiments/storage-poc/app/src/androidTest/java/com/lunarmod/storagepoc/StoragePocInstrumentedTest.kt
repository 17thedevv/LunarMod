package com.lunarmod.storagepoc

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoragePocInstrumentedTest {
    @Test fun appCanReadWriteCreateAndReplaceWithinItsOwnSandbox() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "instrumented-controlled-sandbox")
        val resources = File(root, "resources")
        assertTrue(resources.mkdirs() || resources.isDirectory)
        val target = File(resources, "synthetic.txt")
        target.writeText("first")
        assertEquals("first", target.readText())
        val replacement = File(resources, "replacement.tmp")
        replacement.writeText("second")
        assertTrue(replacement.renameTo(target))
        assertEquals("second", target.readText())
    }
}
