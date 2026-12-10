"""What the link2symlink probe records, and what makes a variant pass it.

The probe's device half is `scripts/proot-link-probe.sh`; these tests drive `parse_probe` and
`verdict` from records written by hand, so a malformed record fails here rather than on the
tablet.
"""

from __future__ import annotations

import unittest

from proot_link_probe import LinkRun, ProbeFailed, parse_probe, verdict

NOISE = """\
LN_ENTRIES 4
LN_NOISE 2
CP_AL_RC 1
DIRECT_RC 127
DIRECT_ADDED 127
LINKS_CREATED 999
LINKS_TOTAL 1200
L2S_FILES 1201
L2S_ROOT_FILES 0
NLINK 1
END
"""

SHARED = """\
LN_ENTRIES 2
LN_NOISE 0
CP_AL_RC 0
DIRECT_RC 0
DIRECT_ADDED 0
LINKS_CREATED 1200
LINKS_TOTAL 1200
L2S_FILES 1202
L2S_ROOT_FILES 1202
NLINK 2
END
"""


class ParseProbeTest(unittest.TestCase):
    def test_a_complete_record_is_one_run(self) -> None:
        run = parse_probe(SHARED)

        self.assertEqual(
            LinkRun(
                ln_entries=2,
                ln_noise=0,
                cp_al_rc=0,
                direct_rc=0,
                direct_added=0,
                links_created=1200,
                links_total=1200,
                l2s_files=1202,
                l2s_root_files=1202,
                nlink=2,
            ),
            run,
        )

    def test_a_record_that_stops_before_end_is_refused(self) -> None:
        with self.assertRaisesRegex(ProbeFailed, "END"):
            parse_probe(SHARED.replace("END\n", ""))

    def test_a_missing_reading_is_refused_by_name(self) -> None:
        with self.assertRaisesRegex(ProbeFailed, "CP_AL_RC"):
            parse_probe(SHARED.replace("CP_AL_RC 0\n", ""))

    def test_a_line_this_parser_does_not_know_is_refused(self) -> None:
        with self.assertRaisesRegex(ProbeFailed, "CP_AL_DONE"):
            parse_probe(SHARED.replace("CP_AL_RC 0", "CP_AL_DONE 0"))

    def test_a_negative_reading_is_refused(self) -> None:
        with self.assertRaisesRegex(ProbeFailed, "-1"):
            parse_probe(SHARED.replace("LN_ENTRIES 2", "LN_ENTRIES -1"))

    def test_more_noise_than_entries_is_refused(self) -> None:
        with self.assertRaisesRegex(ProbeFailed, "LN_NOISE"):
            parse_probe(SHARED.replace("LN_NOISE 0", "LN_NOISE 5"))


class VerdictTest(unittest.TestCase):
    def test_sibling_files_beside_a_member_fail_the_run(self) -> None:
        failures = verdict(parse_probe(NOISE))

        self.assertEqual(4, len(failures))
        self.assertTrue(any("listing" in failure for failure in failures))
        self.assertTrue(any("cp -al" in failure for failure in failures))
        self.assertTrue(any("1200" in failure for failure in failures))
        self.assertTrue(any(".l2s" in failure for failure in failures))

    def test_one_shared_directory_with_every_link_made_passes(self) -> None:
        self.assertEqual([], verdict(parse_probe(SHARED)))

    def test_a_backing_file_linked_directly_must_not_start_a_new_group(self) -> None:
        failures = verdict(parse_probe(SHARED.replace("DIRECT_ADDED 0", "DIRECT_ADDED 2")))

        self.assertEqual(1, len(failures))
        self.assertIn("backing file", failures[0])

    def test_a_shared_directory_that_runs_out_of_slots_still_fails(self) -> None:
        failures = verdict(parse_probe(SHARED.replace("LINKS_CREATED 1200", "LINKS_CREATED 999")))

        self.assertEqual(1, len(failures))
        self.assertIn("1200", failures[0])


if __name__ == "__main__":
    unittest.main()
