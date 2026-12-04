import copy
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path
import lab


class AssetLabTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.recipe = lab.create_fixtures(self.root)

    def test_package_integrity_and_metadata(self):
        package, report = lab.build(self.root, self.recipe)
        with zipfile.ZipFile(io.BytesIO(package)) as archive:
            manifest = json.loads(archive.read("manifest.json"))
            for resource in manifest["resources"]:
                body = archive.read(resource["path"])
                self.assertEqual(resource["sha256"], lab.digest(body))
                self.assertEqual(resource["sizeBytes"], len(body))
        self.assertEqual(5, report["resourceCount"])
        self.assertEqual("SYNTHETIC_ONLY", report["scope"])
        self.assertEqual("WAV-PCM", report["metadata"][3]["format"])

    def test_reproducible_package(self):
        self.assertEqual(lab.build(self.root,self.recipe)[0],lab.build(self.root,self.recipe)[0])

    def test_malformed_and_unknown_formats(self):
        for content in [b"not a model", b"v 0 0 0\nf 1 2 3\n"]:
            (self.root/"resources/triangle.obj").write_bytes(content)
            with self.assertRaises(ValueError): lab.build(self.root,self.recipe)

    def test_unsafe_paths_and_case_collision(self):
        for path in ["../escape", "resources/../../escape", "C:/game", "resources\\evil", "resources//bad"]:
            recipe=copy.deepcopy(self.recipe);recipe["resources"][0]["path"]=path
            with self.assertRaises(ValueError): lab.build(self.root,recipe)
        recipe=copy.deepcopy(self.recipe);duplicate=copy.deepcopy(recipe["resources"][0]);duplicate.update(id="another",path="resources/TRIANGLE.obj");recipe["resources"].append(duplicate)
        with self.assertRaises(ValueError): lab.build(self.root,recipe)

    def test_missing_and_cyclic_dependencies(self):
        for dependencies in [["unknown"],["triangle"]]:
            recipe=copy.deepcopy(self.recipe);recipe["resources"][0]["dependencies"]=dependencies
            with self.assertRaises(ValueError): lab.build(self.root,recipe)

    def test_metadata_must_match_declared_graph(self):
        recipe=copy.deepcopy(self.recipe);recipe["resources"][2]["dependencies"]=[]
        with self.assertRaises(ValueError): lab.build(self.root,recipe)

    def test_license_provenance_and_target_required(self):
        for key,value in [("license",{}),("provenance",{}),("targetId","unknown"),("syntheticOnly",False)]:
            recipe=copy.deepcopy(self.recipe);recipe[key]=value
            with self.assertRaises(ValueError): lab.build(self.root,recipe)

    def test_duplicate_id_and_unknown_type(self):
        for key,value in [("id","checker"),("type","SCRIPT")]:
            recipe=copy.deepcopy(self.recipe);recipe["resources"][0][key]=value
            with self.assertRaises(ValueError): lab.build(self.root,recipe)

    def test_resource_limits(self):
        (self.root/"resources/triangle.obj").write_bytes(b"x"*(lab.MAX_FILE_BYTES+1))
        with self.assertRaises(ValueError): lab.build(self.root,self.recipe)
        recipe=copy.deepcopy(self.recipe);recipe["resources"]*=lab.MAX_FILES
        with self.assertRaises(ValueError): lab.build(self.root,recipe)

    def test_missing_input(self):
        (self.root/"resources/triangle.obj").unlink()
        with self.assertRaises(FileNotFoundError): lab.build(self.root,self.recipe)


if __name__ == "__main__": unittest.main(verbosity=2)
