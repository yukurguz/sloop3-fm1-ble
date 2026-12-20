/* SPDX-License-Identifier: GPL-3.0-only */
ENTRY(radio_entry)
MEMORY { scratch (rwx) : ORIGIN = 0x01c59000, LENGTH = 0x17000 }
SECTIONS {
 .image : {
    KEEP(*(.radio_entry)) *(.text*) *(.ram_text*) *(.rodata*) *(.data*) *(.sdata*) . = ALIGN(4);
 } > scratch
 .bss (NOLOAD) : {
    . = ALIGN(8); __zero_start = .; *(.bss*) *(.sbss*) *(COMMON) *(.noinit*) . = ALIGN(8); __zero_end = .;
 } > scratch
 ASSERT(SIZEOF(.image) <= 0xd000, "would overwrite probabilities during decode")
 ASSERT(radio_entry == ORIGIN(scratch), "invalid radio entry point")
}
