"""One typed way to read a pixel, so every measure over a screenshot states what it expects of the image.

Pillow types `Image.getpixel` as `float | tuple[int, ...] | None`, because a single-band image yields a
number. Every measure here reads an RGB capture, so a non-tuple means the wrong file, not a case to handle.

    pixel_at(Image.new("RGB", (2, 2), (18, 19, 20)), (1, 1))   # (18, 19, 20)
    pixels_in_row(Image.new("RGB", (2, 2), (18, 19, 20)), 1)   # [(18, 19, 20), (18, 19, 20)]

`pixels_in_row` exists because a measure that walks a row pays a `getpixel` call per pixel: a
dialog's margin was read that way over a 1600-px frame. A crop of the row and its flattened data is
one call, and it keeps the same refusal of an image whose pixels are not channel tuples.
"""

from __future__ import annotations

from PIL import Image


def pixel_at(image: Image.Image, xy: tuple[int, int]) -> tuple[int, ...]:
    """The channel tuple at `xy`; raises if the image is not multi-band, e.g. a greyscale capture."""
    value = image.getpixel(xy)
    if not isinstance(value, tuple):
        raise TypeError(f"pixel {xy} is {value!r}; expected a channel tuple from an RGB image, got mode {image.mode}")
    return value


def pixels_in_row(image: Image.Image, y: int) -> list[tuple[int, ...]]:
    """Every pixel of row `y`, left to right, read as one slice rather than one call per pixel.

    Args:
        image: the capture to read, converted to RGB by its caller.
        y: the row, in pixels from the top.

    Returns:
        One channel tuple per column of that row.

    Raises:
        TypeError: the image is single-band, so a pixel is a number rather than a tuple.
    """
    pixels: list[tuple[int, ...]] = []
    for pixel in image.crop((0, y, image.size[0], y + 1)).get_flattened_data():
        if not isinstance(pixel, tuple):
            raise TypeError(
                f"row {y} returned {pixel!r}; expected a channel tuple per pixel "
                f"from an RGB image, got mode {image.mode}"
            )
        pixels.append(pixel)
    return pixels
