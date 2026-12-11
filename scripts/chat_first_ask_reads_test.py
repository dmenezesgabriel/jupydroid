#!/usr/bin/env python3
"""Unit tests for the window reader a first-ask flow is judged by."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

import chat_first_ask_reads as reader


class StampSecondsTest(unittest.TestCase):
    def test_reads_the_server_logs_utc_timestamp(self) -> None:
        line = "[I 2026-12-11 05:27:39.428 MCPExtensionApp] ✅ MCP server started on port 39243"
        self.assertEqual(1796966859.428, reader.stamp_seconds(line))

    def test_rejects_a_line_without_a_timestamp(self) -> None:
        with self.assertRaises(reader.FirstAskReadError):
            reader.stamp_seconds("Starting MCP server")


class LastMarkerSecondsTest(unittest.TestCase):
    def test_takes_the_last_line_holding_the_marker(self) -> None:
        log = "\n".join(
            [
                "[I 2026-12-11 05:27:29.678 ServerApp] 200 GET /api/status",
                "[I 2026-12-11 05:27:39.428 MCPExtensionApp] ✅ MCP server started on port 39243",
                "[I 2026-12-11 05:27:47.001 MCPExtensionApp] ✅ MCP server started on port 41000",
            ],
        )
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "jupyter_server.log"
            path.write_text(log, encoding="utf-8")
            self.assertEqual(1796966867.001, reader.last_marker_seconds(str(path), reader.BIND))

    def test_a_log_without_the_marker_is_an_error(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "jupyter_server.log"
            path.write_text("[I 2026-12-11 05:27:29.678 ServerApp] 200 GET /api/status\n", encoding="utf-8")
            with self.assertRaises(reader.FirstAskReadError):
                reader.last_marker_seconds(str(path), reader.BIND)


class FirstAskSecondsTest(unittest.TestCase):
    def test_skips_persona_and_hidden_messages(self) -> None:
        messages: list[reader.TypedMessage] = [
            {"sender": "hidden::jupyter_ai_system", "body": "guidance", "time": 1.0},
            {"sender": f"{reader.PERSONA_PREFIX}OpenCode", "body": "hello", "time": 2.0},
            {"sender": "abc", "body": "   ", "time": 3.0},
            {"sender": "abc", "body": "insert a cell", "time": 4.5},
        ]
        self.assertEqual(4.5, reader.first_ask_seconds(messages))

    def test_a_chat_with_no_ask_is_an_error(self) -> None:
        with self.assertRaises(reader.FirstAskReadError):
            reader.first_ask_seconds([{"sender": f"{reader.PERSONA_PREFIX}OpenCode", "body": "hi", "time": 2.0}])


class AfterBindTest(unittest.TestCase):
    def test_a_session_after_the_bind_is_the_property(self) -> None:
        summary = reader.require_session_after_bind(ask=13.0, bind=10.0, session=25.0)
        self.assertIn("+3.000 s", summary)
        self.assertIn("15.000 s after it", summary)

    def test_an_ask_ahead_of_the_bind_is_reported_but_not_required(self) -> None:
        summary = reader.require_session_after_bind(ask=7.0, bind=10.0, session=12.0)
        self.assertIn("-3.000 s", summary)
        self.assertIn("2.000 s after it", summary)

    def test_a_session_before_the_bind_is_the_defect(self) -> None:
        with self.assertRaises(reader.FirstAskReadError) as raised:
            reader.require_session_after_bind(ask=10.5, bind=11.0, session=10.8)
        self.assertIn("was not listening", str(raised.exception))


if __name__ == "__main__":
    unittest.main()
