#!/usr/bin/env python3
"""Pins `read_app_memory.py` on the `dumpsys meminfo` output it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_app_memory import main, memory_of, report

MEMINFO = """\
Applications Memory Usage (in Kilobytes):
Uptime: 1542105031 Realtime: 1800813703

** MEMINFO in pid 29172 [com.jupydroid.app] **
                   Pss  Private  Private  SwapPss      Rss     Heap     Heap     Heap
                 Total    Dirty    Clean    Dirty    Total     Size    Alloc     Free
                ------   ------   ------   ------   ------   ------   ------   ------
  Native Heap     5370     5260       76      164     6112    14848    13432     1415
  Dalvik Heap     3342     3264       32     1022     3992     9516     3372     6144
 Dalvik Other     1421     1416        4       27     1472
        Stack      468      468        0       72      476
       Ashmem       75       48        0        0      536
      Gfx dev      192      192        0        0      196
    Other dev       42       12       20        0      368
     .so mmap     3563      160     1996       29    17856
    .jar mmap     2308        0     1060        0    14712
    .apk mmap    11465        0    11184        0    12060
    .ttf mmap      456        0      424        0      508
    .dex mmap     7284       60     7192        0     8020
    .oat mmap      740        0      256        0     6316
    .art mmap     7372     6600      220      271    15988
   Other mmap      181        4      132        0      668
   EGL mtrack    36720    36720        0        0    36720
    GL mtrack     2496     2496        0        0     2496
      Unknown      768      564      184       12     1344
        TOTAL    85860    57264    22780     1597   129840    24364    16804     7559

 App Summary
                       Pss(KB)                        Rss(KB)
                        ------                         ------
           Java Heap:    10084                          19980
         Native Heap:     5260                           6112
                Code:    22332                          59472
               Stack:      468                            476
            Graphics:    39408                          39412
       Private Other:     2492
              System:     5816
             Unknown:                                    4388

           TOTAL PSS:    85860            TOTAL RSS:   129840       TOTAL SWAP PSS:     1597

 Objects
               Views:        9         ViewRootImpl:        1
         AppContexts:        6           Activities:        1
              Assets:       28        AssetManagers:        0
       Local Binders:       18        Proxy Binders:       63
       Parcel memory:        7         Parcel count:       28
    Death Recipients:        0             WebViews:        0

 Native Allocations
"""

LATER = (
    MEMINFO.replace("pid 29172", "pid 30001")
    .replace("TOTAL PSS:    85860", "TOTAL PSS:    90000")
    .replace("TOTAL RSS:   129840", "TOTAL RSS:   140000")
)


class ParseTest(unittest.TestCase):
    def test_the_summary_and_its_totals_are_read(self) -> None:
        memory = memory_of(MEMINFO)
        self.assertEqual(("com.jupydroid.app", 29172), (memory.package, memory.pid))
        self.assertEqual((85860, 129840, 1597), (memory.pss_kb, memory.rss_kb, memory.swap_pss_kb))

    def test_the_summary_split_is_read(self) -> None:
        memory = memory_of(MEMINFO)
        self.assertEqual(
            (10084, 5260, 22332, 468, 39408, 2492, 5816),
            (
                memory.java_heap_kb,
                memory.native_heap_kb,
                memory.code_kb,
                memory.stack_kb,
                memory.graphics_kb,
                memory.private_other_kb,
                memory.system_kb,
            ),
        )

    def test_the_object_counts_are_read(self) -> None:
        objects = memory_of(MEMINFO).objects
        self.assertEqual(
            (9, 1, 6, 1, 0),
            (objects.views, objects.view_roots, objects.app_contexts, objects.activities, objects.web_views),
        )
        self.assertEqual((18, 63), (objects.local_binders, objects.proxy_binders))

    def test_a_missing_total_pss_names_the_line_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            memory_of(MEMINFO.replace("           TOTAL PSS:    85860", "           TOTAL PSS:      n/a"))
        self.assertIn("TOTAL PSS", str(caught.exception))

    def test_a_missing_objects_section_names_the_section(self) -> None:
        with self.assertRaises(ValueError) as caught:
            memory_of(MEMINFO.split(" Objects\n")[0])
        self.assertIn("Objects", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_one_row_per_run_and_a_median_of_the_totals(self) -> None:
        output = report([("run-1", memory_of(MEMINFO)), ("run-2", memory_of(LATER))])
        self.assertIn("run-1", output)
        self.assertIn("85860", output)
        self.assertIn("90000", output)
        self.assertIn("87930.0", output)

    def test_a_single_run_has_no_median(self) -> None:
        self.assertNotIn("median", report([("run-1", memory_of(MEMINFO))]))


class MainTest(unittest.TestCase):
    def test_main_labels_each_file_by_its_run_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run = pathlib.Path(tmp) / "run-1"
            run.mkdir()
            (run / "meminfo.txt").write_text(MEMINFO, encoding="utf-8")
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(run / "meminfo.txt")])
        self.assertEqual(0, status)
        self.assertIn("run-1", captured.getvalue())
        self.assertIn("85860", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
