/* SPDX-License-Identifier: GPL-3.0-only
 * Keep the linked window code at precisely its old address. Small helpers
 * occupy spare entry space. The rest of the decoder follows .xcode. */
ENTRY(_xip)
MEMORY { xip (rx) : ORIGIN = 0x02000120, LENGTH = 0x452E0 }
SECTIONS {
  .stub : { KEEP(*(.stub)) KEEP(*(.stubc)) } > xip
  ASSERT(. <= 0x020003fc, "LIVE helpers overlap the XIP application")
  .xcode 0x02000400 : { KEEP(*(.xcode)) } > xip
  .decoder : { *(.text*) *(.rodata*) . = ALIGN(4); } > xip
  .payload : { . = ALIGN(4); KEEP(*(.payload)) } > xip
  __payload_words = (__payload_end - __payload_start) / 4;
  ASSERT(__payload_end <= 0x02045400, "LIVE payload overlaps sample bank")
  .writable : { *(.bss*) *(.data*) *(.sdata*) *(.sbss*) *(COMMON) } > xip
  ASSERT(SIZEOF(.writable) == 0, "LIVE decoder must have no global storage")
}
