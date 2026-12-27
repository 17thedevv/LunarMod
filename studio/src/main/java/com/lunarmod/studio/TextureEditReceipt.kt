package com.lunarmod.studio

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.ModResourceCategory
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.ByteArrayOutputStream
import java.io.StringReader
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
)

internal fun readTextureEditReceipt(archive: ZipFile): TextureEditReceipt {
    val entries = archive.entries().toList()
    require(entries.size == 2 && entries.none { it.isDirectory }) { "ZIP Texture2D phải có đúng một bundle và một hồ sơ." }
    val header = requireNotNull(archive.getEntry(TEXTURE_RECEIPT_NAME)) { "Thiếu hồ sơ Texture2D của LunarMod." }
    require(header.size in 1..RECEIPT_LIMIT) { "Hồ sơ Texture2D quá lớn hoặc rỗng." }
    val content = ByteArrayOutputStream()
    archive.getInputStream(header).use { VerifiedModPayload.copyBounded(it, content, RECEIPT_LIMIT) }
    val receipt = JsonReader(StringReader(content.toString(Charsets.UTF_8.name()))).use { reader ->
        reader.strictness = Strictness.STRICT
        JsonParser.parseReader(reader).asJsonObject.also {
            require(reader.peek() == com.google.gson.stream.JsonToken.END_DOCUMENT) { "Hồ sơ Texture2D có dữ liệu thừa." }
        }
    }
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
    val identity = receipt.getAsJsonObject("object")
    require(identity != null && identity.requiredString("class") == "Texture2D" &&
        identity.requiredString("serializedFile").length in 1..256) { "Hồ sơ thiếu định danh Texture2D." }
    val pathId = requireNotNull(identity.requiredString("pathId").toLongOrNull()) { "PathID không hợp lệ." }
    val texture = receipt.getAsJsonObject("texture")
    require(texture?.get("format")?.toString() == "10" && texture.get("mipCount")?.toString() == "1") {
        "Hồ sơ phải mô tả Texture2D BC1 một mip."
    }
    val stream = texture.get("stream")
    require(stream == null || stream.isJsonNull || stream.isJsonObject && stream.asJsonObject.let {
        it.requiredString("path").isEmpty() && it.get("offset")?.toString() == "0" && it.get("size")?.toString() == "0"
    }) { "Profile Texture2D không hỗ trợ stream ngoài." }
    return TextureEditReceipt(original, output, resourcePath, resourceVersion, texture.requiredString("name"), pathId)
}

private fun JsonObject.requiredString(name: String): String {
    val value = get(name)
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) { "Hồ sơ Texture2D thiếu $name." }
    return value.asString
}
