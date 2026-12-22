/* SPDX-License-Identifier: GPL-3.0-only
 * LIVE only, supplied before fw/ram.ld. Keep the RAM entry, engine objects,
 * samples, project banks, bootloader and user data at their existing offsets.
 * .cold precedes .xtext in the normal XIP image. .live lives in a separate
 * 32 KiB slot (physical 0x97000), read only after checking its full CRC.
 * Both windows are unavailable during writes. tools/xipcheck.py follows
 * the audio/IRQ/flash roots across the final link, including both windows. */
MEMORY { lslot (rx) : ORIGIN = 0x02093000, LENGTH = 0x8000 }
SECTIONS {
  /* The editor workspace is smaller in LIVE. Assign that reclaimed
   * capacity once to the radio globals and store scratch; no runtime alias.
   * Moving the store scratch frees the full 8 KiB for the main stack in low. */
  .live_zero (NOLOAD) : {
    . = ALIGN(8);
    __live_lo = DEFINED(__capture_lo) ? __capture_lo : .;
    */live_radio.o(.bss.bb .bss.bll .bss.fm1_ble_pll_tbl)
    . = ALIGN(4);
    __live_hi = .;
    */store.o(.lowbss)
    . = ALIGN(32);
  } > boot
  /* pi32v2 direct branches span +/-4 MiB. Keep functions calling RAM
   * in the near window; calibration helpers use the far slot. */
  .live : {
    */live_radio.o(.xtext.radio.rodata* .xtext.radio.text.fm1_*)
    */live_transfer.o(.rodata*)
    /* TRAIN is reached only when live_on is true, after the slot CRC.
     * CAPTURE variants already select it in the first half of this slot. */
    */live_train.o(.text* .rodata*)
    . = ALIGN(4);
  } > lslot
  .cold : {
    *(.livext*)
    */live_radio.o(.xtext*)
    */live_transfer.o(.text*)
    /* Board setup and UI only. Keep the panel scan, USB, UART, all IRQs
     * and MIDI output in RAM, including ed_pump before the XIP guard. */
    */board.o(.text.lcd_* .text.spi_wait .text.time_init)
    */panel.o(.text.panel_map)
    */adc.o(.text.adc_init .text.adc_read)
    */cpu1.o(.text.cpu1_start .text.cpu1_core_id)
    */uart.o(.text.trs_midi_open)
    */irq.o(.text.irq_start .text.irq_timer .text.irq_start_with_radio .text.irq_reset_sources)
    */usb.o(.text.usb_audio_rate .text.usb_by_tick .text.usb_midi_open .text.usb_host_live)
    */panel.o(.text.panel_init .text.panel_raw* .text.panel_glow* .text.panel_ticking .text.panel_led .text.panel_keys
        .text.panel_buttons .text.to_ids .text.panel_*edges .text.panel_enc_take)
    */midi.o(.text.midi_cfg* .text.midi_track_of .text.midi_drum_in
        .text.midi_cc .text.mclk_init .text.mclk_pulse)
    */edproto.o(.text.ed_parse .text.ed_frame .rodata*)
    /* Editor and sequencer operations, never playback or ps_give. */
    */seq.o(.text.seq_set* .text.seq_undo .text.swap_pat .text.seq_redo .text.seq_step*
        .text.step_of .text.locks_drop .text.seq_clear .text.seq_copy .text.seq_lock_*
        .text.seq_ev_del .text.seq_pat_put .text.sort_ev .text.seq_mute .text.seq_fill*
        .text.seq_loop_ticks .text.seq_song_bar .text.seq_song_len_of .text.seq_song_set_pat .text.seq_div_name)
    */psound.o(.text.ps_take .text.ps_fill .text.ps_same .text.ps_copy .text.ps_write .text.ps_read)
    /* Initialisation and bank management, never a rendering callback. */
    */common.o(.text.gb_tables_init)
    */sound.o(.text.gb_patch_set .text.gb_patch_default .text.snd_init .text.snd_kill)
    */audio.o(.text.audio_start)
    */master.o(.text.master_init)
    */fx.o(.text.fx_init)
    */drum.o(.text.drum_syn_default .text.drum_syn_forget)
    */fm6.o(.text.fm6_user_set)
    */grain.o(.text.grain_forget)
    */sample.o(.text.smp_bank_set .text.smp_user_head_ok .text.smp_user_scan .text.smp_user_drop .text.smp_user_name)
    */slice.o(.text.slice_drop)
    */trackfx.o(.text.tfx_slicer_view)
    /* UI helpers referenced from window code. */
    */main.o(.text.put_* .text.fxv_apply .text.base_from_sound .text.keep_all .text.lay*
        .text.project_empty .text.punch_of_key .text.note_of_key
        .text.ev_step .text.gb_dlev .text.pat_used .text.is_va .text.drum_note_of_key
        .text.grp_of .text.group_of .text.pg_shown
        .text.theme_ok .text.ed_err .text.ed_send .text.ed_job
        .text.ed_w32 .text.ed_pd .text.ed_r32
        .text.ml_label .text.step_write .text.base_of_track .text.fm6_ptch .text.gb_dpack
        .text.fb_ok .text.shown_note .text.commit_trk
        .text.ps_keep .text.pg_walk)
    . = ALIGN(4);
  } > xip
  ASSERT(SIZEOF(.live) > 0, "the LIVE service is missing")
}
INSERT BEFORE .xtext;

/* TIMER5 can preempt either radio IRQ. Keep the 1 KiB interrupt stack
 * separate so the main stack can use the full 8 KiB available in low. */
SECTIONS {
  .live_ssp (NOLOAD) : {
    . = ALIGN(8);
    __live_ssp_lo = DEFINED(__wet_ssp_lo) ? __wet_ssp_lo : .;
    . += DEFINED(__wet_ssp_lo) ? 0 : 0x400;
    __live_ssp_hi = DEFINED(__wet_ssp_hi) ? __wet_ssp_hi : .;
  } > slot
}
INSERT AFTER .noinit;
