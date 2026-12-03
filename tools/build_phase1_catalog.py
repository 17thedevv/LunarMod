"""Build LunarMod's original local catalog. Requires Pillow."""
import hashlib
import io
import json
import math
import random
import zipfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[1] / "app/src/main/assets"
LICENSE = {"spdxId": "CC0-1.0", "termsUri": "https://creativecommons.org/publicdomain/zero/1.0/"}
PROVENANCE = {
    "creator": "LunarMod", "owner": "LunarMod",
    "sourceUri": "https://github.com/17thedevv/LunarMod",
    "authorizationRef": "lunarmod-original-phase-1",
}
CATEGORIES = [("orbit", "Quỹ đạo"), ("terrain", "Địa hình"), ("signal", "Tín hiệu")]
ITEMS = [
    ("violet-orbit", "Quỹ đạo Tím", "orbit", "Một vành sáng tím bao quanh mặt trăng tối.", (153, 122, 255), True),
    ("jade-ridge", "Sườn Ngọc", "terrain", "Các lớp núi xanh ngọc chìm trong màn đêm.", (74, 209, 164), True),
    ("ember-signal", "Tín hiệu Hổ Phách", "signal", "Các đường sóng màu hổ phách đi qua vùng tối.", (249, 157, 89), True),
    ("blue-eclipse", "Nhật thực Lam", "orbit", "Vệt sáng lam lộ ra quanh đường chân trời.", (85, 168, 255), False),
    ("salt-dunes", "Đồi Muối", "terrain", "Đường đồi sáng bạc nối nhau dưới bầu trời tím.", (199, 192, 254), False),
    ("rose-pulse", "Nhịp Hồng", "signal", "Xung sáng màu hồng lan trên những lớp sóng mảnh.", (245, 106, 174), False),
    ("copper-moon", "Trăng Đồng", "orbit", "Ánh đồng ấm làm nổi đường viền của một vệ tinh.", (234, 136, 105), False),
    ("indigo-basin", "Lòng Chảo Chàm", "terrain", "Các đỉnh núi chàm bao quanh một thung lũng sâu.", (109, 127, 246), False),
    ("silver-wave", "Sóng Bạc", "signal", "Các dải sáng bạc cắt qua nền xanh đen.", (170, 220, 245), False),
    ("mint-transit", "Vệt Sao Bạc Hà", "orbit", "Quỹ đạo xanh nhạt cắt qua một trường sao thưa.", (125, 234, 194), False),
    ("crimson-ravine", "Khe Đỏ", "terrain", "Các sườn núi đỏ trầm xếp tầng về phía xa.", (238, 100, 115), False),
    ("lilac-echo", "Vọng Tử Đinh Hương", "signal", "Các đường cong tím nhạt lặp lại như tiếng vọng.", (188, 127, 240), False),
]


def artwork(category, accent, seed):
    width, height = 640, 420
    rng = random.Random(seed)
    cx, cy = 381 + rng.randint(-38, 38), 174 + rng.randint(-27, 27)
    canvas = Image.new("RGB", (width, height))
    canvas.putdata([
        tuple(int(base + tint * 0.38 * math.exp(-(((x-cx)/310)**2 + ((y-cy)/185)**2) * 2))
              for base, tint in zip((9, 12, 23), accent))
        for y in range(height) for x in range(width)
    ])
    glow = Image.new("RGBA", canvas.size)
    draw = ImageDraw.Draw(glow)
    draw.ellipse((cx-103, cy-103, cx+103, cy+103), fill=(*accent, 104))
    canvas = Image.alpha_composite(canvas.convert("RGBA"), glow.filter(ImageFilter.GaussianBlur(54)))
    draw = ImageDraw.Draw(canvas, "RGBA")
    for _ in range(165):
        x, y = rng.randrange(width), rng.randrange(height)
        draw.point((x, y), fill=(235, 239, 255, rng.randrange(65, 207)))
    if category == "orbit":
        radius = 87 + rng.randrange(11)
        for offset in range(6, 0, -1):
            draw.ellipse((cx-radius-offset, cy-radius-offset, cx+radius+offset, cy+radius+offset),
                         outline=(*accent, 105 + offset * 14))
        draw.ellipse((cx-radius, cy-radius, cx+radius, cy+radius), fill=(16, 18, 38), outline=(*accent, 255), width=2)
        for y in range(cy-radius+2, cy+radius-1, 4):
            span = int(math.sqrt(radius**2 - (cy-y)**2))
            draw.line((cx-span+2, y, cx+span-2, y), fill=(*accent, 255), width=1)
        for ring in range(3):
            points = []
            for angle in range(210 + ring * 12, 511 - ring * 12, 2):
                a = math.radians(angle)
                dx, dy = (178 + ring*19)*math.cos(a), (38 + ring*9)*math.sin(a)
                points.append((cx+dx*0.93+dy*0.36, cy-dx*0.36+dy*0.93))
            draw.line(points, fill=(*accent, 255), width=1 if ring else 2)
    elif category == "terrain":
        draw.ellipse((cx-43, cy-69, cx+43, cy+17), outline=(*accent, 255), width=2)
        for layer in range(6):
            y = 187 + layer*27
            points = [(x, y + rng.randrange(-36, 42)) for x in range(-16, width+40, 31)]
            edge = tuple(int(c*(0.54+layer*0.08)) for c in accent)
            draw.polygon(points + [(width+40, height), (-16, height)], fill=(12+layer*4, 22+layer*4, 32+layer*5))
            draw.line(points, fill=edge, width=2)
    else:
        for band in range(34):
            points = [(x, 104 + band * 6 + math.sin(x/59 + band/9) * 31
                       + math.sin(x/115 + band/7 + seed) * 44) for x in range(0, width, 4)]
            color = tuple(int(c * (0.45 + 0.55 * math.sin(math.pi * band / 34))) for c in accent)
            draw.line(points, fill=color, width=1 if band % 5 else 2)
    return canvas.convert("RGB")


def encode(image):
    stream = io.BytesIO()
    image.save(stream, format="WEBP", quality=82, method=6)
    return stream.getvalue()


def write_package(item_id, image):
    relative = "resources/preview.webp"
    manifest = {
        "packageId": item_id, "schemaVersion": 1, "packageVersion": "1.0.0",
        "targetId": "lunarmod-preview", "compatibleTargetVersions": ["1.0.0"],
        "minimumAndroidApi": 26,
        "resources": [{"id": "preview", "path": relative, "type": "TEXTURE",
                       "sizeBytes": len(image), "sha256": hashlib.sha256(image).hexdigest(),
                       "dependencies": []}],
        "provenance": PROVENANCE, "license": LICENSE,
    }
    reference = f"packages/{item_id}.lmpkg"
    with zipfile.ZipFile(ROOT / reference, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for name, data in [("manifest.json", json.dumps(manifest, separators=(",", ":"))), (relative, image)]:
            entry = zipfile.ZipInfo(name)
            archive.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)
    return reference, (ROOT / reference).stat().st_size


def main():
    for name in ("art", "packages"):
        (ROOT / name).mkdir(parents=True, exist_ok=True)
    (ROOT / "art/baseline.webp").write_bytes(encode(artwork("orbit", (76, 86, 125), 71)))
    catalog = []
    for index, (item_id, name, category, summary, accent, installable) in enumerate(ITEMS):
        image = encode(artwork(category, accent, 731 + index * 13))
        art = f"art/{item_id}.webp"
        (ROOT / art).write_bytes(image)
        entry = dict(id=item_id, name=name, categoryId=category, description=summary, previewReference=art,
                     license="CC0-1.0", provenance="LunarMod", featured=index < 3)
        if installable:
            ref, size = write_package(item_id, image)
            entry.update(packageReference=ref, packageSize=size, packageVersion="1.0.0")
        catalog.append(entry)
    (ROOT / "catalog.json").write_text(json.dumps(
        {"categories": [{"id": key, "name": name} for key, name in CATEGORIES], "items": catalog},
        ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
