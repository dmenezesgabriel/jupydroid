#!/usr/bin/env python3
"""What a closed tab leaves as binder objects, read out of an ART heap dump.

The `Local Binders` line of `dumpsys meminfo` counts every binder object a process still holds, so
a residue question ("did closing the tab free it?") needs the objects named, not just counted. This
reads a dump taken with `adb shell am dumpheap <package> <path>` and counts the instances of every
class that is a subclass of `android.os.Binder`, plus the `android.os.BinderProxy` count, printing
one line per class and the totals.

**A measurement, not a gate.** It reads the dump it is given and exits 0.

    adb shell am dumpheap com.jupydroid.app /data/local/tmp/heap.hprof
    adb pull /data/local/tmp/heap.hprof
    python3 scripts/read_hprof_binders.py heap.hprof

Tests in read_hprof_binders_test.py.
"""

from __future__ import annotations

import collections
import dataclasses
import pathlib
import struct
import sys

BINDER = "android.os.Binder"
BINDER_PROXY = "android.os.BinderProxy"

_TYPE_SIZE = {2: 4, 4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}

_LOAD_CLASS = 0x02
_STRING = 0x01
_HEAP_DUMP = 0x0C
_HEAP_DUMP_SEGMENT = 0x1C
_CLASS_DUMP = 0x20
_INSTANCE_DUMP = 0x21
_ROOT_TAGS_ID_ONLY = (0xFF, 0x05, 0x07, 0x89, 0x8A, 0x8B, 0x8C, 0x8D)


@dataclasses.dataclass(frozen=True)
class HeapObjects:
    """The binder objects a dump holds, by class name, and the proxy count beside them."""

    binders: dict[str, int]
    proxies: int

    @property
    def binder_total(self) -> int:
        return sum(self.binders.values())


def _id_size(data: bytes) -> int:
    terminator = data.find(b"\x00")
    if not data.startswith(b"JAVA PROFILE") or terminator < 0:
        raise ValueError(f"not a heap dump; expected a header starting 'JAVA PROFILE', got {data[:16]!r}")
    (size,) = struct.unpack_from(">I", data, terminator + 1)
    if size not in (4, 8):
        raise ValueError(f"unsupported identifier size {size}; expected 4 or 8")
    return int(size)


def _read_id(data: bytes, at: int, id_size: int) -> int:
    return int(struct.unpack_from(">I" if id_size == 4 else ">Q", data, at)[0])


def _records(
    data: bytes, id_size: int
) -> tuple[dict[int, str], dict[int, int], collections.Counter[int], dict[int, int]]:
    """One pass: strings, class name ids, instance counts per class, and each class's superclass."""
    strings: dict[int, str] = {}
    name_of_class: dict[int, int] = {}
    counts: collections.Counter[int] = collections.Counter()
    super_of: dict[int, int] = {}
    at = data.find(b"\x00") + 1 + 12
    while at < len(data):
        tag = data[at]
        (length,) = struct.unpack_from(">I", data, at + 5)
        body, end = at + 9, at + 9 + length
        if tag == _STRING:
            strings[_read_id(data, body, id_size)] = data[body + id_size : end].decode("utf-8", "replace")
        elif tag == _LOAD_CLASS:
            # ART writes four fields: class serial, class id, stack serial, class-name string id.
            name_of_class[_read_id(data, body + 4, id_size)] = _read_id(data, body + 8 + id_size, id_size)
        elif tag in (_HEAP_DUMP, _HEAP_DUMP_SEGMENT):
            found, supers = _heap_objects(data, body, end, id_size)
            counts.update(found)
            super_of.update(supers)
        at = end
    return strings, name_of_class, counts, super_of


def _heap_objects(data: bytes, at: int, end: int, id_size: int) -> tuple[collections.Counter[int], dict[int, int]]:
    counts: collections.Counter[int] = collections.Counter()
    super_of: dict[int, int] = {}
    while at < end:
        sub = data[at]
        if sub == _CLASS_DUMP:
            class_id = _read_id(data, at + 1, id_size)
            super_of[class_id] = _read_id(data, at + 1 + id_size + 4, id_size)
            at = _skip_class_dump(data, at, id_size)
        elif sub == _INSTANCE_DUMP:
            class_id = _read_id(data, at + 1 + id_size + 4, id_size)
            (size,) = struct.unpack_from(">I", data, at + 1 + 2 * id_size + 4)
            counts[class_id] += 1
            at += 1 + 2 * id_size + 8 + size
        elif sub in _ROOT_TAGS_ID_ONLY:
            at += 1 + id_size
        elif sub == 0x01:
            at += 1 + 2 * id_size
        elif sub in (0x02, 0x03, 0x08, 0x8E):
            at += 1 + id_size + 8
        elif sub in (0x04, 0x06):
            at += 1 + id_size + 4
        elif sub == 0xFE:
            at += 1 + 4 + id_size
        elif sub == 0x22:
            (count,) = struct.unpack_from(">I", data, at + 1 + id_size + 4)
            at += 1 + id_size + 4 + 4 + id_size + count * id_size
        elif sub == 0x23:
            (count,) = struct.unpack_from(">I", data, at + 1 + id_size + 4)
            basic = data[at + 1 + id_size + 4 + 4]
            at += 1 + id_size + 4 + 4 + 1 + count * _TYPE_SIZE[basic]
        else:
            raise ValueError(f"unknown heap sub-record 0x{sub:02x} at offset {at}")
    return counts, super_of


def _skip_class_dump(data: bytes, at: int, id_size: int) -> int:
    # tag, class id, stack serial, super id, five ids (loader, signers, domain, two reserved),
    # instance size, then the constant pool size (always 0 in ART's dumps).
    at += 1 + id_size + 4 + id_size + 5 * id_size + 4 + 2
    (statics,) = struct.unpack_from(">H", data, at)
    at += 2
    for _ in range(statics):
        at += id_size
        basic = data[at]
        at += 1 + (id_size if basic == 2 else _TYPE_SIZE[basic])
    (fields,) = struct.unpack_from(">H", data, at)
    return int(at + 2 + fields * (id_size + 1))


def heap_objects(data: bytes) -> HeapObjects:
    """Every binder object the dump holds, by live class name.

    ```
    heap_objects(pathlib.Path("heap.hprof").read_bytes()).binder_total  # -> 10
    ```
    """
    id_size = _id_size(data)
    strings, name_of_class, counts, super_of = _records(data, id_size)
    binder_class = _class_named(strings, name_of_class, BINDER)
    proxy_class = _class_named(strings, name_of_class, BINDER_PROXY)

    binders: dict[str, int] = {}
    proxies = 0
    for class_id, count in counts.items():
        name = strings.get(name_of_class.get(class_id, -1))
        if name is None:
            continue
        if class_id == proxy_class:
            proxies += count
        elif _is_subclass(class_id, binder_class, super_of):
            binders[name] = binders.get(name, 0) + count
    return HeapObjects(binders=binders, proxies=proxies)


def _class_named(strings: dict[int, str], name_of_class: dict[int, int], wanted: str) -> int | None:
    for class_id, name_id in name_of_class.items():
        if strings.get(name_id) == wanted:
            return class_id
    return None


def _is_subclass(class_id: int, parent: int | None, super_of: dict[int, int]) -> bool:
    if parent is None:
        return False
    seen: set[int] = set()
    while class_id and class_id not in seen:
        if class_id == parent:
            return True
        seen.add(class_id)
        class_id = super_of.get(class_id, 0)
    return False


def dump_of(path: pathlib.Path) -> HeapObjects:
    """The [HeapObjects] a dump file holds."""
    return heap_objects(path.read_bytes())


def main(argument_list: list[str]) -> int:
    if len(argument_list) != 1:
        print("usage: read_hprof_binders.py <heap-dump.hprof>", file=sys.stderr)
        return 2
    objects = dump_of(pathlib.Path(argument_list[0]))
    for name, count in sorted(objects.binders.items()):
        print(f"{count:6}  {name}")
    print(f"{objects.binder_total:6}  binders total")
    print(f"{objects.proxies:6}  proxies ({BINDER_PROXY})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
