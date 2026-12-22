/* SPDX-License-Identifier: GPL-3.0-only
 * Capture variant only, placed before fw/live.ld and fw/ram.ld.
 * This slot has the same protection as the radio extension. Call these
 * routines only after live_open has checked the CRC of the whole 32 KiB.
 * The codec's producer and mutable state stay in RAM, including its copy
 * of the filter coefficients. No DSP or interrupt uses the extension.
 */
SECTIONS {
  .capture : {
    *(.capture_far*)
    */live_train.o(.text* .rodata*)
    */live_transfer.o(.text* .rodata*)
    /* Called only from the verified LIVE session. Keep the boot reader,
     * generic serializer and preset loads in the normal near window. */
    */project.o(.text.project_set_* .text.project_live_* .text.scene_copy .text.scene_clamp)
    */capture_codec.o(.text.capture_init .text.capture_peek .text.capture_pop
                      .text.capture_count .rodata.capture_map)
    . = ALIGN(4);
  } > lslot
}
INSERT BEFORE .live;

/* The smaller LCD tile frees 1920 B in boot RAM. The editor's receive,
 * reply and scratch frames remain distinct and retain BSS zeroing. */
SECTIONS {
  .capture_zero (NOLOAD) : {
    __capture_lo = .;
    */main.o(.bss.ed_raw .bss.ed_rx .bss.ed_tx)
    . = ALIGN(8);
  } > boot
}
INSERT BEFORE .live_zero;
