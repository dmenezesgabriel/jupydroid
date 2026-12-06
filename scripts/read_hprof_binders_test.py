#!/usr/bin/env python3
"""What read_hprof_binders.py counts, against dumps built here byte for byte.

The fixture is the shape ART writes - a four-field LOAD_CLASS carrying the class-name string id,
and a CLASS_DUMP whose superclass the reader must follow - so the test fails if binder objects are
matched by class name alone: `android.app.assist.AssistStructure$SendChannel` is the object a
keyboard focus leaves, and its own name says nothing about `android.os.Binder`.

Tests in this module run with the whole script suite:

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import pathlib
import struct
import tempfile
import unittest

from read_hprof_binders import heap_objects

_OBJECT = ("java.lang.Object", 0x100, 0)
_BINDER = ("android.os.Binder", 0x200, 0x100)
_ASSIST = ("android.app.assist.AssistStructure$SendChannel", 0x300, 0x200)
_PROXY = ("android.os.BinderProxy", 0x400, 0x100)


def _record(tag: int, payload: bytes) -> bytes:
    return bytes([tag]) + struct.pack(">II", 0, len(payload)) + payload


def _string(string_id: int, text: str) -> bytes:
    return _record(0x01, struct.pack(">I", string_id) + text.encode("utf-8"))


def _load_class(class_id: int, name_id: int) -> bytes:
    return _record(0x02, struct.pack(">IIII", class_id, class_id, 0, name_id))


def _class_dump(class_id: int, super_id: int) -> bytes:
    payload = bytes([0x20])
    payload += struct.pack(">II", class_id, 0)
    payload += struct.pack(">I", super_id)
    payload += b"\x00" * 20  # loader, signers, domain, two reserved
    payload += struct.pack(">I", 0)  # instance size
    payload += struct.pack(">HHH", 0, 0, 0)  # constant pool, statics, instance fields
    return payload


def _instance(class_id: int, object_id: int) -> bytes:
    return bytes([0x21]) + struct.pack(">IIII", object_id, 0, class_id, 0)


def _dump(instances: list[tuple[int, int]]) -> bytes:
    classes = (_OBJECT, _BINDER, _ASSIST, _PROXY)
    body = b"".join(_string(class_id, name) for name, class_id, _ in classes)
    body += b"".join(_load_class(class_id, class_id) for _, class_id, _ in classes)
    heap = b"".join(_class_dump(class_id, super_id) for _, class_id, super_id in classes)
    heap += b"".join(_instance(class_id, object_id) for class_id, object_id in instances)
    body += _record(0x1C, heap)
    return b"JAVA PROFILE 1.0.2\x00" + struct.pack(">I", 4) + struct.pack(">Q", 0) + body


class HeapObjectsTest(unittest.TestCase):
    def test_counts_binder_subclasses_by_their_live_class_and_not_by_name(self) -> None:
        data = _dump([(0x300, 1), (0x300, 2), (0x200, 3), (0x100, 4), (0x100, 5), (0x100, 6)])

        objects = heap_objects(data)

        self.assertEqual(objects.binders, {"android.app.assist.AssistStructure$SendChannel": 2, "android.os.Binder": 1})
        self.assertEqual(objects.binder_total, 3)

    def test_counts_binder_proxies_beside_the_binders(self) -> None:
        data = _dump([(0x400, 1), (0x400, 2), (0x200, 3)])

        objects = heap_objects(data)

        self.assertEqual(objects.proxies, 2)
        self.assertEqual(objects.binders, {"android.os.Binder": 1})

    def test_a_file_that_is_not_a_heap_dump_is_refused_with_its_shape(self) -> None:
        with self.assertRaisesRegex(ValueError, "not a heap dump.*JAVA PROFILE"):
            heap_objects(b"not a dump at all")

    def test_the_reader_reads_the_file_it_is_given(self) -> None:
        from read_hprof_binders import dump_of

        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "heap.hprof"
            path.write_bytes(_dump([(0x200, 1)]))

            self.assertEqual(dump_of(path).binder_total, 1)


if __name__ == "__main__":
    unittest.main()
