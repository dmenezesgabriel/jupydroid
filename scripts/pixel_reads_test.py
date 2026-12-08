"""Tests for pixel_reads.py."""

from __future__ import annotations

import unittest

from PIL import Image
from pixel_reads import pixel_at, pixels_in_row


class PixelAtTest(unittest.TestCase):
    def test_an_rgb_pixel_is_its_channel_tuple(self):
        self.assertEqual((18, 19, 20), pixel_at(Image.new("RGB", (2, 2), (18, 19, 20)), (1, 1)))

    def test_a_single_band_image_is_refused_with_the_pixel_it_returned(self):
        with self.assertRaisesRegex(TypeError, r"\(0, 0\) is 7.*RGB"):
            pixel_at(Image.new("L", (2, 2), 7), (0, 0))


class PixelsInRowTest(unittest.TestCase):
    """A row is read in one slice, because a measure that reads it per pixel pays a call per pixel."""

    def test_a_row_is_every_pixel_left_to_right(self):
        image = Image.new("RGB", (3, 2), (18, 19, 20))
        image.putpixel((2, 1), (0xFA, 0xFA, 0xFD))
        self.assertEqual([(18, 19, 20), (18, 19, 20), (0xFA, 0xFA, 0xFD)], pixels_in_row(image, 1))

    def test_a_row_that_is_not_the_one_asked_for_is_not_returned(self):
        image = Image.new("RGB", (2, 2), (1, 2, 3))
        image.putpixel((0, 0), (9, 9, 9))
        self.assertEqual([(1, 2, 3), (1, 2, 3)], pixels_in_row(image, 1))

    def test_a_single_band_image_is_refused_with_the_pixel_it_returned(self):
        with self.assertRaisesRegex(TypeError, r"7.*RGB"):
            pixels_in_row(Image.new("L", (2, 2), 7), 0)


if __name__ == "__main__":
    unittest.main()
