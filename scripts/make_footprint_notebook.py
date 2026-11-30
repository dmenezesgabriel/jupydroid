#!/usr/bin/env python3
"""Writes the notebook fixture a footprint journey opens: stored outputs, no kernel needed.

The notebook keeps its outputs in the file, so the UI half of the journey runs on `dev36`, where
`FakeKernelGateway` can only echo a cell's source. Six cells carry an `image/png` - one a
256x256 noise picture, whose base64 is a few hundred kilobytes, and five a 512x512 gradient -
beside a 300-line stream and an HTML table. That makes every output-render path the app owns
run on data that did not have to be produced by a Space.

The drawing is seeded, so regenerating writes the same bytes; `make_footprint_notebook_test.py`
holds the committed fixture to it.

    python3 scripts/make_footprint_notebook.py
    python3 scripts/make_footprint_notebook.py /tmp/other.ipynb

Tests in make_footprint_notebook_test.py.
"""

from __future__ import annotations

import base64
import io
import json
import pathlib
import random
import sys

from PIL import Image

FIXTURE_PATH = pathlib.Path(__file__).resolve().parent.parent / ".maestro" / "fixtures" / "footprint-notebook.ipynb"
TITLE = "Footprint Notebook"
STREAM_LINES = 300
NOISE_SIZE = 256
GRADIENT_SIZE = 512
NOISE_SEED = 0


def _png_bytes(picture: Image.Image) -> bytes:
    encoded = io.BytesIO()
    picture.save(encoded, format="PNG")
    return encoded.getvalue()


def noise_png(width: int, height: int, seed: int) -> bytes:
    """A picture the PNG encoder cannot compress away: one seeded random colour per pixel."""
    generator = random.Random(seed)
    picture = Image.new("RGB", (width, height))
    picture.putdata([tuple(generator.randrange(256) for _ in range(3)) for _ in range(width * height)])
    return _png_bytes(picture)


def gradient_png(width: int, height: int) -> bytes:
    """A smooth two-axis gradient: a visible picture whose base64 is small."""
    picture = Image.new("RGB", (width, height))
    pixels = picture.load()
    if pixels is None:
        raise ValueError(f"Pillow returned no pixel access for a new {width}x{height} RGB image")
    for y in range(height):
        for x in range(width):
            pixels[x, y] = (
                x * 255 // max(width - 1, 1),
                y * 255 // max(height - 1, 1),
                (x + y) * 255 // (width + height - 2),
            )
    return _png_bytes(picture)


def _base64(payload: bytes) -> str:
    return base64.b64encode(payload).decode("ascii")


def _markdown(source: str, cell_id: str) -> dict[str, object]:
    return {"id": cell_id, "cell_type": "markdown", "metadata": {}, "source": source.splitlines(keepends=True)}


def _image_cell(source: str, cell_id: str, png: bytes, execution_count: int) -> dict[str, object]:
    return {
        "id": cell_id,
        "cell_type": "code",
        "metadata": {},
        "execution_count": execution_count,
        "source": source.splitlines(keepends=True),
        "outputs": [
            {
                "output_type": "display_data",
                "data": {"image/png": _base64(png), "text/plain": ["<IPython.core.display.Image object>"]},
                "metadata": {},
            }
        ],
    }


def _stream_cell(cell_id: str) -> dict[str, object]:
    lines = [f"line {number:03d} of the stored stream\n" for number in range(1, STREAM_LINES + 1)]
    return {
        "id": cell_id,
        "cell_type": "code",
        "metadata": {},
        "execution_count": 1,
        "source": ["for number in range(1, 301):\n", '    print(f"line {number:03d} of the stored stream")\n'],
        # nbformat writes long text either as one string or as an array of lines; one string keeps
        # this fixture short enough for the 500-line gate without changing what the app parses.
        "outputs": [{"output_type": "stream", "name": "stdout", "text": "".join(lines)}],
    }


def _html_cell(cell_id: str) -> dict[str, object]:
    rows = "".join(
        f"<tr><td>{number}</td><td>{number * number}</td><td>{number % 7}</td><td>row {number}</td></tr>"
        for number in range(1, 41)
    )
    table = (
        f"<table><thead><tr><th>n</th><th>n²</th><th>n%7</th><th>label</th></tr></thead><tbody>{rows}</tbody></table>"
    )
    return {
        "id": cell_id,
        "cell_type": "code",
        "metadata": {},
        "execution_count": 8,
        "source": ["display(HTML('<table>…'))\n"],
        "outputs": [
            {
                "output_type": "display_data",
                "data": {"text/html": table, "text/plain": "<IPython.core.display.HTML object>"},
                "metadata": {},
            }
        ],
    }


def _clean_cell(cell_id: str) -> dict[str, object]:
    return {
        "id": cell_id,
        "cell_type": "code",
        "metadata": {},
        "execution_count": None,
        "source": ['print("footprint run")\n'],
        "outputs": [],
    }


def notebook_cells() -> list[dict[str, object]]:
    """The fixture's cells, in the order the journey scrolls through them."""
    noise = noise_png(NOISE_SIZE, NOISE_SIZE, seed=NOISE_SEED)
    gradient = gradient_png(GRADIENT_SIZE, GRADIENT_SIZE)
    cells: list[dict[str, object]] = [
        _markdown(
            "# Footprint notebook\n\n"
            "Stored outputs, so this opens without a Space. Scroll, edit a cell, then run the last one.\n",
            "footprint-heading",
        ),
        _stream_cell("footprint-stream"),
        _image_cell("display(Image(data=NOISE))", "footprint-image-noise", noise, execution_count=2),
    ]
    cells.extend(
        _image_cell(
            f"display(Image(data=GRADIENT_{number}))", f"footprint-image-{number}", gradient, execution_count=number + 2
        )
        for number in range(1, 6)
    )
    cells.append(_html_cell("footprint-table"))
    cells.append(
        _markdown("## Scroll target\n\nThe cells above are off screen once this heading is up.\n", "footprint-section")
    )
    cells.append(_clean_cell("footprint-clean"))
    return cells


def footprint_notebook() -> dict[str, object]:
    """The notebook as nbformat 4.5, with the title metadata the app itself writes."""
    return {
        "cells": notebook_cells(),
        "metadata": {
            "kernelspec": {"name": "python3", "display_name": "Python 3", "language": "python"},
            "jupydroid": {"title": TITLE, "updated_at": "2026-11-30T12:00:00Z"},
        },
        "nbformat": 4,
        "nbformat_minor": 5,
    }


def notebook_bytes() -> bytes:
    """The canonical fixture bytes: the generator's one output, one newline at the end."""
    return (json.dumps(footprint_notebook(), indent=1, ensure_ascii=False) + "\n").encode("utf-8")


def main(argv: list[str]) -> int:
    if len(argv) > 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} [<path>]")
    path = pathlib.Path(argv[0]) if argv else FIXTURE_PATH
    path.write_bytes(notebook_bytes())
    print(f"wrote {path} ({path.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
