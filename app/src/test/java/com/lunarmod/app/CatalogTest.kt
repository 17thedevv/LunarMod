package com.lunarmod.app

import com.lunarmod.app.data.CatalogRepository
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val assets = File("src/main/assets")
    private val repository = CatalogRepository { File(assets, "catalog.json").reader() }

    @Test fun loadsEntireBundledCatalogAndReferences() = runTest {
        val catalog = repository.load()
        assertEquals(12, catalog.items.size)
        assertEquals(3, catalog.categories.size)
        assertEquals(3, catalog.items.count { it.installable })
        for (resource in catalog.items) {
            assertTrue(File(assets, resource.previewReference).isFile)
            assertEquals("CC0-1.0", resource.license)
            resource.packageReference?.let { assertEquals(resource.packageSize, File(assets, it).length()) }
        }
    }

    @Test fun searchIgnoresVietnameseAccentsAndCase() = runTest {
        assertEquals(listOf("jade-ridge"), repository.load().filter("  SUON NGOC  ", null).map { it.id })
    }

    @Test fun categoryAndSearchCombineAndReturnEmptyWhenDifferent() = runTest {
        val catalog = repository.load()
        assertEquals(4, catalog.filter("", "orbit").size)
        assertTrue(catalog.filter("suon ngoc", "orbit").isEmpty())
        assertEquals("jade-ridge", catalog.filter("suon ngoc", "terrain").single().id)
    }

    @Test fun repositorySurfacesReadFailure() = runTest {
        val broken = CatalogRepository { error("Unreadable catalog") }
        assertTrue(runCatching { broken.load() }.isFailure)
    }
}
