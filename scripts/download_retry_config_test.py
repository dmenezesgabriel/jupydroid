#!/usr/bin/env python3
"""Tests that the release downloads retry a bounded number of times and keep their pins."""

from __future__ import annotations

import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
PROOT_BUILD = REPO / "tools" / "proot" / "build.sh"
DOCKERFILE = REPO / "tools" / "rootfs" / "Dockerfile"
SBOM = REPO / "tools" / "rootfs" / "sbom.sh"


class DownloadRetryConfigTest(unittest.TestCase):
    def test_proot_download_retries_bounded_and_checksum_survives(self) -> None:
        text = PROOT_BUILD.read_text(encoding="utf-8")
        self.assertIn("--retry 5 --retry-delay 2 --retry-all-errors", text)
        self.assertRegex(text, r'PROOT_SHA512="[0-9a-f]{128}"')
        self.assertIn("sha512sum -c", text)

    def test_busybox_wget_retries_each_source_bounded(self) -> None:
        text = DOCKERFILE.read_text(encoding="utf-8")
        wget_lines = re.findall(r"wget[^\n]*", text)
        self.assertEqual(len(wget_lines), 2, f"expected two wget sources, found {wget_lines!r}")
        for line in wget_lines:
            self.assertIn("-T 30 -t 3", line)
        self.assertIn("3311dff32e746499f4df0d5df04d7eb396382d7e108bb9250e7b519b837043a4", text)

    def test_sbom_pulls_with_bounded_retries_and_never_pulls_in_run(self) -> None:
        text = SBOM.read_text(encoding="utf-8")
        self.assertIn("for attempt in 1 2 3 4 5; do", text)
        self.assertIn('docker pull "$SYFT_IMAGE"', text)
        self.assertIn("docker run --rm --pull=never", text)
        self.assertRegex(text, r"anchore/syft@sha256:[0-9a-f]{64}")


if __name__ == "__main__":
    unittest.main()
