#!/usr/bin/env python3
"""What `read_boot_order` must say about which side of the socket a server's persona-manager load is on."""

from __future__ import annotations

import unittest

from read_boot_order import exit_code, order_in, report

# The server's own lines, in the format `jupyter_server` writes: threadtime, level, logger, message.
# Here the persona manager registers before the socket serves anything, which is a start that pays
# its import before the bind.
BEFORE_THE_ANSWER = """\
[I 2026-12-11 02:17:26.921 ServerApp] Extension package jupyter_ai_persona_manager took 0.8728s to import
[I 2026-12-11 02:17:27.352 PersonaManagerExtension] Registered jupyter_ai_persona_manager server extension
[I 2026-12-11 02:17:27.352 PersonaManagerExtension] Initialized Persona Manager server extension in 4 ms.
[D 2026-12-11 02:17:31.349 ServerApp] 200 GET /api/status (06691e7e@127.0.0.1) 6.10ms
"""

# The same extension, registered after the first request was answered: the load is behind the socket.
BEHIND_THE_SOCKET = """\
[D 2026-12-11 02:17:26.900 ServerApp] Extension package jupyter_ai_persona_manager took 0.0123s to import
[D 2026-12-11 02:17:26.950 ServerApp] 200 GET /api/status (06691e7e@127.0.0.1) 1.40ms
[I 2026-12-11 02:17:27.600 PersonaManagerExtension] Registered jupyter_ai_persona_manager server extension
"""


class ReadBootOrderTest(unittest.TestCase):
    def test_a_registration_before_the_first_answer_is_a_load_on_the_boot_path(self) -> None:
        order = order_in(BEFORE_THE_ANSWER)

        self.assertTrue(order.load_precedes_the_answer)
        self.assertEqual(1, exit_code(order))

    def test_an_answer_before_the_registration_is_a_load_behind_the_socket(self) -> None:
        order = order_in(BEHIND_THE_SOCKET)

        self.assertFalse(order.load_precedes_the_answer)
        self.assertEqual(0, exit_code(order))

    def test_the_import_line_carries_its_seconds(self) -> None:
        order = order_in(BEFORE_THE_ANSWER)

        self.assertEqual(1, order.import_line)
        self.assertEqual(0.8728, order.import_seconds)

    def test_an_import_that_logged_no_line_is_reported_as_unlogged(self) -> None:
        """`get_metadata` logs only above 0.1 s at INFO, so a fast import may carry no line at all."""
        lines = [line for line in BEHIND_THE_SOCKET.splitlines() if "took" not in line]

        order = order_in("\n".join(lines))

        self.assertIsNone(order.import_line)
        self.assertIsNone(order.import_seconds)
        self.assertIn("not logged", report(order))

    def test_only_a_two_hundred_counts_as_the_answer(self) -> None:
        log = BEFORE_THE_ANSWER.replace("200 GET /api/status", "404 GET /api/status")

        with self.assertRaisesRegex(ValueError, "200 GET /api/status"):
            order_in(log)

    def test_a_log_without_the_registration_is_refused_with_the_line_it_wanted(self) -> None:
        log = BEFORE_THE_ANSWER.replace("Registered jupyter_ai_persona_manager server extension", "something else")

        with self.assertRaisesRegex(ValueError, "Registered jupyter_ai_persona_manager"):
            order_in(log)

    def test_the_report_names_every_line_it_judged(self) -> None:
        text = report(order_in(BEFORE_THE_ANSWER))

        self.assertIn("import", text)
        self.assertIn("0.8728", text)
        self.assertIn("registration", text)
        self.assertIn("answer", text)
        self.assertIn("boot path", text)


if __name__ == "__main__":
    unittest.main()
