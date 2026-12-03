#!/usr/bin/env python3
"""Validate the linked ARM image without pretending to execute it on hardware."""
import argparse
from pathlib import Path
import struct
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument("--elf", type=Path, required=True)
parser.add_argument("--bin", type=Path, required=True)
parser.add_argument("--hex", type=Path, required=True)
parser.add_argument("--nm", required=True)
args = parser.parse_args()


def require(condition, message):
    if not condition:
        raise SystemExit("FAIL: " + message)


elf = args.elf.read_bytes()
require(elf[:7] == b"\x7fELF\x01\x01\x01", "expected ELF32 little-endian image")
header = struct.unpack_from("<16sHHIIIIIHHHHHH", elf)
require(header[1] == 2 and header[2] == 40, "expected ARM executable")
entry, phoff, phsize, phcount = header[4], header[5], header[9], header[10]
symbols = {}
for line in subprocess.check_output([args.nm, "-n", str(args.elf)], text=True).splitlines():
    fields = line.split()
    if len(fields) == 3:
        symbols[fields[2]] = int(fields[0], 16)

binary = args.bin.read_bytes()
require(304 <= len(binary) <= 256 * 1024, "BIN exceeds Flash or misses vectors")
flash_start, flash_end = 0x08000000, 0x08040000
ram_start, ram_end = 0x20000000, 0x2000C000
vectors = struct.unpack_from("<76I", binary)
require(symbols["g_pfnVectors"] == flash_start, "vector table is not at Flash origin")
require(vectors[0] == ram_end and vectors[0] % 8 == 0, "initial stack pointer")
require(vectors[1] == (symbols["Reset_Handler"] | 1) == entry, "Thumb reset vector / entry")
require(vectors[15] == (symbols["SysTick_Handler"] | 1), "SysTick override was not linked")
reserved = {7, 8, 9, 10, 13}
for index, address in enumerate(vectors[1:], 1):
    if index in reserved:
        require(address == 0, f"reserved vector {index} must be zero")
    else:
        require(address & 1 and flash_start <= (address & ~1) < flash_end,
                f"invalid handler in vector {index}")

require(ram_start <= symbols["_sdata"] <= symbols["_edata"] <= symbols["_sbss"]
        <= symbols["_ebss"] <= symbols["_end"] <= symbols["_stack_limit"] < ram_end,
        "data, BSS or stack outside SRAM / overlapping")
require(symbols["_estack"] - symbols["_stack_limit"] == 2048, "stack reservation")
require(symbols["_sbss"] <= symbols["g_milliseconds"] < symbols["_ebss"], "millisecond counter in BSS")
require(symbols["_sbss"] <= symbols["g_heartbeat"] < symbols["_ebss"], "heartbeat in BSS")
for name, expected in (("g_boot_marker", 0x303CC001), ("SystemCoreClock", None)):
    require(symbols["_sdata"] <= symbols[name] < symbols["_edata"], name + " in .data")
    offset = symbols["_sidata"] - flash_start + symbols[name] - symbols["_sdata"]
    value = struct.unpack_from("<I", binary, offset)[0]
    if expected is not None:
        require(value == expected, "initialized data contents")
    else:
        require(value in (8_000_000, 120_000_000), "unexpected initial system clock")

load_segments = 0
for i in range(phcount):
    kind, offset, vaddr, paddr, filesz, memsz, flags, align = struct.unpack_from(
        "<IIIIIIII", elf, phoff + i * phsize)
    if kind != 1:
        continue
    load_segments += 1
    require(filesz <= memsz, "invalid ELF segment sizes")
    if memsz:
        require((flash_start <= vaddr and vaddr + memsz <= flash_end)
                or (ram_start <= vaddr and vaddr + memsz <= ram_end), "ELF segment outside memory")
    if filesz:
        require(flash_start <= paddr and paddr + filesz <= flash_end, "ELF load data outside Flash")
        require(binary[paddr - flash_start:paddr - flash_start + filesz]
                == elf[offset:offset + filesz], "ELF and BIN differ")
require(load_segments >= 2, "expected Flash and SRAM segments")

hex_bytes = {}
base = 0
eof = False
for line in args.hex.read_text().splitlines():
    require(not eof and line.startswith(":"), "HEX record after EOF or invalid prefix")
    record = bytes.fromhex(line[1:])
    require(len(record) == record[0] + 5 and sum(record) % 256 == 0, "HEX length/checksum")
    count, high, low, kind = record[:4]
    address, data = high * 256 + low, record[4:-1]
    if kind == 0:
        for i, byte in enumerate(data):
            target = base + address + i
            require(flash_start <= target < flash_end and target not in hex_bytes,
                    "HEX data outside Flash or duplicate address")
            hex_bytes[target] = byte
    elif kind == 1:
        eof = True
    elif kind == 4:
        base = int.from_bytes(data, "big") << 16
    elif kind == 5:
        require(int.from_bytes(data, "big") == entry, "HEX entry point differs from ELF")
    else:
        raise SystemExit(f"FAIL: unsupported HEX record {kind}")
require(eof and hex_bytes, "HEX missing EOF or data")
for address, byte in hex_bytes.items():
    require(address - flash_start < len(binary) and binary[address - flash_start] == byte,
            "HEX and BIN differ")
require(min(hex_bytes) == flash_start and max(hex_bytes) == flash_start + len(binary) - 1,
        "HEX and BIN extents differ")
print(f"PASS: ARM ELF, 76 vectors, 256 KiB Flash / 48 KiB SRAM bounds, 2 KiB stack,")
print(f"      .data initializers, ELF/BIN/HEX agreement ({len(binary)} bytes); hardware execution untested")
