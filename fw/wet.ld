/* SPDX-License-Identifier: GPL-3.0-only
 * Only the optional seven-pair capture variant. The tile and pending
 * UI view share storage, freeing room below the normal application slot.
 * lcd_fill fully writes each DMA line before starting a transfer.
 * The reverb's local array has one checked read-only alias for the tap. */
SECTIONS {
  .wet_low (NOLOAD) : {
    __wet_ssp_lo = .;
    . += 0x400;
    __wet_ssp_hi = .;
    */board.o(.bss.line)
    . = ALIGN(0x200);
    __wet_rev_y = .;
    */fx.o(.lowbss)
    __wet_rev_end = .;
  } > low
  ASSERT(__wet_rev_y - __wet_ssp_hi == 0x200, "unexpected LCD scratch")
  ASSERT(__wet_rev_end - __wet_rev_y == 0x800, "unexpected effect scratch")
}
INSERT BEFORE .lowbss;
