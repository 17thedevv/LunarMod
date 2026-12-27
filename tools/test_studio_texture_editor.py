import os
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from PIL import Image

from unity_bundle_checks import sha256
from unity_texture_adapter import RECEIPT, TextureBundle, unsupported, validate_path
from verify_studio_texture_prefab import RESOURCE_PATH, SOURCE_SHA, TARGET, prepare


class TextureEditorTest(unittest.TestCase):
    def test_rejects_profiles_outside_bc1_inline_mip1(self):
        profile = {
            "format": 10, "mipCount": 1, "width": 128, "height": 128,
            "stream": None, "inlineBytes": 8192, "completeImageSize": 8192,
        }
        self.assertIsNone(unsupported(profile))
        variants = [
            ({"stream": {"path": "CAB.resS", "offset": 0, "size": 8192}}, "stream"),
            ({"mipCount": 2}, "mip"),
            ({"format": 4}, "Format"),
            ({"width": 127}, "bội số"),
        ]
        for changes, issue in variants:
            with self.subTest(changes=changes):
                self.assertIn(issue, unsupported(profile | changes))

    def test_overlay_path_requires_canonical_resource_root(self):
        self.assertEqual("1.0.0", validate_path(RESOURCE_PATH))
        for path in ("../file.assetbundle", "Resources/1.0.0/assetbundle/../file.assetbundle",
                     "C:/Resources/1.0.0/assetbundle/file.assetbundle", "Resources/1.0/assetbundle/file.assetbundle"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                validate_path(path)

    def test_public_prefab_round_trip_and_baseline_validation(self):
        sample = os.getenv("LUNARMOD_TEXTURE_TEST_FIXTURE")
        if not sample:
            self.skipTest("Set LUNARMOD_TEXTURE_TEST_FIXTURE to the licensed alienprefab sample")
        public_bundle = TextureBundle(sample, SOURCE_SHA)
        with self.assertRaisesRegex(ValueError, "stream"):
            public_bundle.preview(TARGET)

        with tempfile.TemporaryDirectory() as directory:
            trial = Path(directory) / "trial"
            prepare(Path(sample), trial)
            baseline_file = trial / "preview.assetbundle"
            baseline = TextureBundle(baseline_file)
            pixels = baseline.preview(TARGET)
            self.assertEqual((2048, 2048), pixels.size)
            result = trial / "edited"
            with ZipFile(result / "texture-overlay.zip") as overlay:
                self.assertCountEqual([RESOURCE_PATH, RECEIPT], overlay.namelist())
                self.assertEqual((result / "texture.assetbundle").read_bytes(), overlay.read(RESOURCE_PATH))
            self.assertNotEqual(pixels.tobytes(), TextureBundle(result / "texture.assetbundle").preview(TARGET).tobytes())
            self.assertEqual(baseline.sha, sha256(baseline_file.read_bytes()))
            with self.assertRaisesRegex(ValueError, "SHA-256"):
                TextureBundle(baseline_file, "0" * 64)
            with self.assertRaisesRegex(ValueError, "PathID"):
                baseline.preview(("another CAB", TARGET[1], TARGET[2]))
            invalid = trial / "wrong-size.png"
            Image.new("RGB", (8, 8)).save(invalid)
            with self.assertRaisesRegex(ValueError, "kích thước"):
                baseline.export(TARGET, invalid, trial / "invalid")
            self.assertFalse((trial / "invalid").exists())


if __name__ == "__main__":
    unittest.main()
