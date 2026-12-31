#!/usr/bin/env python3
"""Patch cred_slot_ksu's embedded kernel symbol table for a target build.

cred_slot_ksu cannot read runtime addresses from /proc/kallsyms when
kptr_restrict=2 and the process has no CAP_SYSLOG.  It therefore falls back
to a newline-delimited `name 0xaddress` table stored in .rodata at
`embedded_syms`.  That table was generated for a different kernel build, so
late-loading a newly built kernelsu.ko fails with SYMTAB_FAILED whenever the
module has undefined symbols which are missing from the old table.

This script resolves every undefined symbol in kernelsu.ko (plus the few
symbols looked up directly by the loader) from the matching vmlinux and
rewrites the table in place.  The replacement string must fit in the original
allocated read-only PT_LOAD segment before the executable segment.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import struct
import subprocess
import sys
from pathlib import Path

ELF_MAGIC = b"\x7fELF"
ELFCLASS64 = 2
ELFDATA2LSB = 1
SHT_SYMTAB = 2
SHN_UNDEF = 0
PT_LOAD = 1

# Looked up by name inside the loader independently of kernelsu.ko's symtab.
EXTRA_REQUIRED_SYMBOLS = ("commit_creds", "prepare_creds")


def _cstr(data: bytes | bytearray, offset: int) -> str:
    end = data.find(b"\0", offset)
    if end < 0:
        raise ValueError(f"unterminated string at file offset 0x{offset:x}")
    return bytes(data[offset:end]).decode("ascii", errors="replace")


class ElfSections:
    def __init__(self, data: bytes | bytearray, label: str):
        self.data = data
        self.label = label
        if len(data) < 64 or data[:4] != ELF_MAGIC:
            raise ValueError(f"{label}: not an ELF file")
        if data[4] != ELFCLASS64 or data[5] != ELFDATA2LSB:
            raise ValueError(f"{label}: expected ELF64 little-endian")
        self.e_phoff = struct.unpack_from("<Q", data, 0x20)[0]
        self.e_shoff = struct.unpack_from("<Q", data, 0x28)[0]
        self.e_phentsize = struct.unpack_from("<H", data, 0x36)[0]
        self.e_phnum = struct.unpack_from("<H", data, 0x38)[0]
        self.e_shentsize = struct.unpack_from("<H", data, 0x3A)[0]
        self.e_shnum = struct.unpack_from("<H", data, 0x3C)[0]
        self.e_shstrndx = struct.unpack_from("<H", data, 0x3E)[0]

        if self.e_shoff == 0 or self.e_shentsize < 64 or self.e_shnum == 0:
            raise ValueError(f"{label}: missing section headers")
        if self.e_shoff + self.e_shentsize * self.e_shnum > len(data):
            raise ValueError(f"{label}: section headers out of bounds")

        raw_sections = []
        for index in range(self.e_shnum):
            off = self.e_shoff + index * self.e_shentsize
            fields = struct.unpack_from("<IIQQQQIIQQ", data, off)
            raw_sections.append(
                {
                    "index": index,
                    "name_off": fields[0],
                    "type": fields[1],
                    "flags": fields[2],
                    "addr": fields[3],
                    "offset": fields[4],
                    "size": fields[5],
                    "link": fields[6],
                    "info": fields[7],
                    "addralign": fields[8],
                    "entsize": fields[9],
                }
            )

        if self.e_shstrndx >= len(raw_sections):
            raise ValueError(f"{label}: invalid section-name table index")
        shstr = raw_sections[self.e_shstrndx]
        self.sections = raw_sections
        for sec in self.sections:
            sec["name"] = _cstr(data, shstr["offset"] + sec["name_off"])

        self.program_headers = []
        if self.e_phoff and self.e_phnum and self.e_phentsize >= 56:
            if self.e_phoff + self.e_phentsize * self.e_phnum > len(data):
                raise ValueError(f"{label}: program headers out of bounds")
            for index in range(self.e_phnum):
                off = self.e_phoff + index * self.e_phentsize
                fields = struct.unpack_from("<IIQQQQQQ", data, off)
                self.program_headers.append(
                    {
                        "type": fields[0],
                        "flags": fields[1],
                        "offset": fields[2],
                        "vaddr": fields[3],
                        "paddr": fields[4],
                        "filesz": fields[5],
                        "memsz": fields[6],
                        "align": fields[7],
                    }
                )

    def symbols(self):
        """Yield (name, section_index, value, size, type, bind) for .symtab."""
        for sec in self.sections:
            if sec["type"] != SHT_SYMTAB:
                continue
            if sec["entsize"] and sec["entsize"] != 24:
                raise ValueError(f"{self.label}: unexpected symtab entry size")
            if sec["link"] >= len(self.sections):
                raise ValueError(f"{self.label}: invalid symtab string table link")
            strtab = self.sections[sec["link"]]
            count = sec["size"] // 24
            if sec["offset"] + count * 24 > len(self.data):
                raise ValueError(f"{self.label}: symtab out of bounds")
            for index in range(count):
                off = sec["offset"] + index * 24
                st_name, st_info, _st_other, st_shndx, st_value, st_size = (
                    struct.unpack_from("<IBBHQQ", self.data, off)
                )
                if st_name == 0:
                    continue
                name = _cstr(self.data, strtab["offset"] + st_name)
                yield (
                    name,
                    st_shndx,
                    st_value,
                    st_size,
                    st_info & 0xF,
                    st_info >> 4,
                )

    def symbol_file_offset(self, name: str) -> tuple[int, int]:
        matches = []
        for sym_name, shndx, value, _size, _type, _bind in self.symbols():
            if sym_name != name:
                continue
            if shndx == SHN_UNDEF or shndx >= len(self.sections):
                continue
            sec = self.sections[shndx]
            if not (sec["addr"] <= value < sec["addr"] + sec["size"]):
                continue
            file_off = sec["offset"] + (value - sec["addr"])
            matches.append((file_off, shndx))
        if not matches:
            raise ValueError(f"{self.label}: symbol {name!r} has no file-backed section")
        if len(set(matches)) != 1:
            raise ValueError(f"{self.label}: symbol {name!r} is ambiguous: {matches}")
        return matches[0]

    def load_segment_for_file_offset(self, file_off: int):
        for ph in self.program_headers:
            if ph["type"] != PT_LOAD:
                continue
            if ph["offset"] <= file_off < ph["offset"] + ph["filesz"]:
                return ph
        raise ValueError(f"{self.label}: file offset 0x{file_off:x} is not in a PT_LOAD segment")


def parse_embedded_table(blob: bytes) -> dict[str, int]:
    table: dict[str, int] = {}
    text = blob.decode("ascii")
    for lineno, line in enumerate(text.splitlines(), 1):
        if not line:
            continue
        parts = line.split()
        if len(parts) != 2 or not parts[0]:
            raise ValueError(f"embedded_syms line {lineno}: malformed entry {line!r}")
        name, raw_addr = parts
        if not raw_addr.startswith(("0x", "0X")):
            raise ValueError(f"embedded_syms line {lineno}: address is not hex: {line!r}")
        addr = int(raw_addr, 16)
        if addr == 0:
            raise ValueError(f"embedded_syms line {lineno}: zero address for {name}")
        table[name] = addr
    return table


def load_cred_table(path: Path):
    data = bytearray(path.read_bytes())
    elf = ElfSections(data, str(path))
    file_off, _shndx = elf.symbol_file_offset("embedded_syms")
    end = data.find(b"\0", file_off)
    if end < 0:
        raise ValueError(f"{path}: embedded_syms is not NUL-terminated")
    blob = bytes(data[file_off:end])
    table = parse_embedded_table(blob)
    ph = elf.load_segment_for_file_offset(file_off)
    segment_end = ph["offset"] + ph["filesz"]
    return data, file_off, blob, table, segment_end


def load_module_undefined(path: Path) -> list[str]:
    data = path.read_bytes()
    elf = ElfSections(data, str(path))
    names = set()
    for name, shndx, _value, _size, _type, _bind in elf.symbols():
        if shndx == SHN_UNDEF and name:
            names.add(name)
    if not names:
        raise ValueError(f"{path}: no undefined symbols found in .symtab")
    return sorted(names)


def find_nm(explicit: str | None) -> str:
    if explicit:
        return explicit
    for candidate in ("llvm-nm", "nm"):
        found = shutil.which(candidate)
        if found:
            return found
    raise FileNotFoundError("llvm-nm/nm not found; pass --nm")


def resolve_symbols(vmlinux: Path, required: set[str], nm: str) -> tuple[dict[str, int], list[str]]:
    proc = subprocess.run(
        [nm, "--defined-only", str(vmlinux)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(
            f"{nm} failed on {vmlinux} (rc={proc.returncode}): {proc.stderr.strip()}"
        )

    candidates: dict[str, tuple[bool, int, str]] = {}
    ambiguous: set[str] = set()
    for line in proc.stdout.splitlines():
        parts = line.split()
        if len(parts) < 3:
            continue
        try:
            addr = int(parts[0], 16)
        except ValueError:
            continue
        typ, name = parts[1], parts[2]
        if name not in required or addr == 0:
            continue
        is_global = typ.isupper()
        previous = candidates.get(name)
        if previous is None:
            candidates[name] = (is_global, addr, typ)
        elif previous[1] != addr:
            if is_global and not previous[0]:
                candidates[name] = (is_global, addr, typ)
            elif is_global == previous[0]:
                ambiguous.add(name)

    missing = sorted(required - set(candidates))
    if missing:
        raise ValueError(
            "symbols missing from vmlinux: " + ", ".join(missing)
        )
    if ambiguous:
        raise ValueError(
            "ambiguous duplicate vmlinux symbols: " + ", ".join(sorted(ambiguous))
        )

    return {name: value[1] for name, value in candidates.items()}, sorted(ambiguous)


def build_table_blob(symbols: dict[str, int]) -> bytes:
    lines = [f"{name} 0x{addr:x}\n" for name, addr in sorted(symbols.items())]
    return "".join(lines).encode("ascii")


def sha256_bytes(data: bytes | bytearray) -> str:
    return hashlib.sha256(data).hexdigest()


def write_text_atomic(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def verify_output(
    data: bytes | bytearray,
    file_off: int,
    symbols: dict[str, int],
    required: set[str],
    segment_end: int,
) -> None:
    end = data.find(b"\0", file_off)
    if end < 0:
        raise ValueError("patched embedded_syms is not NUL-terminated")
    if end + 1 > segment_end:
        raise ValueError(
            f"patched table ends at 0x{end + 1:x}, beyond PT_LOAD end 0x{segment_end:x}"
        )
    table = parse_embedded_table(bytes(data[file_off:end]))
    missing = sorted(required - set(table))
    if missing:
        raise ValueError("patched table is missing: " + ", ".join(missing))
    mismatched = sorted(
        name for name in required if table.get(name) != symbols[name]
    )
    if mismatched:
        raise ValueError("patched table has wrong values for: " + ", ".join(mismatched))


def make_report(
    cred_path: Path,
    module_path: Path,
    vmlinux_path: Path | None,
    required: list[str],
    old_table: dict[str, int],
    symbols: dict[str, int] | None,
    file_off: int,
    segment_end: int,
    new_len: int | None,
    output_sha256: str | None,
) -> str:
    lines = [
        f"cred_slot: {cred_path}",
        f"module: {module_path}",
    ]
    if vmlinux_path is not None:
        lines.append(f"vmlinux: {vmlinux_path}")
    lines.extend(
        [
            f"required_symbols: {len(required)}",
            f"old_embedded_symbols: {len(old_table)}",
            f"embedded_syms_file_offset: 0x{file_off:x}",
            f"pt_load_file_end: 0x{segment_end:x}",
        ]
    )
    if new_len is not None:
        lines.append(f"new_table_bytes: {new_len}")
        lines.append(f"new_table_with_nul_end: 0x{file_off + new_len + 1:x}")
        lines.append(f"headroom_bytes: {segment_end - (file_off + new_len + 1)}")
    if output_sha256:
        lines.append(f"output_sha256: {output_sha256}")

    required_set = set(required)
    newly_added = sorted(required_set - set(old_table))
    dropped = sorted(set(old_table) - required_set)
    lines.append(f"added_symbols: {len(newly_added)}")
    if newly_added:
        lines.append("  " + ", ".join(newly_added))
    lines.append(f"dropped_unused_symbols: {len(dropped)}")
    if dropped:
        lines.append("  " + ", ".join(dropped))

    if symbols is not None:
        lines.append("resolved_symbols:")
        for name in required:
            lines.append(f"  {name} 0x{symbols[name]:x}")
    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cred-slot", required=True, type=Path)
    parser.add_argument("--module", required=True, type=Path)
    parser.add_argument("--vmlinux", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--report", type=Path)
    parser.add_argument("--nm")
    parser.add_argument(
        "--verify-only",
        action="store_true",
        help="only verify that the cred_slot table contains every module undefined symbol",
    )
    args = parser.parse_args()

    if args.verify_only:
        if args.vmlinux:
            parser.error("--verify-only does not take --vmlinux")
        undefined = load_module_undefined(args.module)
        required = sorted(set(undefined) | set(EXTRA_REQUIRED_SYMBOLS))
        _data, file_off, _blob, table, segment_end = load_cred_table(args.cred_slot)
        missing = sorted(set(required) - set(table))
        zero_or_missing = sorted(
            name for name in required if table.get(name, 0) == 0
        )
        report = make_report(
            args.cred_slot,
            args.module,
            None,
            required,
            table,
            None,
            file_off,
            segment_end,
            None,
            sha256_bytes(args.cred_slot.read_bytes()),
        )
        report += f"missing_from_embedded: {len(missing)}\n"
        if missing:
            report += "  missing: " + ", ".join(missing) + "\n"
        if zero_or_missing:
            report += "  zero_or_missing: " + ", ".join(zero_or_missing) + "\n"
        if args.report:
            write_text_atomic(args.report, report)
        print(report, end="")
        if missing:
            print(
                "ERROR: cred_slot_ksu embedded symbol table is missing required symbols",
                file=sys.stderr,
            )
            return 1
        print("PASS: cred_slot_ksu contains every undefined symbol in kernelsu.ko")
        return 0

    if not args.vmlinux:
        parser.error("--vmlinux is required unless --verify-only is used")
    if not args.output:
        parser.error("--output is required unless --verify-only is used")

    data, file_off, old_blob, old_table, segment_end = load_cred_table(args.cred_slot)
    undefined = load_module_undefined(args.module)
    required = sorted(set(undefined) | set(EXTRA_REQUIRED_SYMBOLS))
    nm = find_nm(args.nm)
    symbols, _ambiguous = resolve_symbols(args.vmlinux, set(required), nm)
    new_blob = build_table_blob(symbols)
    end = file_off + len(new_blob) + 1  # include trailing NUL
    if end > segment_end:
        raise ValueError(
            f"new embedded_syms table is too large: ends at 0x{end:x}, "
            f"PT_LOAD ends at 0x{segment_end:x} "
            f"(need {end - segment_end} fewer bytes)"
        )

    # In-place overwrite.  The loader stops at the first NUL, so a shorter
    # table can leave old bytes after the terminator, but writing a NUL there
    # is enough; zero the remaining tail up to the old terminator for clarity
    # if it does not run into the next segment.
    data[file_off:end] = new_blob + b"\0"
    old_nul_end = file_off + len(old_blob) + 1
    if end < old_nul_end:
        data[end:old_nul_end] = b"\0" * (old_nul_end - end)

    verify_output(data, file_off, symbols, set(required), segment_end)

    out_path = args.output
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if out_path.resolve() == args.cred_slot.resolve():
        mode = args.cred_slot.stat().st_mode & 0o777
        args.cred_slot.write_bytes(data)
        os.chmod(args.cred_slot, mode)
    else:
        out_path.write_bytes(data)
        try:
            shutil.copymode(args.cred_slot, out_path)
        except OSError:
            pass

    report = make_report(
        args.cred_slot,
        args.module,
        args.vmlinux,
        required,
        old_table,
        symbols,
        file_off,
        segment_end,
        len(new_blob),
        sha256_bytes(data),
    )
    if args.report:
        write_text_atomic(args.report, report)
    print(report, end="")
    print("PASS: patched cred_slot_ksu embedded symbol table")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:  # noqa: BLE001 - concise CLI failure
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
