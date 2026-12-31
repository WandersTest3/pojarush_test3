#!/usr/bin/env python3
"""Check that an APK contains the native code downloaded from the verified run.

Android's packaging step can strip debug/symbol tables, so compare the ELF
.text bytes (the executable code), rather than requiring identical whole-file
hashes. Also verify the machine of both copies. The two input paths may be
large, but only a small chunk is read into memory at once.
"""

import argparse
import hashlib
import struct
from pathlib import Path

MACHINES = {"arm64-v8a": 183, "armeabi-v7a": 40}


def text_section(path: Path) -> tuple[int, int, int]:
    with path.open("rb") as file:
        head = file.read(64)
        if len(head) < 52 or head[:4] != b"\x7fELF" or head[5] != 1:
            raise ValueError(f"{path} is not a little-endian ELF")
        if head[4] == 1:
            machine = struct.unpack_from("<H", head, 18)[0]
            shoff, = struct.unpack_from("<I", head, 32)
            entsize, count, names = struct.unpack_from("<HHH", head, 46)
            size = 40
            offset_pos = 16
        elif head[4] == 2:
            machine = struct.unpack_from("<H", head, 18)[0]
            shoff, = struct.unpack_from("<Q", head, 40)
            entsize, count, names = struct.unpack_from("<HHH", head, 58)
            size = 64
            offset_pos = 24
        else:
            raise ValueError(f"{path} has an unknown ELF class")
        length = path.stat().st_size
        if not (size <= entsize <= 256 and 0 < count < 65535 and names < count
                and shoff + entsize * count <= length):
            raise ValueError(f"{path} has no valid section table")
        file.seek(shoff)
        headers = [file.read(entsize) for _ in range(count)]
        def section_span(header: bytes) -> tuple[int, int]:
            if len(header) != entsize:
                raise ValueError(f"{path} has a truncated section header")
            if head[4] == 1:
                offset, span = struct.unpack_from("<II", header, offset_pos)
            else:
                offset, span = struct.unpack_from("<QQ", header, offset_pos)
            if offset + span > length:
                raise ValueError(f"{path} has a section past EOF")
            return offset, span
        names_offset, names_size = section_span(headers[names])
        if names_size > 4 << 20:
            raise ValueError(f"{path} has an oversized section-name table")
        file.seek(names_offset)
        names_bytes = file.read(names_size)
        for header in headers:
            name_offset, = struct.unpack_from("<I", header)
            if name_offset >= len(names_bytes):
                continue
            name = names_bytes[name_offset:].split(b"\0", 1)[0]
            if name == b".text":
                offset, span = section_span(header)
                if span == 0:
                    break
                return machine, offset, span
    raise ValueError(f"{path} has no nonempty .text section")


def text_hash(path: Path, offset: int, size: int) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        file.seek(offset)
        while size:
            chunk = file.read(min(size, 1 << 20))
            if not chunk:
                raise ValueError(f"{path} ended before its .text section")
            digest.update(chunk)
            size -= len(chunk)
    return digest.hexdigest()


def verify(source: Path, packaged: Path, abi: str) -> str:
    machine = MACHINES[abi]
    src_machine, src_offset, src_size = text_section(source)
    pkg_machine, pkg_offset, pkg_size = text_section(packaged)
    if src_machine != machine or pkg_machine != machine:
        raise ValueError(f"{abi}: source or packaged ELF has the wrong machine")
    if src_size != pkg_size:
        raise ValueError(f"{abi}: packaged .text size differs from the verified engine")
    src_hash = text_hash(source, src_offset, src_size)
    if src_hash != text_hash(packaged, pkg_offset, pkg_size):
        raise ValueError(f"{abi}: packaged .text differs from the verified engine")
    return src_hash


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("packaged", type=Path)
    parser.add_argument("abi", choices=MACHINES)
    args = parser.parse_args()
    try:
        digest = verify(args.source, args.packaged, args.abi)
    except (OSError, ValueError, KeyError, struct.error) as error:
        parser.exit(1, f"Native APK code verification failed: {error}\n")
    print(f"Verified {args.abi} native .text SHA-256: {digest}")


if __name__ == "__main__":
    main()
