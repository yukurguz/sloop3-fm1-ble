/* SPDX-License-Identifier: GPL-3.0-only */
ENTRY(launch)
MEMORY { slot (rwx) : ORIGIN = 0x01c70000, LENGTH = 0x8000 }
SECTIONS {
 .image : {
    KEEP(*(.boot)) *(.text*) *(.rodata*) *(.data*) *(.sdata*) . = ALIGN(4);
    packed_start = .; KEEP(*(.packed))
 } > slot
 .bss (NOLOAD) : { *(.bss*) *(.sbss*) *(COMMON) } > slot
 ASSERT(SIZEOF(.bss) == 0, "decoder uses uninitialized data")
 ASSERT(launch == ORIGIN(slot), "invalid loader entry")
}
