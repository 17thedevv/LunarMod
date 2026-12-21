package com.lunarmod.app

import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.resourcekit.ModPackageBuilder
import com.lunarmod.resourcekit.ModPackageInspector
import com.lunarmod.resourcekit.ResourceFormatException
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.StudioCatalogPack
import com.lunarmod.resourcekit.VersionedSkinMapping
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModHubRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun importsStudioBundleAndStagesBothVerifiedPayloads() = runTest {
        val repo = ModHubRepository(temp.newFolder("catalog-vault"), temp.newFolder("catalog-cache"))
        val relative = "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes"
        val dir = temp.newFolder("exports")
        fun build(name: String, payload: String) = ModPackageBuilder.buildVersionedPack(
            dir.toPath().resolve("$name.zip"), name, "1.64.1", mapOf(relative to payload.encodeToByteArray()),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        val mod = build("mod", "changed")
        val original = build("original", "original")
        val catalog = StudioCatalog(listOf(
            StudioCatalogPack("mod", "Mod", "1.64.1", 150, listOf(150), "mod.zip", mod.archiveSha256, mod.archiveBytes),
            StudioCatalogPack("original", "Original", "1.64.1", 150, listOf(150), "original.zip", original.archiveSha256, original.archiveBytes, "mod"),
        )).encode().encodeToByteArray()
        val imported = repo.importStudioCatalog(catalog) { name -> dir.resolve(name).inputStream() }
        assertEquals(2, imported.size)
        val modEntry = imported.single { it.restoreForSha256 == null }
        val originalEntry = imported.single { it.restoreForSha256 == modEntry.sha256 }
        val applied = temp.newFolder("apply").toPath()
        val restored = temp.newFolder("restore").toPath()
        repo.stageVaultPayload(modEntry, applied.toFile())
        repo.stageVaultPayload(originalEntry, restored.toFile())
        assertEquals("changed", Files.readAllBytes(applied.resolve(relative)).decodeToString())
        assertEquals("original", Files.readAllBytes(restored.resolve(relative)).decodeToString())
        val fresh = ModHubRepository(temp.newFolder("bad-vault"), temp.newFolder("bad-cache"))
        val error = runCatching {
            fresh.importStudioCatalog(catalog) { name ->
                dir.resolve(name).readBytes().also { if (name == "original.zip") it[0] = 0 }.inputStream()
            }
        }
        assertTrue(error.isFailure)
        assertTrue(fresh.loadVaultPacks().isEmpty())
    }

    @Test
    fun parsesWrappedCatalogArrayAndSinglePackJsonFormats() {
        val wrapped = """
            {
              "schemaVersion": 1,
              "catalogName": "Kho LunarMod 1.64.1",
              "packs": [
                {
                  "id": "nakroth-15009",
                  "title": "Nakroth Thứ Nguyên Vệ Thần",
                  "heroId": 150,
                  "sourceSkinId": 15000,
                  "targetSkinId": 15009,
                  "resourceVersion": "1.64.1",
                  "downloadUrl": "https://cdn.example.com/packs/nakroth.zip",
                  "sha256": "${"a".repeat(64)}",
                  "sizeBytes": 230126
                }
              ]
            }
        """.trimIndent()
        val feed1 = ModHubRepository.parseRemoteCatalogJson(wrapped)
        assertEquals("Kho LunarMod 1.64.1", feed1.catalogName)
        assertEquals(1, feed1.packs.size)
        assertEquals(150, feed1.packs[0].heroId)
        assertEquals(15009, feed1.packs[0].targetSkinId)

        val single = """
            {
              "id": "tulen-19015",
              "title": "Tulen Chí Tôn Kiếm Tiên",
              "heroId": 190,
              "downloadUrl": "https://cdn.example.com/packs/tulen.zip",
              "sha256": "${"b".repeat(64)}"
            }
        """.trimIndent()
        val feed2 = ModHubRepository.parseRemoteCatalogJson(single)
        assertEquals(1, feed2.packs.size)
        assertEquals("tulen-19015", feed2.packs[0].id)
    }

    @Test
    fun importsPersistsMixesAndDeletesVaultPacks() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault"), temp.newFolder("cache"))

        val zipA = temp.newFile("hero150.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = zipA.toPath(),
            title = "Nakroth Pack",
            resourceVersion = "1.64.1",
            payloads = mapOf(
                "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes" to "asset150".toByteArray(),
            ),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )

        val zipB = temp.newFile("hero190.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = zipB.toPath(),
            title = "Tulen Pack",
            resourceVersion = "1.64.1",
            payloads = mapOf(
                "Resources/1.64.1/AssetRefs/Hero/190_AssetRef.bytes" to "asset190".toByteArray(),
            ),
            skinMappings = listOf(VersionedSkinMapping(190, 19000, 19015)),
        )

        val entryA = repo.importZipToVault("hero150.zip", { zipA.inputStream() })
        val entryB = repo.importZipToVault("hero190.zip", { zipB.inputStream() })

        assertEquals(listOf(150), entryA.heroIds)
        assertEquals(listOf(190), entryB.heroIds)
        assertEquals(2, repo.loadVaultPacks().size)

        // Mix the two distinct-hero packs into one combined Custom Pack
        val mixed = repo.mixVaultPacks(
            packIds = listOf(entryA.id, entryB.id),
            title = "Mix Nakroth + Tulen",
        )
        assertTrue(mixed.entry.isMixedPack)
        assertEquals(2, mixed.mergedPackCount)
        assertEquals(listOf(150, 190), mixed.entry.heroIds)
        assertEquals(3, repo.loadVaultPacks().size)

        val mixedBytes = repo.readVaultPackBytes(mixed.entry.id)
        val verifyFile = temp.newFile("verify-mixed.zip").apply { writeBytes(mixedBytes) }
        val report = ModPackageInspector.inspectZip(verifyFile.toPath())
        assertTrue(report.isSafeToExtract)
        assertTrue(report.entries.any { it.archivePath.endsWith("150_AssetRef.bytes") })
        assertTrue(report.entries.any { it.archivePath.endsWith("190_AssetRef.bytes") })

        val afterDelete = repo.deleteVaultPack(entryA.id)
        assertEquals(2, afterDelete.size)
        assertFalse(afterDelete.any { it.id == entryA.id })
    }

    @Test
    fun rejectsEncryptedZipOnVaultImport() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault-enc"), temp.newFolder("cache-enc"))
        // Craft a minimal ZIP whose general-purpose bit 0 (encrypted) is set in both LFH and CD
        val rawZip = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zos ->
                zos.putNextEntry(ZipEntry("Resources/1.64.1/AssetRefs/Hero/595_AssetRef.bytes"))
                zos.write(byteArrayOf(1, 2, 3, 4))
                zos.closeEntry()
            }
            bos.toByteArray()
        }
        // Set bit 0 in Local File Header flags (offset 6) and Central Directory header flags
        rawZip[6] = (rawZip[6].toInt() or 0x01).toByte()
        for (i in 0 until rawZip.size - 10) {
            if (rawZip[i] == 0x50.toByte() && rawZip[i + 1] == 0x4B.toByte() &&
                rawZip[i + 2] == 0x01.toByte() && rawZip[i + 3] == 0x02.toByte()
            ) {
                rawZip[i + 8] = (rawZip[i + 8].toInt() or 0x01).toByte()
            }
        }

        try {
            repo.importZipToVault("encrypted.zip", { rawZip.inputStream() })
            fail("Expected encrypted ZIP import to fail closed")
        } catch (expected: ResourceFormatException) {
            assertTrue(expected.message.orEmpty().contains("mã hóa"))
        }
        assertTrue(repo.loadVaultPacks().isEmpty())
    }

    @Test
    fun remoteCatalogDownloadEnforcesExactSha256Verification() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault-net"), temp.newFolder("cache-net"))
        val packFile = temp.newFile("remote-pack.zip")
        val built = ModPackageBuilder.buildVersionedPack(
            outputZip = packFile.toPath(),
            title = "Remote Nakroth",
            resourceVersion = "1.64.1",
            payloads = mapOf("Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes" to "remote-payload".toByteArray()),
            skinMappings = listOf(VersionedSkinMapping(150, 15000, 15009)),
        )
        val packBytes = Files.readAllBytes(packFile.toPath())

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val catalogJson = """
            {
              "schemaVersion": 1,
              "catalogName": "Test Loopback Feed",
              "packs": [
                {
                  "id": "good-pack",
                  "title": "Remote Nakroth",
                  "heroId": 150,
                  "sourceSkinId": 15000,
                  "targetSkinId": 15009,
                  "resourceVersion": "1.64.1",
                  "downloadUrl": "http://127.0.0.1:$port/pack.zip",
                  "sha256": "${built.archiveSha256}",
                  "sizeBytes": ${packBytes.size}
                },
                {
                  "id": "tampered-pack",
                  "title": "Tampered Pack",
                  "heroId": 150,
                  "resourceVersion": "1.64.1",
                  "downloadUrl": "http://127.0.0.1:$port/pack.zip",
                  "sha256": "${"0".repeat(64)}",
                  "sizeBytes": ${packBytes.size}
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val running = AtomicBoolean(true)
        val routes = mapOf("/catalog.json" to catalogJson, "/pack.zip" to packBytes)
        val serverThread = thread(isDaemon = true) {
            while (running.get()) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    val path = requestLine.split(' ').getOrNull(1).orEmpty()
                    val body = routes[path]
                    val out = sock.getOutputStream()
                    if (body != null) {
                        val headers = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        out.write(headers.toByteArray(Charsets.US_ASCII))
                        out.write(body)
                    } else {
                        out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    }
                    out.flush()
                }
            }
        }
        try {
            val feed = repo.fetchRemoteFeed("http://127.0.0.1:$port/catalog.json")
            assertEquals("Test Loopback Feed", feed.catalogName)
            assertEquals(2, feed.packs.size)

            // Valid SHA-256 succeeds and persists in Vault
            val imported = repo.downloadRemotePackToVault(feed.packs[0])
            assertEquals(built.archiveSha256, imported.sha256)
            assertEquals("Kho trực tuyến", imported.sourceLabel)
            assertEquals(1, repo.loadVaultPacks().size)

            // Tampered SHA-256 MUST fail closed
            try {
                repo.downloadRemotePackToVault(feed.packs[1])
                fail("Expected SHA-256 mismatch to reject download")
            } catch (expected: ResourceFormatException) {
                assertTrue(expected.message.orEmpty().contains("SHA-256"))
            }
            assertEquals(1, repo.loadVaultPacks().size)
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(1_000)
        }
    }
}
