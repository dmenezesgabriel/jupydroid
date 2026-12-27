"""Stand-in for `jupydroid_kernel` inside a zygote test process.

Copied to a temporary directory as `jupydroid_kernel.py` so a real zygote process imports it as
the kernel module. A forked child calls `JupydroidKernelApp.launch_instance()`, which records what
the child actually sees - process identity, cwd, sys.path, argv, env, random state and a module
global - and then either exits or waits for an interrupt.
"""

from __future__ import annotations

import json
import os
import random
import signal
import sys
import time

_INITIAL_VALUE = {"value": "imported"}


class JupydroidKernelApp:
    """The one class the zygote calls in each forked child."""

    @staticmethod
    def launch_instance() -> None:
        report_dir = os.environ["ZYGOTE_TEST_REPORT_DIR"]
        label = os.environ["ZYGOTE_TEST_LABEL"]
        record = {
            "pid": os.getpid(),
            "ppid": os.getppid(),
            "pgid": os.getpgid(0),
            "sid": os.getsid(0),
            "cwd": os.getcwd(),
            "sys_path0": sys.path[0],
            "argv": list(sys.argv),
            "argv0": sys.argv[0],
            "env_label": os.environ.get("ZYGOTE_TEST_LABEL"),
            "env_extra": os.environ.get("ZYGOTE_TEST_EXTRA"),
            "has_zygote_env": sorted(key for key in os.environ if key.startswith("JUPYDROID_ZYGOTE_")),
            "random": random.random(),
            "global_before": _INITIAL_VALUE["value"],
        }
        _INITIAL_VALUE["value"] = "mutated-by-" + label
        record["global_after"] = _INITIAL_VALUE["value"]
        report_path = os.path.join(report_dir, label + ".json")
        with open(report_path + ".tmp", "w", encoding="utf-8") as handle:
            json.dump(record, handle)
        os.replace(report_path + ".tmp", report_path)

        sleep_seconds = float(os.environ.get("ZYGOTE_TEST_SLEEP", "0"))
        if sleep_seconds > 0:
            JupydroidKernelApp._wait_for_interrupt_or_timeout(report_dir, label, sleep_seconds)

        if os.environ.get("ZYGOTE_TEST_RAISE"):
            raise RuntimeError("boom")

    @staticmethod
    def _wait_for_interrupt_or_timeout(report_dir: str, label: str, seconds: float) -> None:
        def on_interrupt(signum: int, _frame: object) -> None:
            with open(os.path.join(report_dir, label + ".int"), "w", encoding="utf-8") as handle:
                handle.write(f"{signum}\n")
            raise SystemExit(0)

        signal.signal(signal.SIGINT, on_interrupt)
        with open(os.path.join(report_dir, label + ".ready"), "w", encoding="utf-8") as handle:
            handle.write(str(os.getpid()))
        try:
            time.sleep(seconds)
        except SystemExit:
            pass
