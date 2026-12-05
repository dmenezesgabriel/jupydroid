#!/usr/bin/env python3
"""What `read_space_api` must recover from the line a Space's notebook cell prints."""

from __future__ import annotations

import unittest

from read_space_api import api_of

TOKEN = "0123456789abcdef" * 4
# The cell prints one line beside its own output; the runtime file's other fields are not needed.
CELL = (
    "SPACE-DIRS 1\n4\t/run\nSPACE-DIRS-END\n"
    f'SPACE-API {{"port": 41234, "token": "{TOKEN}"}}\n'
    "IMPORT-PROFILE 1 0 183244\nIMPORT-PROFILE-END\n"
)


class ReadSpaceApiTest(unittest.TestCase):
    def test_the_port_and_token_are_read_from_the_marker_line(self) -> None:
        api = api_of(CELL)

        self.assertEqual(41234, api.port)
        self.assertEqual(TOKEN, api.token)

    def test_the_base_url_is_the_forwarded_loopback_beside_the_device_port(self) -> None:
        self.assertEqual("http://127.0.0.1:41234/", api_of(CELL).base_url)

    def test_a_runtime_file_with_more_fields_is_accepted(self) -> None:
        """The cell prints the file's own object; a server that adds a field must not break the read."""
        line = f'SPACE-API {{"port": 9000, "token": "{TOKEN}", "url": "http://x/", "version": "2"}}\n'

        self.assertEqual(9000, api_of(line).port)

    def test_no_marker_line_is_refused_with_the_shape_it_wanted(self) -> None:
        with self.assertRaisesRegex(ValueError, "SPACE-API"):
            api_of("SPACE-DIRS 1\n4\t/run\nSPACE-DIRS-END\n")

    def test_a_broken_object_names_the_value_it_could_not_read(self) -> None:
        with self.assertRaisesRegex(ValueError, "SPACE-API \\{not json\\}"):
            api_of("SPACE-API {not json}\n")

    def test_a_missing_field_names_the_key_it_wanted(self) -> None:
        with self.assertRaisesRegex(ValueError, "'token'"):
            api_of('SPACE-API {"port": 41234}\n')


if __name__ == "__main__":
    unittest.main()
