package com.lunarmod.studio

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.ModResourceCategory
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.CheckedInputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal const val TEXTURE_RECEIPT_NAME = "lunarmod-texture-edit.json"
internal const val MAX_TEXTURE_BUNDLE = 64L * 1024 * 1024
private const val RECEIPT_LIMIT = 64L * 1024
private val hashPattern = Regex("[a-f0-9]{64}")
private val editChecks = setOf(
    "objectIdentity", "onlyTargetChanged", "decodedPixels", "textureMetadata",
    "catalogDependenciesAndPreloads", "externalReferences", "otherBundleMembers",
)

internal data class TextureEditReceipt(
    val baselineSha256: String,
    val outputSha256: String,
    val resourcePath: String,
    val resourceVersion: String,
    val objectName: String,
    val pathId: Long,
    val payload: ZipEntry,
)

internal fun readTextureEditReceipt(archive: ZipFile): TextureEditReceipt {
    val entries = archive.entries().toList()
    require(entries.size == 2 && entries.none { it.isDirectory }) { "ZIP Texture2D phải có đúng một bundle và một hồ sơ." }
    val header = requireNotNull(archive.getEntry(TEXTURE_RECEIPT_NAME)) { "Thiếu hồ sơ Texture2D của LunarMod." }
    require(header.size in 1..RECEIPT_LIMIT) { "Hồ sơ Texture2D quá lớn hoặc rỗng." }
    val content = ByteArrayOutputStream()
    val crc = CRC32()
    val size = CheckedInputStream(archive.getInputStream(header), crc).use {
        VerifiedModPayload.copyBounded(it, content, header.size)
    }
    require(size == header.size && crc.value == header.crc) { "Hồ sơ Texture2D không khớp kích thước hoặc CRC của ZIP." }
    val json = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(content.toByteArray())).toString()
    JsonReader(StringReader(json)).use { reader ->
        reader.strictness = Strictness.STRICT
        checkUniqueKeys(reader)
        require(reader.peek() == JsonToken.END_DOCUMENT) { "Hồ sơ Texture2D có dữ liệu thừa." }
    }
    val receipt = JsonParser.parseString(json).asJsonObject
    require(receipt.get("schemaVersion")?.toString() == "1" &&
        receipt.requiredString("profile") == "unityfs-bc1-inline-mip1") {
        "Profile Texture2D chưa hỗ trợ."
    }
    val resourcePath = receipt.requiredString("resourcePath")
    val resourceVersion = receipt.requiredString("resourceVersion")
    require(resourcePath.length <= 240 && resourcePath.startsWith("Resources/$resourceVersion/assetbundle/") &&
        ModPackagePaths.classifyPath(resourcePath) == ModResourceCategory.ASSET_BUNDLE &&
        resourcePath.endsWith(".assetbundle") &&
        VerifiedModPayload.resourcePath(resourcePath, resourceVersion, "2019.V2", overlay = true) == resourcePath) {
        "Đường dẫn đích của bundle không hợp lệ."
    }
    val payload = entries.singleOrNull { it.name == resourcePath }
    require(payload != null && payload.size in 1..MAX_TEXTURE_BUNDLE) { "Bundle trong ZIP không đúng đường dẫn hoặc kích thước." }
    val checks = receipt.getAsJsonObject("checks")
    require(checks != null && checks.keySet() == editChecks && checks.entrySet().all { it.value.toString() == "true" } &&
        receipt.getAsJsonArray("externalDependencies")?.isEmpty == true) {
        "Hồ sơ Texture2D thiếu đối chiếu hoặc còn bundle phụ thuộc ngoài."
    }
    val original = receipt.requiredString("inputSha256")
    val output = receipt.requiredString("outputSha256")
    require(original.matches(hashPattern) && output.matches(hashPattern) && original != output) {
        "SHA-256 bundle hoặc bản gốc không hợp lệ."
    }
    require(listOf("pngSha256", "pixelSha256").all { receipt.requiredString(it).matches(hashPattern) } &&
        receipt.intField("objectCount") in 1..100_000) { "Hồ sơ thiếu hash ảnh hoặc số lượng object hợp lệ." }
    val identity = receipt.getAsJsonObject("object")
    require(identity != null && identity.requiredString("class") == "Texture2D" &&
        identity.requiredString("serializedFile").length in 1..256) { "Hồ sơ thiếu định danh Texture2D." }
    val pathId = requireNotNull(identity.requiredString("pathId").toLongOrNull()) { "PathID không hợp lệ." }
    val texture = receipt.getAsJsonObject("texture")
    require(texture != null && texture.intField("format") == 10 && texture.intField("mipCount") == 1) {
        "Hồ sơ phải mô tả Texture2D BC1 một mip."
    }
    val width = texture.intField("width")
    val height = texture.intField("height")
    require(width in 4..4096 && height in 4..4096 && width % 4 == 0 && height % 4 == 0) {
        "Kích thước Texture2D ngoài profile BC1."
    }
    val expectedBytes = width * height / 2
    require(texture.intField("inlineBytes") == expectedBytes && texture.intField("completeImageSize") == expectedBytes) {
        "Số byte BC1 trong hồ sơ không khớp kích thước ảnh."
    }
    val stream = texture.get("stream")
    require(stream != null && (stream.isJsonNull || stream.isJsonObject && stream.asJsonObject.let {
        it.requiredString("path").isEmpty() && it.get("offset")?.toString() == "0" && it.get("size")?.toString() == "0"
    })) { "Hồ sơ thiếu thông tin stream hoặc mô tả stream ngoài." }
    return TextureEditReceipt(original, output, resourcePath, resourceVersion, texture.requiredString("name"), pathId, payload)
}

private fun checkUniqueKeys(reader: JsonReader) {
    when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            reader.beginObject()
            val keys = HashSet<String>()
            while (reader.hasNext()) {
                require(keys.add(reader.nextName())) { "Hồ sơ Texture2D có trường trùng lặp." }
                checkUniqueKeys(reader)
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> {
            reader.beginArray()
            while (reader.hasNext()) checkUniqueKeys(reader)
            reader.endArray()
        }
        else -> reader.skipValue()
    }
}

private fun JsonObject.intField(name: String): Int = requireNotNull(get(name)?.toString()?.toIntOrNull()) {
    "Hồ sơ Texture2D thiếu số nguyên $name."
}

private fun JsonObject.requiredString(name: String): String {
    val value = get(name)
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) { "Hồ sơ Texture2D thiếu $name." }
    return value.asString
}
