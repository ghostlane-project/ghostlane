"""scripts/notices.py: whose licence `fill` writes for a crate of the core's own tree.

    python3 -I scripts/test_notices.py

A vendored copy may carry another name than its directory (the core publishes
its h2 as xray-h2, in vendor/h2): the notices name the licence of the people
who wrote it, never the core's.
"""
import argparse
import contextlib
import importlib.util
import io
import json
import os
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("notices", os.path.join(HERE, "notices.py"))
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)


class Fill(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.packages = []
        for name in ("TABLE", "app_locks"):
            self.addCleanup(setattr, tool, name, getattr(tool, name))
        tool.TABLE = self.path("licences.json")
        tool.app_locks = lambda: []
        with open(tool.TABLE, "w") as f:
            f.write("{}")

    def path(self, *parts):
        return os.path.join(self.dir.name, *parts)

    def crate(self, directory, name, licence):
        os.makedirs(self.path("tree", directory))
        with open(self.path("tree", directory, "Cargo.toml"), "w") as f:
            f.write(f'[package]\nname = "{name}"\nversion = "1.0.0"\n{licence}\n')
        self.packages.append(name)

    def fill(self):
        """What the table holds after `fill`, and what it said it could not find."""
        lock = self.path("Cargo.lock")
        with open(lock, "w") as f:
            f.write("".join(f'[[package]]\nname = "{n}"\nversion = "1.0.0"\n' for n in self.packages))
        said = io.StringIO()
        with contextlib.redirect_stderr(said), contextlib.redirect_stdout(io.StringIO()):
            tool.fill(argparse.Namespace(core_lock=lock, pin="0" * 40, core_tree=self.path("tree"),
                                         registry=None, prune=False))
        with open(tool.TABLE) as f:
            return json.load(f), said.getvalue()

    def test_a_vendored_copy_keeps_its_own_licence_under_the_cores_name(self):
        self.crate("vendor/h2", "xray-h2", 'license = "MIT"')
        self.crate("olc/vendor/str0m-1.0.0", "str0m", 'license = "MIT/Apache-2.0"')
        self.assertEqual(self.fill()[0], {"xray-h2": "MIT", "str0m": "MIT OR Apache-2.0"})

    def test_the_cores_own_crates_are_the_cores(self):
        self.crate("crates/xray-tun", "xray-tun", "license.workspace = true")
        self.crate("olc/olc-net", "olc-net", "")
        self.assertEqual(self.fill()[0], {"xray-tun": "MPL-2.0", "olc-net": "MPL-2.0"})

    def test_a_crate_whose_licence_nobody_names_is_left_to_a_person(self):
        self.crate("vendor/other", "other", "")
        self.packages.append("nowhere")
        table, said = self.fill()
        self.assertEqual(table, {})
        self.assertIn("other 1.0.0", said)
        self.assertIn("nowhere 1.0.0", said)


if __name__ == "__main__":
    unittest.main()
