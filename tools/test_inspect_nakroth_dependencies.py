import struct
import unittest

from inspect_nakroth_dependencies import bank_index, event_actions, short_id


def section(tag, data):
    return tag + struct.pack("<I", len(data)) + data


def hirc(kind, object_id, data):
    return struct.pack("<BII", kind, len(data) + 4, object_id) + data


class WwiseBankIndexTest(unittest.TestCase):
    def test_event_follows_only_its_referenced_local_objects(self):
        name = "PLAY_BGM01"
        self.assertEqual(short_id(name), 264032621)
        archive = b"".join([
            section(b"BKHD", struct.pack("<II", 135, 10)),
            section(b"DIDX", struct.pack("<III", 73, 0, 8)),
            section(b"DATA", bytes(8)),
            section(b"HIRC", struct.pack("<I", 3) +
                    hirc(4, short_id(name), struct.pack("<BII", 2, 14, 15)) +
                    hirc(3, 14, struct.pack("<HIB", 0x0403, 20, 0)) +
                    hirc(2, 20, struct.pack("<IBIIB", 1, 0, 73, 8, 0))),
        ])
        result = bank_index(archive, [name, "NO_SUCH_EVENT"])
        event, = result["matchedEvents"]
        direct, missing = event["actions"]
        self.assertEqual(direct["mediaId"], 73)
        self.assertTrue(direct["embeddedIndexMatch"])
        self.assertFalse(missing["actionPresent"])
        self.assertNotIn("mediaId", missing)

    def test_rejects_truncated_action_list(self):
        with self.assertRaises(ValueError):
            event_actions(b"\x02" + struct.pack("<I", 14))

    def test_rejects_embedded_media_outside_data_chunk(self):
        archive = b"".join([
            section(b"BKHD", struct.pack("<II", 135, 10)),
            section(b"DIDX", struct.pack("<III", 73, 4, 8)),
            section(b"DATA", bytes(8)),
            section(b"HIRC", struct.pack("<I", 0)),
        ])
        with self.assertRaisesRegex(ValueError, "media index"):
            bank_index(archive, [])


if __name__ == "__main__":
    unittest.main()
