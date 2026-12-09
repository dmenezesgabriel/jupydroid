import unittest

from read_settings_switch import checked_state

# Two rows as SM-X216B's Settings dump shapes them: the row is one checkable node, its title a
# `TextView` inside it, and a second row beneath whose state differs.
DUMP = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="1">
  <node text="" class="android.widget.FrameLayout" checkable="false" checked="false" bounds="[0,0][1920,1200]">
    <node text="" class="android.view.View" checkable="true" checked="true" bounds="[774,496][1920,580]">
      <node text="Wrap code lines" class="android.widget.TextView" checkable="false"
        checked="false" bounds="[798,518][994,558]" />
    </node>
    <node text="" class="android.view.View" checkable="true" checked="false" bounds="[774,580][1920,664]">
      <node text="Autosave documents" class="android.widget.TextView" checkable="false"
        checked="false" bounds="[798,602][1040,642]" />
    </node>
  </node>
</hierarchy>
"""


class ReadSettingsSwitchTest(unittest.TestCase):
    def test_a_checked_row_reads_on(self) -> None:
        self.assertTrue(checked_state(DUMP, "Wrap code lines"))

    def test_an_unchecked_row_reads_off(self) -> None:
        self.assertFalse(checked_state(DUMP, "Autosave documents"))

    def test_a_row_the_screen_does_not_draw_is_a_failure(self) -> None:
        with self.assertRaises(LookupError):
            checked_state(DUMP, "Code completion")

    def test_a_row_holding_no_switch_is_a_failure(self) -> None:
        dump = """<hierarchy><node text="Code completion" bounds="[0,0][10,10]" /></hierarchy>"""

        with self.assertRaises(LookupError):
            checked_state(dump, "Code completion")


if __name__ == "__main__":
    unittest.main()
