"""The Chat read-back checks, driven against uiautomator dumps of the two answer layouts.

An agent answers the count to 40 either one number per line or on one flowed line, and the panel
must be read the same way for both. `scripts/ai-chat-demo-driver.sh` stopped at
`require_panel_followed_count` because the check assumed the first layout; the same assumption sat
behind the relaunch's `require_question_drawn_as_users`. Each test runs the real shell function with
`dump_chat_hierarchy` reading a fixture instead of a device.
"""

import shlex
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

from PIL import Image, ImageDraw

SCRIPTS = Path(__file__).resolve().parent
CHAT_READS = SCRIPTS / "chat-reads.sh"
TESTDATA = SCRIPTS / "testdata" / "chat-panel"
BASH = shutil.which("bash") or "/bin/bash"
QUESTION = "Count from 1 to 40"
ANSWER_START = "1\n2"


def run_read(function: str, hierarchy: Path, *arguments: str) -> subprocess.CompletedProcess[str]:
    """Run one read against `hierarchy`, with a frame whose question row and answer row differ."""
    with tempfile.TemporaryDirectory() as evidence:
        evidence_path = Path(evidence)
        frame = Image.new("RGB", (100, 100), "red")
        ImageDraw.Draw(frame).rectangle((0, 50, 99, 99), fill="blue")
        frame.save(evidence_path / "frame.png")
        call = " ".join([function, shlex.quote(str(evidence_path))] + [shlex.quote(a) for a in arguments])
        script = evidence_path / "read.sh"
        script.write_text(
            "\n".join(
                (
                    "set -euo pipefail",
                    f"source {shlex.quote(str(CHAT_READS))}",
                    f'dump_chat_hierarchy() {{ cp {shlex.quote(str(hierarchy))} "$1/hierarchy.xml"; }}',
                    call,
                )
            )
        )
        return subprocess.run(  # noqa: S603 - a literal argv, no shell, and the script is this test's own
            [BASH, str(script)], capture_output=True, text=True, check=False
        )


class PanelFollowedCountTest(unittest.TestCase):
    def test_reads_an_answer_flowed_on_one_line(self):
        result = run_read("require_panel_followed_count", TESTDATA / "hierarchy-flowed-answer.xml")

        self.assertEqual(0, result.returncode, result.stderr)

    def test_reads_an_answer_one_number_per_line(self):
        result = run_read("require_panel_followed_count", TESTDATA / "hierarchy-line-broken-answer.xml")

        self.assertEqual(0, result.returncode, result.stderr)

    def test_accepts_a_short_answer_beside_its_question(self):
        result = run_read("require_panel_followed_count", TESTDATA / "hierarchy-question-and-flowed-answer.xml")

        self.assertEqual(0, result.returncode, result.stderr)

    def test_refuses_a_panel_with_no_answer_node(self):
        result = run_read("require_panel_followed_count", TESTDATA / "hierarchy-no-answer.xml")

        self.assertEqual(1, result.returncode)
        self.assertIn("the answer has no node on screen", result.stderr)


class QuestionDrawnAsUsersTest(unittest.TestCase):
    def test_reads_a_flowed_answer_against_a_line_broken_start(self):
        result = run_read(
            "require_question_drawn_as_users",
            TESTDATA / "hierarchy-question-and-flowed-answer.xml",
            "frame.png",
            QUESTION,
            ANSWER_START,
        )

        self.assertEqual(0, result.returncode, result.stderr)

    def test_reads_a_line_broken_answer_against_a_flowed_start(self):
        result = run_read(
            "require_question_drawn_as_users",
            TESTDATA / "hierarchy-question-and-line-broken-answer.xml",
            "frame.png",
            QUESTION,
            "1 2",
        )

        self.assertEqual(0, result.returncode, result.stderr)
