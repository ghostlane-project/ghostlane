"""scripts/windows-version.py: the version record and icon of the Windows programs.

    python3 -I scripts/test_windows_version.py

The record to compare with is the one jpackage itself put into Ghostlane.exe
1.0.552, which Windows and MSI are known to read: same texts, same numbers, same
size. (jpackage leaves the closing zero out of some value lengths and names no
language in its Translation; rc.exe does neither, and nor does this.)
"""
import base64
import importlib.util
import os
import struct
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("windows_version", os.path.join(HERE, "windows-version.py"))
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)

RELEASED = base64.b64decode("sAI0AAAAVgBTAF8AVgBFAFIAUwBJAE8ATgBfAEkATgBGAE8AAAAAAL0E7/4AAAEAAAABAAAAKAIAAAEAAAAoAgAAAAAAAAAABAAEAAEAAAAAAAAAAAAAAAAAAAAQAgAAAQBTAHQAcgBpAG4AZwBGAGkAbABlAEkAbgBmAG8AAADsAQAAAQAwADQAMAA5ADAANABCADAAAAA0AAkAAQBDAG8AbQBwAGEAbgB5AE4AYQBtAGUAAAAAAEcAaABvAHMAdABsAGEAbgBlAAAAPAAJAAEARgBpAGwAZQBEAGUAcwBjAHIAaQBwAHQAaQBvAG4AAAAAAEcAaABvAHMAdABsAGEAbgBlAAAAMAAHAAEARgBpAGwAZQBWAGUAcgBzAGkAbwBuAAAAAAAxAC4AMAAuADUANQAyAAAAPAANAAEASQBuAHQAZQByAG4AYQBsAE4AYQBtAGUAAABHAGgAbwBzAHQAbABhAG4AZQAuAGUAeABlAAAATAASAAEATABlAGcAYQBsAEMAbwBwAHkAcgBpAGcAaAB0AAAAQwBvAHAAeQByAGkAZwBoAHQAIAAoAEMAKQAgADIAMAAyADYAAAAAAEQADQABAE8AcgBpAGcAaQBuAGEAbABGAGkAbABlAG4AYQBtAGUAAABHAGgAbwBzAHQAbABhAG4AZQAuAGUAeABlAAAANAAJAAEAUAByAG8AZAB1AGMAdABOAGEAbQBlAAAAAABHAGgAbwBzAHQAbABhAG4AZQAAADQABwABAFAAcgBvAGQAdQBjAHQAVgBlAHIAcwBpAG8AbgAAADEALgAwAC4ANQA1ADIAAABEAAAAAQBWAGEAcgBGAGkAbABlAEkAbgBmAG8AAAAAACQABAAAAFQAcgBhAG4AcwBsAGEAdABpAG8AbgAAAAAAAAAAAA==")


def program(records):
    """The least a Windows program can be with these (type, name, language, bytes) resources."""
    tree = {}
    for kind, name, lang, body in records:
        tree.setdefault(kind, {}).setdefault(name, {})[lang] = body
    section_at, directories, leaves = 0x1000, [], []

    def size(node):
        return 16 + 8 * len(node) + sum(size(child) for child in node.values() if isinstance(child, dict))

    out = bytearray(size(tree))
    data_at = len(out) + 16 * len(records)
    free = [0]

    def write(node):
        at = free[0]
        free[0] += 16 + 8 * len(node)
        struct.pack_into("<IIHHHH", out, at, 0, 0, 0, 0, 0, len(node))
        for i, (key, child) in enumerate(sorted(node.items())):
            if isinstance(child, dict):
                struct.pack_into("<II", out, at + 16 + 8 * i, key, 0x80000000 | write(child))
            else:
                struct.pack_into("<II", out, at + 16 + 8 * i, key, len(out) + 16 * len(leaves))
                leaves.append(child)
        return at

    write(tree)
    entries, bodies = bytearray(), bytearray()
    for body in leaves:
        entries += struct.pack("<IIII", section_at + data_at + len(bodies), len(body), 0, 0)
        bodies += body + bytes((4 - len(body) % 4) % 4)
    section = bytes(out + entries + bodies)
    header = bytearray(0x200)
    header[:2] = b"MZ"
    struct.pack_into("<I", header, 60, 64)
    header[64:68] = b"PE\0\0"
    struct.pack_into("<HHIIIHH", header, 68, 0x8664, 1, 0, 0, 0, 240, 0x22)
    struct.pack_into("<H", header, 88, 0x20B)
    struct.pack_into("<II", header, 88 + 112 + 16, section_at, len(section))
    struct.pack_into("<8sIIII", header, 88 + 240, b".rsrc", len(section), section_at, len(section), len(header))
    return bytes(header) + section


class VersionRecord(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)

    def write(self, name, data):
        path = os.path.join(self.folder.name, name)
        with open(path, "wb") as f:
            f.write(data)
        return path

    def test_it_is_laid_out_as_the_one_windows_reads_today(self):
        made = tool.version_info("Ghostlane", "1.0.552", "Ghostlane.exe", "Copyright (C) 2026")
        texts = tool.strings_of(made)
        self.assertEqual(tool.strings_of(RELEASED), texts)
        self.assertEqual(len(RELEASED), len(made))
        # The fixed numbers: MSI takes the file's version from here.
        self.assertEqual((0x00010000, 0x02280000), struct.unpack_from("<II", made, 40 + 8))
        self.assertEqual(RELEASED[:100], made[:100])

    def test_a_program_with_a_second_record_of_another_maker_is_refused(self):
        ours = tool.version_info("Ghostlane", "1.0.1", "a.exe")
        theirs = tool.version_info("OpenJDK Platform binary", "21.0.1", "a.exe", company="Eclipse Adoptium",
                                   product="OpenJDK Platform 21")
        path = self.write("a.exe", program([(16, 1, 0, ours), (16, 1, 1033, theirs)]))
        said = "\n".join(tool.problems(path, "Ghostlane"))
        self.assertIn("language 1033: FileDescription is 'OpenJDK Platform binary'", said)
        self.assertIn("names openjdk", said)
        self.assertNotIn("language 0:", said)

    def test_every_language_that_has_a_record_gets_ours(self):
        record = tool.version_info("x", "1.0.1", "a.exe")
        path = self.write("a.exe", program([(16, 1, 0, record), (16, 1, 1033, record)]))
        out = os.path.join(self.folder.name, "plan")
        self.assertEqual(0, tool.main(["plan", "--file", path, "--description", "Ghostlane", "--version", "1.0.1", "--out", out]))
        with open(os.path.join(out, "plan.tsv")) as f:
            lines = [line.split("\t") for line in f.read().splitlines()]
        self.assertEqual([["16", "1", "0"], ["16", "1", "1033"]], [line[:3] for line in lines])
        with open(lines[0][3], "rb") as f:
            self.assertEqual("Ghostlane", tool.strings_of(f.read())["FileDescription"])

    def test_a_program_with_nothing_gets_a_record_and_the_icon(self):
        path = self.write("hev.exe", program([]))
        out = os.path.join(self.folder.name, "plan")
        icon = os.path.join(HERE, "..", "desktopApp", "appIcons", "WindowsIcon.ico")
        self.assertEqual(["hev.exe has no version record"], tool.problems(path, "Ghostlane tunnel"))
        tool.main(["plan", "--file", path, "--description", "Ghostlane tunnel", "--version", "1.0.7", "--icon", icon, "--out", out])
        records = []
        with open(os.path.join(out, "plan.tsv")) as f:
            for line in f.read().splitlines():
                kind, name, lang, file = line.split("\t")
                with open(file, "rb") as body:
                    records.append((int(kind), int(name), int(lang), body.read()))
        kinds = [r[0] for r in records]
        self.assertEqual(1, kinds.count(16))
        self.assertEqual(1, kinds.count(14))
        group = next(r[3] for r in records if r[0] == 14)
        self.assertEqual(kinds.count(3), struct.unpack_from("<H", group, 4)[0])
        self.assertEqual(6 + 14 * kinds.count(3), len(group))
        written = self.write("hev-after.exe", program(records))
        written_as = os.path.join(self.folder.name, "hev.exe")
        os.replace(written, written_as)
        self.assertEqual([], tool.problems(written_as, "Ghostlane tunnel", icon=True))


if __name__ == "__main__":
    unittest.main()
