import unittest
import xml.etree.ElementTree as ET

from trace_nakroth_audio import playback_tree


def sequence(children):
    declared = "".join(f'<field name="ulChildID" value="{value}"/>' for value in children)
    playlist = "".join(f'<object><field name="ulPlayID" value="{value}"/></object>' for value in children)
    return ET.fromstring(f"""
        <object name="CAkRanSeqCntr">
            <object name="Children">{declared}</object>
            <list name="pItems">{playlist}</list>
        </object>
    """)


def sound(plugin, media_id, size):
    return ET.fromstring(f"""
        <object name="CAkSound">
            <object name="AkBankSourceData">
                <field name="ulPluginID" value="{plugin}"/>
                <field name="StreamType" value="0"/>
                <object name="AkMediaInformation">
                    <field name="sourceID" value="{media_id}"/>
                    <field name="uInMemoryMediaSize" value="{size}"/>
                </object>
            </object>
        </object>
    """)


class AudioTraceTest(unittest.TestCase):
    def test_switch_traces_sequence_silence_and_empty_mapping(self):
        switch = ET.fromstring("""
            <object name="CAkSwitchCntr">
              <object name="SwitchCntrInitialValues">
                <field name="eGroupType" value="1"/>
                <field name="ulGroupID" value="100"/>
                <field name="ulDefaultSwitch" value="12"/>
                <object name="Children">
                  <field name="ulChildID" value="2"/>
                  <field name="ulChildID" value="3"/>
                </object>
                <list name="SwitchList">
                  <object><field name="ulSwitchID" value="12"/>
                    <object name="NodeList"><field name="NodeID" value="2"/></object>
                  </object>
                  <object><field name="ulSwitchID" value="13"/>
                    <object name="NodeList"><field name="NodeID" value="3"/></object>
                  </object>
                  <object><field name="ulSwitchID" value="14"/><object name="NodeList"/></object>
                </list>
              </object>
            </object>
        """)
        nodes = {1: switch, 2: sequence([4]), 3: sound(0x00650002, 0, 0), 4: sound(1, 321, 12)}
        indexed = {node["objectId"]: node for node in playback_tree(1, nodes, {321: 12})}
        self.assertEqual(indexed[1]["mappings"][-1], {"valueId": 14, "children": []})
        self.assertEqual(indexed[3]["status"], "GENERATED_SILENCE")
        self.assertEqual(indexed[4]["status"], "EMBEDDED_MEDIA_VERIFIED")

    def test_preserves_missing_cycle_and_size_mismatch(self):
        objects = {1: sequence([1, 2, 3]), 3: sound(1, 321, 12)}
        indexed = {node["objectId"]: node["status"] for node in playback_tree(1, objects, {321: 11})}
        self.assertEqual(indexed, {1: "CYCLE", 2: "ABSENT_IN_BANK", 3: "MEDIA_UNVERIFIED"})


if __name__ == "__main__":
    unittest.main()
