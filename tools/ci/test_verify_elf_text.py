#!/usr/bin/env python3
"""Checks the APK/native-code comparison on committed Android ELF examples."""

import shutil
import tempfile
import unittest
from pathlib import Path

from verify_elf_text import text_section, verify

ROOT = Path(__file__).resolve().parents[2]
ARM64 = ROOT / "Peak/src/main/jniLibs/arm64-v8a/libhorizon_prepare.so"
ARMV7 = ROOT / "Peak/src/main/jniLibs/armeabi-v7a/libpojajava.so"


class NativeCodeTests(unittest.TestCase):
    def test_matching_code_for_both_abis(self):
        self.assertEqual(text_section(ARM64)[0], 183)
        self.assertEqual(text_section(ARMV7)[0], 40)
        self.assertEqual(len(verify(ARM64, ARM64, "arm64-v8a")), 64)
        self.assertEqual(len(verify(ARMV7, ARMV7, "armeabi-v7a")), 64)
        with self.assertRaisesRegex(ValueError, "wrong machine"):
            verify(ARM64, ARMV7, "arm64-v8a")

    def test_changed_text_is_rejected_but_stripped_table_size_does_not_matter(self):
        with tempfile.TemporaryDirectory() as temp:
            copy = Path(temp) / "prepare.so"
            shutil.copyfile(ARM64, copy)
            with copy.open("ab") as file:
                file.write(b"extra non-code data")
            verify(ARM64, copy, "arm64-v8a")
            with copy.open("r+b") as file:
                _, offset, length = text_section(copy)
                file.seek(offset + length // 2)
                byte = file.read(1)
                file.seek(-1, 1)
                file.write(bytes([byte[0] ^ 1]))
            with self.assertRaisesRegex(ValueError, r"\.text differs"):
                verify(ARM64, copy, "arm64-v8a")

    def test_missing_or_non_elf_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            bad = Path(temp) / "not-a-library.so"
            bad.write_text("not native code")
            with self.assertRaisesRegex(ValueError, "not a little-endian ELF"):
                verify(ARM64, bad, "arm64-v8a")


if __name__ == "__main__":
    unittest.main()
