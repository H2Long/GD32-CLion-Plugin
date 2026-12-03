#!/usr/bin/env python3
"""Convert the pinned vendor HD vector table to our GNU assembler startup."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
vendor = root / "third_party/gigadevice/CMSIS/GD/GD32F30x/Source/ARM/startup_gd32f30x_hd.s"
source = vendor.read_text()
prefix = source[:source.index("; <h> Stack Configuration")]
license_text = "\n".join(line.removeprefix(";") for line in prefix.splitlines())
start = source.index("__Vectors       DCD")
section = source[start:source.index("__Vectors_End\n", start)]
vectors = re.findall(r"\bDCD\s+(\w+)", section)
if len(vectors) != 76:
    raise SystemExit("Expected 76 words in the vendor HD vector table")
vectors[0] = "_estack"
text = license_text + """
/* GNU assembler adaptation of the vendor HD vector table.
 * Reset code initializes .data/.bss, VTOR, clocks/FPU, and the C runtime.
 * Stack size and memory bounds are supplied by ld/gd32f303cct6.ld.
 * Regenerate with: python3 scripts/generate_startup.py
 */
.syntax unified
.cpu cortex-m4
.fpu fpv4-sp-d16
.thumb

.section .isr_vector,"a",%progbits
.balign 512
.global g_pfnVectors
.global __Vectors
.type g_pfnVectors, %object
g_pfnVectors:
__Vectors:
"""
text += "".join("    .word " + vector + "\n" for vector in vectors)
text += r""".size g_pfnVectors, . - g_pfnVectors

.section .text.Reset_Handler,"ax",%progbits
.global Reset_Handler
.type Reset_Handler, %function
.thumb_func
Reset_Handler:
    ldr r0, =_sidata
    ldr r1, =_sdata
    ldr r2, =_edata
1:
    cmp r1, r2
    bcs 2f
    ldr r3, [r0], #4
    str r3, [r1], #4
    b 1b
2:
    ldr r1, =_sbss
    ldr r2, =_ebss
    movs r3, #0
3:
    cmp r1, r2
    bcs 4f
    str r3, [r1], #4
    b 3b
4:
    ldr r0, =0xE000ED08
    ldr r1, =g_pfnVectors
    str r1, [r0]
    dsb
    isb
    bl SystemInit
    dsb
    isb
    bl __libc_init_array
    bl main
5:
    b 5b
.size Reset_Handler, . - Reset_Handler

.section .text.Default_Handler,"ax",%progbits
.global Default_Handler
.type Default_Handler, %function
.thumb_func
Default_Handler:
    b .
.size Default_Handler, . - Default_Handler

/* Newlib __libc_init_array calls _init with -nostartfiles. */
.section .text._init,"ax",%progbits
.global _init
.type _init, %function
.thumb_func
_init:
    bx lr
.size _init, . - _init

.macro weak_handler name
    .weak \name
    .thumb_set \name, Default_Handler
.endm

"""
text += "".join("weak_handler " + vector + "\n" for vector in vectors[2:] if vector != "0")
text += '\n.section .note.GNU-stack,"",%progbits\n'
output = root / "startup/startup_gd32f30x_hd.S"
output.parent.mkdir(parents=True, exist_ok=True)
output.write_text(text)
print(output)
