/* SPDX-License-Identifier: GPL-3.0-only
 * PC diagnostic only. Link the one-shot RF replay at its real execution
 * address. The backing bytes are part of the CRC-bound LIVE extension.
 * No IRQ, reconnect, transfer, or other persistent code may call this. */
  .rfboot : {
    live_work = .;
    /* Separate selectors keep the boot entry distinct from the
     * live_work alias in disassembly and in the stack call graph. */
    */live_radio.o(.xtext.radio.text.fm1_ble_rf_* .xtext.radio.text.fm1_delay_us
        .xtext.radio.text.fm1_rf* .xtext.radio.text.fm1_bbp*)
    */live_radio.o(.rfinit)
    */live_radio.o(
        .xtext.radio.rodata.ble_rf_* .xtext.radio.rodata.fm1_rfc_*)
    . = ALIGN(4);
    __rf_end = .;
  } > boot AT> lslot
  __rf_load = LOADADDR(.rfboot);
  .rfpad (NOLOAD) : {
    . = live_work + 0x4248;
    __work_end = .;
  } > boot
  ASSERT(SIZEOF(.rfboot) > 0 && SIZEOF(.rfboot) <= 0x4248, "RF exceeds idle scratch")
  ASSERT(__rf_load == 0x02093000, "RF must be covered by the LIVE CRC")
