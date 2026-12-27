"""Edit readable UnityFS bundles with the pinned UnityPy BC1 encoder."""

import io
import json
import re
import tempfile
from importlib.metadata import version
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

from PIL import Image, ImageChops, ImageStat

from resolve_unity_resources import archive_alias
from unity_bundle_checks import describe, external_tables, inventory, member_hashes, read_bundle, sha256


PROFILE = "unityfs-bc1-inline-mip1"
RECEIPT = "lunarmod-texture-edit.json"
MAX_BUNDLE = 64 * 1024 * 1024
MAX_PNG = 32 * 1024 * 1024
MAX_SIDE = 4096
BUILTIN_ASSETS = {"library/unity default resources", "resources/unity_builtin_extra"}
RESOURCE_PATH = re.compile(r"Resources/(\d+\.\d+\.\d+(?:\.\d+)?)/assetbundle/"
                           r"(?:[A-Za-z0-9_-][A-Za-z0-9_.-]*/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*\.assetbundle")


def read_bounded(path, limit):
    with Path(path).open("rb") as source:
        data = source.read(limit + 1)
    if not 0 < len(data) <= limit:
        raise ValueError(f"File is empty or exceeds {limit // (1024 * 1024)} MiB: {Path(path).name}")
    return data


def unsupported(metadata):
    stream = metadata["stream"]
    if stream and (stream["path"] or stream["offset"] or stream["size"]):
        return "Texture dùng stream ngoài (.resS)."
    if metadata["mipCount"] != 1:
        return f"Texture có {metadata['mipCount']} mip. Profile yêu cầu đúng một mip."
    if metadata["format"] != 10:
        return f"Format Unity {metadata['format']} chưa hỗ trợ. Profile yêu cầu DXT1/BC1."
    width, height = metadata["width"], metadata["height"]
    if not (4 <= width <= MAX_SIDE and 4 <= height <= MAX_SIDE and width % 4 == height % 4 == 0):
        return "Chiều rộng và chiều cao phải là bội số của 4, từ 4 đến 4096 px."
    expected = width * height // 2
    if metadata["inlineBytes"] != expected or metadata["completeImageSize"] != expected:
        return "Kích thước dữ liệu BC1 không khớp metadata."
    return None


def catalog_snapshot(objects):
    catalogs = {}
    for identity, reader in objects.items():
        if identity[2] != "AssetBundle":
            continue
        catalog = reader.parse_as_object()
        catalogs[identity] = (
            tuple(catalog.m_Dependencies or ()),
            tuple((name, item.asset.file_id, item.asset.path_id, item.preloadIndex, item.preloadSize)
                  for name, item in catalog.m_Container),
            tuple((ptr.file_id, ptr.path_id) for ptr in catalog.m_PreloadTable),
        )
    return catalogs


def validate_path(resource_path):
    match = RESOURCE_PATH.fullmatch(resource_path)
    if not match or len(resource_path) > 240 or any(part.endswith(".") for part in resource_path.split("/")):
        raise ValueError("Cần đường dẫn Resources/<version>/assetbundle/<tên>.assetbundle hợp lệ.")
    return match.group(1)


def replacement_png(path, width, height):
    data = read_bounded(path, MAX_PNG)
    with Image.open(io.BytesIO(data), formats=["PNG"]) as replacement:
        if replacement.size != (width, height):
            raise ValueError("PNG phải có cùng kích thước với Texture2D gốc.")
        if getattr(replacement, "is_animated", False):
            raise ValueError("Chỉ hỗ trợ PNG một khung hình.")
        rgba = replacement.convert("RGBA")
    if rgba.getchannel("A").getextrema() != (255, 255):
        raise ValueError("PNG có alpha. Profile BC1 hiện yêu cầu ảnh đục hoàn toàn.")
    return rgba, sha256(data)


class TextureBundle:
    def __init__(self, source, expected_sha=None):
        if version("UnityPy") != "1.25.4":
            raise RuntimeError("Cần UnityPy 1.25.4 cho profile này.")
        self.source = Path(source).resolve(strict=True)
        self.data = read_bounded(self.source, MAX_BUNDLE)
        if not self.data.startswith(b"UnityFS\0"):
            raise ValueError("Chỉ hỗ trợ UnityFS đọc được.")
        self.sha = sha256(self.data)
        if expected_sha is not None and self.sha != expected_sha:
            raise ValueError("SHA-256 bundle đã thay đổi kể từ lúc chọn object.")
        self.bundle = read_bundle(self.data)
        self.objects = inventory(self.bundle)
        if not 0 < len(self.objects) <= 100_000:
            raise ValueError("Số lượng object ngoài phạm vi hỗ trợ.")

    def textures(self):
        for identity, reader in self.objects.items():
            if identity[2] == "Texture2D":
                metadata = describe(reader.parse_as_object())
                yield identity, metadata, unsupported(metadata)

    def texture(self, identity):
        reader = self.objects.get(identity)
        if reader is None or identity[2] != "Texture2D":
            raise ValueError("Không có Texture2D khớp SerializedFile và PathID đã chọn.")
        texture = reader.parse_as_object()
        issue = unsupported(describe(texture))
        if issue:
            raise ValueError(issue)
        return texture

    def preview(self, identity):
        return self.texture(identity).image.convert("RGBA")

    def preview_replacement(self, identity, png):
        texture = self.texture(identity)
        return replacement_png(png, texture.m_Width, texture.m_Height)[0]

    def edit(self, identity, png):
        # A session can publish multiple attempts from the original bytes.
        bundle = read_bundle(self.data)
        objects = inventory(bundle)
        texture = self.texture(identity)
        before = describe(texture)
        original_pixels = texture.image.convert("RGBA").tobytes()
        reader = objects[identity]
        metadata = reader.parse_as_dict()
        hashes = {key: sha256(obj.get_raw_data()) for key, obj in objects.items()}
        external = external_tables(bundle)
        catalogs = catalog_snapshot(objects)
        members = member_hashes(bundle)
        rgba, png_sha = replacement_png(png, before["width"], before["height"])

        edited = reader.parse_as_object()
        edited.set_image(rgba, target_format=edited.m_TextureFormat, mipmap_count=1)
        encoded_pixels = edited.image.convert("RGBA")
        expected_pixels = encoded_pixels.tobytes()
        difference = ImageChops.difference(encoded_pixels, rgba)
        if expected_pixels == original_pixels:
            raise ValueError("Không có pixel thay đổi sau khi mã hóa BC1.")
        edited.save()
        output = bundle.save("lz4")
        if len(output) > MAX_BUNDLE:
            raise ValueError("Bundle đầu ra vượt quá 64 MiB.")
        rebuilt = read_bundle(output)
        result = inventory(rebuilt)
        if result.keys() != objects.keys():
            raise RuntimeError("Định danh hoặc kiểu object đã thay đổi sau khi mở lại.")
        changed = [key for key, obj in result.items() if sha256(obj.get_raw_data()) != hashes[key]]
        restored = result[identity].parse_as_object()
        result_metadata = result[identity].parse_as_dict()
        tests = {
            "objectIdentity": True,
            "onlyTargetChanged": changed == [identity],
            "decodedPixels": restored.image.convert("RGBA").tobytes() == expected_pixels,
            "textureMetadata": describe(restored) == before and metadata.keys() == result_metadata.keys()
            and all(metadata[key] == result_metadata[key] for key in metadata if key != "image data"),
            "catalogDependenciesAndPreloads": catalog_snapshot(result) == catalogs,
            "externalReferences": external_tables(rebuilt) == external,
            "otherBundleMembers": member_hashes(rebuilt) == members,
        }
        if not all(tests.values()):
            raise RuntimeError(f"Xác minh bundle thất bại: {', '.join(k for k, ok in tests.items() if not ok)}")

        non_builtin = {path for entries in external.values() for path, _, _ in entries
                       if archive_alias(path) not in external and path.lower() not in BUILTIN_ASSETS}
        declared_bundles = {name for dependencies, _, _ in catalogs.values() for name in dependencies}
        return output, {
            "schemaVersion": 1, "profile": PROFILE, "inputSha256": self.sha, "outputSha256": sha256(output),
            "pngSha256": png_sha, "pixelSha256": sha256(expected_pixels),
            "pngEncodingErrorRgba": {"meanAbsolute": ImageStat.Stat(difference).mean,
                                     "maximumAbsolute": [upper for _, upper in difference.getextrema()]},
            "object": {"serializedFile": identity[0], "pathId": str(identity[1]), "class": identity[2]},
            "texture": before, "objectCount": len(result), "checks": tests,
            "externalDependencies": sorted(non_builtin | declared_bundles),
        }

    def export(self, identity, png, directory, resource_path=None):
        destination = Path(directory).resolve()
        if destination.exists():
            raise FileExistsError(f"Thư mục đầu ra đã tồn tại: {destination}")
        resource_version = validate_path(resource_path) if resource_path is not None else None
        output, receipt = self.edit(identity, png)
        if resource_path and receipt["externalDependencies"]:
            raise ValueError("Overlay thiếu bundle phụ thuộc: " + ", ".join(receipt["externalDependencies"]))
        if resource_path:
            receipt.update(resourcePath=resource_path, resourceVersion=resource_version)
        content = json.dumps(receipt, indent=2, ensure_ascii=False).encode("utf-8") + b"\n"
        with tempfile.TemporaryDirectory(dir=destination.parent) as stage:
            ready = Path(stage) / "export"
            ready.mkdir()
            (ready / "texture.assetbundle").write_bytes(output)
            (ready / RECEIPT).write_bytes(content)
            if resource_path:
                with ZipFile(ready / "texture-overlay.zip", "w", compression=ZIP_DEFLATED) as archive:
                    archive.writestr(RECEIPT, content)
                    archive.writestr(resource_path, output)
            ready.rename(destination)
        return receipt
