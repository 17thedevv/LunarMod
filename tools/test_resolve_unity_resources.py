from types import SimpleNamespace
import unittest

from resolve_unity_resources import SerializedSource, UnityResourceResolver, studio_catalog


def pointer(file_id, path_id):
    return {"m_FileID": file_id, "m_PathID": path_id}


def parsed(kind, data):
    return SimpleNamespace(type=SimpleNamespace(name=kind), parse_as_dict=lambda: data)


class UnityObjectTest(unittest.TestCase):
    def test_tracks_controller_clip_and_preload_across_exact_serialized_files(self):
        resolver = UnityResourceResolver()
        base_path = "Resources/1.0.0/assetbundle/root"
        other_path = "Resources/1.0.0/assetbundle/dependency"
        source = SerializedSource(base_path, "CAB-root", {
            12: parsed("GameObject", {"m_Component": [pointer(0, 13)]}),
            13: parsed("Animator", {"m_Controller": pointer(1, 17), "m_GameObject": pointer(0, 12)}),
        }, ["archive:/CAB-anims/CAB-anims"])
        other = SerializedSource(other_path, "CAB-anims", {
            17: parsed("AnimatorController", {"m_AnimationClips": [pointer(0, 18)]}),
            18: parsed("AnimationClip", {"m_Name": "fixture-motion"}),
        }, [])
        for item in (source, other):
            resolver.sources[item.bundle, item.name] = item
            resolver.by_name[item.name].append(item)
            resolver.inputs[item.bundle] = {"sha256": "a" * 64}
        root = SimpleNamespace(file_id=0, path_id=12)
        entry = SimpleNamespace(asset=root, preloadIndex=0, preloadSize=1)
        catalog = SimpleNamespace(m_PreloadTable=[SimpleNamespace(file_id=1, path_id=17)], m_Dependencies=[])
        resolver.addresses["assets/demo.prefab"].append((source, catalog, entry))
        trace = resolver.trace("assets/demo.prefab")
        self.assertTrue(trace["complete"])
        self.assertEqual(trace["rootObject"], (base_path, "CAB-root", 12))
        self.assertTrue(any(edge["field"] == "m_PreloadTable[0]" and edge["to"] == (other_path, "CAB-anims", 17)
                            for edge in trace["edges"]))
        self.assertTrue(any(node["type"] == "AnimationClip" for node in trace["nodes"]))
        report = {"graph": trace, "inputs": resolver.inputs, "unityPyVersion": "test"}
        bindings = studio_catalog(report, "1.0.0")["bindings"]
        self.assertEqual(len(bindings), 4)
        self.assertTrue(all(row["dependenciesComplete"] for row in bindings))

        self.assertFalse(resolver.trace("Assets/demo.prefab")["complete"])
        resolver.by_name[other.name].append(other)
        self.assertFalse(resolver.trace("assets/demo.prefab")["complete"])
        self.assertEqual(resolver.resolve_pointer(source, 1, 17), ("AMBIGUOUS_EXTERNAL", None))
        del resolver.by_name[other.name]
        self.assertEqual(resolver.resolve_pointer(source, 1, 17), ("EXTERNAL_NOT_SUPPLIED", None))
        self.assertEqual(resolver.resolve_pointer(source, 0, 19), ("DANGLING_PATH_ID", None))


if __name__ == "__main__":
    unittest.main()
