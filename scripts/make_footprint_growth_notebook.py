#!/usr/bin/env python3
"""Writes the notebook fixture a runtime-growth cycle opens and runs.

The installed release is not debuggable, so the Space's directories and its interpreter are read
from inside the Space. One cell prints the port and token the running server wrote into
`run/jpserver-<pid>.json`, `du -sk` over the directories `SpaceDirs.kt` provisions plus the
workspace, the names the server left in `run/`, and three `-X importtime` profiles of the
interpreter importing `jupyter_server.serverapp` and `jupyter_ai_acp_client`. The profiles are
written into the workspace so the host can transfer them through the server's contents API.

One cell rather than two: the app composes only the notebook's visible end, so a second cell would
push the first cell's output out of the tree. Every block carries a count and an end marker because
the app draws a text output whole only up to 30 lines: a longer output is cut, and the reader can
then say so instead of under-reading.

    python3 scripts/make_footprint_growth_notebook.py
    python3 scripts/make_footprint_growth_notebook.py /tmp/other.ipynb

Tests in make_footprint_growth_notebook_test.py.
"""

from __future__ import annotations

import json
import pathlib
import sys

FIXTURE_PATH = pathlib.Path(__file__).resolve().parent.parent / ".maestro" / "fixtures" / "footprint-growth.ipynb"
TITLE = "Footprint Growth"
CELL_LABEL = "# runtime-growth:"
PROFILE_MODULES = "import jupyter_server.serverapp; import jupyter_ai_acp_client"


def cell_source() -> str:
    """The API line, the directory and run/ blocks, then three import profiles."""
    return (
        f"{CELL_LABEL} the writable directories, run/, and the server interpreter's import cost\n"
        "import glob\n"
        "import json\n"
        "import os\n"
        "import subprocess\n"
        "import time\n"
        "\n"
        'print(f"RUN-AT {int(time.time())}")\n'
        'runtime_file = sorted(glob.glob("/run/jpserver-[0-9]*.json"))[0]\n'
        'with open(runtime_file, encoding="utf-8") as handle:\n'
        "    api = json.load(handle)\n"
        'print("SPACE-API " + json.dumps({"port": api["port"], "token": api["token"]}))\n'
        "\n"
        "PATHS = [\n"
        '    "/run",\n'
        '    "/server-logs",\n'
        '    "/pkgs",\n'
        '    "/pkgs-gnu",\n'
        '    "/tmp",\n'
        '    "/dev-shm",\n'
        '    "/gnu-bin",\n'
        '    "/home/jupydroid",\n'
        "]\n"
        "PATHS = [path for path in PATHS if os.path.exists(path)]\n"
        'print(f"SPACE-DIRS {len(PATHS)}")\n'
        'print(subprocess.run(["du", "-sk", *PATHS], capture_output=True, text=True).stdout, end="")\n'
        'print("SPACE-DIRS-END")\n'
        'names = sorted(os.listdir("/run"))\n'
        'print(f"RUNTIME-FILES {len(names)}")\n'
        'counts = {"kernel-ipc": 0, "jpserver": 0, "other": 0}\n'
        "for name in names:\n"
        '    if name.startswith("kernel-") and "-ipc-" in name:\n'
        '        counts["kernel-ipc"] += 1\n'
        '    elif name.startswith("jpserver-"):\n'
        '        counts["jpserver"] += 1\n'
        "    else:\n"
        '        counts["other"] += 1\n'
        'print(f"RUNTIME-KINDS {sum(1 for count in counts.values() if count)}")\n'
        'for kind in ("kernel-ipc", "jpserver", "other"):\n'
        "    if counts[kind]:\n"
        '        print(f"RUNTIME-KIND {kind} {counts[kind]}")\n'
        'print("RUNTIME-FILES-END")\n'
        'stats = sorted((os.lstat(os.path.join("/run", name)).st_mtime, name) for name in names)\n'
        "if stats:\n"
        '    print(f"RUNTIME-OLDEST {int(stats[0][0])} {stats[0][1]}")\n'
        '    print(f"RUNTIME-NEWEST {int(stats[-1][0])} {stats[-1][1]}")\n'
        "\n"
        "# This kernel is the gnu payload, but the server is musl's /usr/bin/python3\n"
        "# (app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt), so the profile runs it\n"
        "# with the server's environment rather than the kernel's gnu one.\n"
        'SERVER_PYTHON = "/usr/bin/python3"\n'
        "SERVER_ENV = {\n"
        '    key: value for key, value in os.environ.items() if key not in ("LD_PRELOAD", "PROOT_SIGSYS_ENOSYS")\n'
        "}\n"
        'SERVER_ENV.update({"PYTHONUSERBASE": "/pkgs", "HOME": "/home/jupydroid", "TMPDIR": "/tmp"})\n'
        "for run in (1, 2, 3):\n"
        '    target = f"/home/jupydroid/footprint-importtime-{run}.txt"\n'
        '    with open(target, "w", encoding="utf-8") as errors:\n'
        "        code = subprocess.run(\n"
        '            [SERVER_PYTHON, "-X", "importtime", "-c",\n'
        f'             "{PROFILE_MODULES}"],\n'
        "            stderr=errors,\n"
        "            env=SERVER_ENV,\n"
        "        ).returncode\n"
        '    print(f"IMPORT-PROFILE {run} {code} {os.path.getsize(target)}")\n'
        'print("IMPORT-PROFILE-END")\n'
    )


def notebook() -> dict[str, object]:
    """The notebook as nbformat 4.5, with the title metadata the app itself writes."""
    return {
        "cells": [
            {
                "cell_type": "code",
                "execution_count": None,
                "id": "runtime-growth",
                "metadata": {},
                "outputs": [],
                "source": cell_source().splitlines(keepends=True),
            }
        ],
        "metadata": {
            "kernelspec": {"name": "python3", "display_name": "Python 3", "language": "python"},
            "jupydroid": {"title": TITLE, "updated_at": "2026-11-30T12:00:00Z"},
        },
        "nbformat": 4,
        "nbformat_minor": 5,
    }


def notebook_bytes() -> bytes:
    """The canonical fixture bytes: the generator's one output, one newline at the end."""
    return (json.dumps(notebook(), indent=1, ensure_ascii=False) + "\n").encode("utf-8")


def main(arguments: list[str]) -> int:
    if len(arguments) > 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} [<path>]")
    path = pathlib.Path(arguments[0]) if arguments else FIXTURE_PATH
    path.write_bytes(notebook_bytes())
    print(f"wrote {path} ({path.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
