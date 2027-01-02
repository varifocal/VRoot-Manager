#!/usr/bin/env python3
"""Patch cred_slot_ksu's embedded kernel symbol table for SM-X216B X216BXXSEEZK5.

cred_slot_ksu cannot read runtime addresses from /proc/kallsyms when
kptr_restrict=2 and the process has no CAP_SYSLOG.  It therefore falls back
to a newline-delimited `name address` table stored in .rodata at
`embedded_syms`.  That table was generated for the target X216BXXSEEZK5 kernel,
so late-loading a rebuilt kernelsu.ko fails with SYMTAB_FAILED whenever the
module has undefined symbols which are missing from the old table.

The CI-built vmlinux has a different layout from the official target kernel,
so its addresses must not be used here.  Instead this script merges the
module's required symbols from the checked-in authoritative target map that
was recovered from the official X216BXXSEEZK5 boot.img kallsyms.  All original
target entries are verified against that map, and only the newly required
symbols are added.

The original `embedded_syms` object is only 6908 bytes, with no spare space
before .eh_frame_hdr.  To fit all required symbols without touching adjacent
sections, the script patches two AArch64 instructions in the loader's table
parser: strtoull's base changes from 0 to 16 (omitting `0x` prefixes), and the
parsed address is ORed with 0xffffffc000000000.  Tables can then store only
the low 32 bits (8 hex digits) of the target kernel address.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import struct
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
TARGET_FINGERPRINT_SYMBOLS = {
    "prepare_creds": 0xFFFFFFC0080E53C4,
    "commit_creds": 0xFFFFFFC0080E596C,
}

# Sequence in ksuload_run around its embedded_syms parser:
#   add x26, x0, #1
#   add x1, sp, #0x40
#   mov w2, wzr            <-- strtoull base argument
#   mov x0, x26
#   str xzr, [sp, #0x40]
#   bl  strtoull@plt
PARSER_BASE0_PATTERN = bytes.fromhex(
    "1a040091e1030191e2031f2ae0031aaaff2300f941040094"
)
# mov w2, #0x10 (AArch64 encoding 0x52800202, little-endian)
PARSER_BASE16_PATTERN = bytes.fromhex(
    "1a040091e103019102028052e0031aaaff2300f941040094"
)

# Sequence immediately after strtoull in ksuload_run:
#   ldr x8, [sp, #0x40]    ; endptr value
#   cbz x8, fail
#   cmp x8, x26            ; endptr == start?
#   b.eq fail
#   mov x25, x0            ; parsed address
#   cbz x0, fail
ADDR_PARSE_SEQUENCE = bytes.fromhex(
    "e82340f988fcffb41f011aeb40fcff54f90300aa00fcffb4"
)
# Replace `mov x25, x0` with `orr x25, x0, #0xffffffc000000000`
# (AArch64 encoding 0xb25a6419, little-endian).  The table then stores only the
# low 32 bits (8 hex digits) of addresses in the target kernel image range.
ADDR_PARSE_HIGH_BASE_SEQUENCE = bytes.fromhex(
    "e82340f988fcffb41f011aeb40fcff5419645ab200fcffb4"
)
TRUNCATED_ADDR_DIGITS = 8
ADDR_HIGH_BASE = 0xFFFFFFC000000000
ADDR_HIGH_MASK = 0xFFFFFFFF00000000
ADDR_LOW32_MASK = 0x00000000FFFFFFFF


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

    def symbol_file_offset(self, name: str) -> tuple[int, int, int]:
        matches = []
        for sym_name, shndx, value, size, _type, _bind in self.symbols():
            if sym_name != name:
                continue
            if shndx == SHN_UNDEF or shndx >= len(self.sections):
                continue
            sec = self.sections[shndx]
            if not (sec["addr"] <= value < sec["addr"] + sec["size"]):
                continue
            file_off = sec["offset"] + (value - sec["addr"])
            matches.append((file_off, shndx, size))
        if not matches:
            raise ValueError(f"{self.label}: symbol {name!r} has no file-backed section")
        if len(set(matches)) != 1:
            raise ValueError(f"{self.label}: symbol {name!r} is ambiguous: {matches}")
        file_off, shndx, size = matches[0]
        if size <= 0:
            raise ValueError(f"{self.label}: symbol {name!r} has invalid size {size}")
        sec = self.sections[shndx]
        if file_off + size > len(self.data) or file_off + size > sec["offset"] + sec["size"]:
            raise ValueError(f"{self.label}: symbol {name!r} exceeds its section")
        return matches[0]

    def load_segment_for_file_offset(self, file_off: int):
        for ph in self.program_headers:
            if ph["type"] != PT_LOAD:
                continue
            if ph["offset"] <= file_off < ph["offset"] + ph["filesz"]:
                return ph
        raise ValueError(f"{self.label}: file offset 0x{file_off:x} is not in a PT_LOAD segment")


def _parse_table_entry(
    line: str, context: str, high16: bool = False
) -> tuple[str, int]:
    parts = line.split()
    if len(parts) != 2 or not parts[0]:
        raise ValueError(f"{context}: malformed entry {line!r}")
    name, raw_addr = parts
    prefixed = raw_addr.lower().startswith("0x")
    digits = raw_addr[2:] if prefixed else raw_addr
    if not digits or any(c not in "0123456789abcdefABCDEF" for c in digits):
        raise ValueError(f"{context}: address is not hex: {line!r}")
    if high16 and (prefixed or len(digits) != TRUNCATED_ADDR_DIGITS):
        raise ValueError(
            f"{context}: expected {TRUNCATED_ADDR_DIGITS} bare hex digits: {line!r}"
        )
    addr = int(digits, 16)
    if high16:
        addr |= ADDR_HIGH_BASE
    if addr == 0:
        raise ValueError(f"{context}: zero address for {name}")
    return name, addr


def parse_embedded_table(blob: bytes, high16: bool = False) -> dict[str, int]:
    table: dict[str, int] = {}
    text = blob.decode("ascii")
    for lineno, line in enumerate(text.splitlines(), 1):
        if not line:
            continue
        name, addr = _parse_table_entry(
            line, f"embedded_syms line {lineno}", high16=high16
        )
        if name in table:
            raise ValueError(f"embedded_syms line {lineno}: duplicate symbol {name!r}")
        table[name] = addr
    return table


def load_target_symbols(path: Path) -> dict[str, int]:
    table: dict[str, int] = {}
    for lineno, raw_line in enumerate(path.read_text(encoding="ascii").splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        name, addr = _parse_table_entry(line, f"{path} line {lineno}")
        if name in table:
            raise ValueError(f"{path} line {lineno}: duplicate symbol {name!r}")
        table[name] = addr
    if not table:
        raise ValueError(f"{path}: no target symbols found")
    for name, expected in TARGET_FINGERPRINT_SYMBOLS.items():
        actual = table.get(name)
        if actual != expected:
            raise ValueError(
                f"{path}: target fingerprint mismatch for {name}: "
                f"got {actual if actual is None else hex(actual)}, "
                f"expected 0x{expected:x}"
            )
    return table


def load_cred_table(path: Path):
    data = bytearray(path.read_bytes())
    elf = ElfSections(data, str(path))
    file_off, _shndx, symbol_size = elf.symbol_file_offset("embedded_syms")
    object_end = file_off + symbol_size
    end = data.find(b"\0", file_off, object_end)
    if end < 0:
        raise ValueError(f"{path}: embedded_syms is not NUL-terminated")
    blob = bytes(data[file_off:end])
    high16 = parser_mode(data) == "base16-high32"
    table = parse_embedded_table(blob, high16=high16)
    return data, file_off, blob, table, object_end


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


def build_table_blob(symbols: dict[str, int], high16: bool = True) -> bytes:
    lines = []
    for name, addr in sorted(symbols.items()):
        if high16:
            if addr & ADDR_HIGH_MASK != ADDR_HIGH_BASE:
                raise ValueError(
                    f"target address for {name} is outside the expected kernel "
                    f"range: 0x{addr:x}"
                )
            lines.append(f"{name} {addr & ADDR_LOW32_MASK:08x}\n")
        else:
            lines.append(f"{name} {addr:x}\n")
    return "".join(lines).encode("ascii")


def parser_base_mode(data: bytes | bytearray) -> str:
    base0 = data.count(PARSER_BASE0_PATTERN)
    base16 = data.count(PARSER_BASE16_PATTERN)
    if base0 == 1 and base16 == 0:
        return "base0"
    if base0 == 0 and base16 == 1:
        return "base16"
    raise ValueError(
        "unexpected strtoull parser pattern in cred_slot_ksu "
        f"(base0 matches={base0}, base16 matches={base16})"
    )


def parser_high_base_enabled(data: bytes | bytearray) -> bool:
    original = data.count(ADDR_PARSE_SEQUENCE)
    patched = data.count(ADDR_PARSE_HIGH_BASE_SEQUENCE)
    if original == 1 and patched == 0:
        return False
    if original == 0 and patched == 1:
        return True
    raise ValueError(
        "unexpected parsed-address instruction sequence in cred_slot_ksu "
        f"(original matches={original}, high-base matches={patched})"
    )


def parser_mode(data: bytes | bytearray) -> str:
    base = parser_base_mode(data)
    high_base = parser_high_base_enabled(data)
    if base == "base0" and high_base:
        raise ValueError("high address base is enabled without base16 parser")
    if base == "base0":
        return "base0"
    return "base16-high32" if high_base else "base16"


def enable_compact_parser(data: bytearray) -> str:
    notes = []
    base = parser_base_mode(data)
    if base == "base0":
        offset = data.find(PARSER_BASE0_PATTERN)
        if offset < 0:
            raise ValueError("could not locate strtoull parser instruction")
        data[offset:offset + len(PARSER_BASE0_PATTERN)] = PARSER_BASE16_PATTERN
        notes.append(
            f"patched strtoull base at file offset 0x{offset + 8:x}"
        )
    else:
        notes.append("strtoull base already 16")

    if not parser_high_base_enabled(data):
        offset = data.find(ADDR_PARSE_SEQUENCE)
        if offset < 0:
            raise ValueError("could not locate parsed-address instruction")
        data[offset:offset + len(ADDR_PARSE_SEQUENCE)] = ADDR_PARSE_HIGH_BASE_SEQUENCE
        notes.append(
            f"patched high address base OR at file offset 0x{offset + 16:x}"
        )
    else:
        notes.append("high address base OR already enabled")

    if parser_mode(data) != "base16-high32":
        raise ValueError("failed to patch loader compact address parser")
    return "; ".join(notes)


def sha256_bytes(data: bytes | bytearray) -> str:
    return hashlib.sha256(data).hexdigest()


def write_text_atomic(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def verify_embedded_table(
    data: bytes | bytearray,
    file_off: int,
    object_end: int,
    required: set[str],
    target_symbols: dict[str, int] | None,
    expected_symbols: dict[str, int] | None = None,
) -> dict[str, int]:
    mode = parser_mode(data)
    high16 = mode == "base16-high32"
    end = data.find(b"\0", file_off, object_end)
    if end < 0:
        raise ValueError("embedded_syms is not NUL-terminated within its object")
    blob = bytes(data[file_off:end])
    table = parse_embedded_table(blob, high16=high16)

    addressed = [
        line.split()[1]
        for line in blob.decode("ascii").splitlines()
        if line.strip()
    ]
    prefixed = sum(1 for addr in addressed if addr.lower().startswith("0x"))
    if prefixed not in (0, len(addressed)):
        raise ValueError("embedded_syms mixes 0x-prefixed and bare hex addresses")
    if mode in ("base16", "base16-high32") and prefixed:
        raise ValueError("hex parser is enabled but table still uses 0x prefixes")
    if mode == "base0" and not prefixed:
        raise ValueError("table uses bare hex but loader parser base is still 0")
    if mode == "base16-high32" and any(
        len(addr) != TRUNCATED_ADDR_DIGITS for addr in addressed
    ):
        raise ValueError(
            "high-base parser is enabled but table does not use "
            f"{TRUNCATED_ADDR_DIGITS}-digit addresses"
        )

    missing = sorted(required - set(table))
    if missing:
        raise ValueError("embedded table is missing required symbols: " + ", ".join(missing))
    if expected_symbols is not None:
        mismatched = sorted(
            name for name in required if table.get(name) != expected_symbols[name]
        )
        if mismatched:
            raise ValueError("embedded table has wrong values for: " + ", ".join(mismatched))
    if target_symbols is not None:
        unknown = sorted(set(table) - set(target_symbols))
        if unknown:
            raise ValueError("embedded table has non-target symbols: " + ", ".join(unknown))
        wrong = sorted(
            name for name, addr in table.items() if target_symbols[name] != addr
        )
        if wrong:
            raise ValueError("embedded table disagrees with target map: " + ", ".join(wrong))
    return table



def make_report(
    cred_path: Path,
    module_path: Path,
    target_path: Path | None,
    target_sha256: str | None,
    required: list[str],
    old_table: dict[str, int],
    symbols: dict[str, int] | None,
    file_off: int,
    object_end: int,
    new_len: int | None,
    output_sha256: str | None,
    parser_note: str,
) -> str:
    lines = [
        f"cred_slot: {cred_path}",
        f"module: {module_path}",
    ]
    if target_path is not None:
        lines.append(f"target_symbols: {target_path}")
        lines.append(f"target_symbols_sha256: {target_sha256}")
        lines.append(
            "target_fingerprint: "
            f"prepare_creds=0x{TARGET_FINGERPRINT_SYMBOLS['prepare_creds']:x} "
            f"commit_creds=0x{TARGET_FINGERPRINT_SYMBOLS['commit_creds']:x}"
        )
    lines.extend(
        [
            f"required_symbols: {len(required)}",
            f"old_embedded_symbols: {len(old_table)}",
            f"embedded_syms_file_offset: 0x{file_off:x}",
            f"embedded_syms_object_end: 0x{object_end:x}",
            f"embedded_syms_object_size: {object_end - file_off}",
            f"parser: {parser_note}",
        ]
    )
    if new_len is not None:
        lines.append(f"new_table_bytes: {new_len}")
        lines.append(f"new_table_with_nul_end: 0x{file_off + new_len + 1:x}")
        lines.append(f"headroom_bytes: {object_end - (file_off + new_len + 1)}")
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
    parser.add_argument(
        "--target-symbols",
        type=Path,
        help="authoritative target symbol map (required when patching)",
    )
    parser.add_argument("--output", type=Path)
    parser.add_argument("--report", type=Path)
    parser.add_argument(
        "--verify-only",
        action="store_true",
        help="only verify the embedded symbol table against the module and target map",
    )
    args = parser.parse_args()

    if args.verify_only:
        undefined = load_module_undefined(args.module)
        required = sorted(set(undefined) | set(EXTRA_REQUIRED_SYMBOLS))
        data, file_off, _blob, table, object_end = load_cred_table(args.cred_slot)
        target_symbols = None
        target_sha256 = None
        if args.target_symbols:
            target_symbols = load_target_symbols(args.target_symbols)
            target_sha256 = sha256_bytes(args.target_symbols.read_bytes())
        verify_embedded_table(
            data,
            file_off,
            object_end,
            set(required),
            target_symbols,
        )
        parser_note = f"strtoull {parser_mode(data)}"
        report = make_report(
            args.cred_slot,
            args.module,
            args.target_symbols,
            target_sha256,
            required,
            table,
            None,
            file_off,
            object_end,
            None,
            sha256_bytes(data),
            parser_note,
        )
        if args.report:
            write_text_atomic(args.report, report)
        print(report, end="")
        print("PASS: cred_slot_ksu contains every required symbol at its authoritative address")
        return 0

    if not args.target_symbols:
        parser.error("--target-symbols is required unless --verify-only is used")
    if not args.output:
        parser.error("--output is required unless --verify-only is used")

    target_symbols = load_target_symbols(args.target_symbols)
    target_sha256 = sha256_bytes(args.target_symbols.read_bytes())
    data, file_off, _old_blob, old_table, object_end = load_cred_table(args.cred_slot)
    undefined = load_module_undefined(args.module)
    required = sorted(set(undefined) | set(EXTRA_REQUIRED_SYMBOLS))

    unknown_old = sorted(set(old_table) - set(target_symbols))
    if unknown_old:
        raise ValueError(
            "cred_slot has symbols absent from the target map: " + ", ".join(unknown_old)
        )
    wrong_old = sorted(
        name for name, addr in old_table.items() if target_symbols[name] != addr
    )
    if wrong_old:
        raise ValueError(
            "cred_slot target entries do not match the target map: " + ", ".join(wrong_old)
        )

    missing = sorted(set(required) - set(target_symbols))
    if missing:
        raise ValueError(
            "required symbols missing from the target map: " + ", ".join(missing)
        )

    symbols = {name: target_symbols[name] for name in required}
    new_blob = build_table_blob(symbols)
    end = file_off + len(new_blob) + 1  # include trailing NUL
    if end > object_end:
        raise ValueError(
            f"new embedded_syms table is too large: ends at 0x{end:x}, "
            f"embedded_syms object ends at 0x{object_end:x} "
            f"(need {end - object_end} fewer bytes)"
        )

    parser_note = enable_compact_parser(data)

    # In-place overwrite.  The loader stops at the first NUL; clear the rest of
    # the original embedded_syms object so no stale symbol text remains.
    data[file_off:end] = new_blob + b"\0"
    if end < object_end:
        data[end:object_end] = b"\0" * (object_end - end)

    verify_embedded_table(
        data,
        file_off,
        object_end,
        set(required),
        target_symbols,
        symbols,
    )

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
        args.target_symbols,
        target_sha256,
        required,
        old_table,
        symbols,
        file_off,
        object_end,
        len(new_blob),
        sha256_bytes(data),
        parser_note,
    )
    if args.report:
        write_text_atomic(args.report, report)
    print(report, end="")
    print("PASS: patched cred_slot_ksu embedded symbol table from authoritative target map")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:  # noqa: BLE001 - concise CLI failure
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
