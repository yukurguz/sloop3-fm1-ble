#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Exercise generated WL82 IRQ handlers on the PC with fake registers and RX."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile


def function(source, signature):
    i = source.index(signature)
    return source[i:source.index('\n}', i) + 2] + '\n'


def generated(out, solo):
    fble = Path(os.environ.get('FBLE', '../fble'))
    env = dict(os.environ, S3_RF_BOOT='1', S3_RF_GATE='1', S3_RF_SOLO=str(solo))
    subprocess.run([sys.executable, 'ble/adapt.py', fble / 'optimist-ble/ble', out], check=True)
    subprocess.run([sys.executable, 'ble/rf_trace.py', fble / 'bsp-radio', out], env=env, check=True)
    return (out / 'ble_hw_wl82.c').read_text()


stubs = r'''
#include <stdint.h>
#include <assert.h>
#include <stdio.h>
#define BLE_CENTRAL 0
#define BLE_DIAG 0
#define BLE_DG(...) ((void)0)
#define ble_diag_ev(...) assert(s3_irq_stage == 6)
#define RING_PUBLISH() ((void)0)
#define HW_LINK 0
enum { HW_OFF, HW_ADV, HW_CONN };
static struct { unsigned state, rx_next, rx_seen, rx_any, win_wide, upd;
                uint16_t last_evt, wide_from; } drv;
static struct { unsigned rxbufcntl[2], evtcount; } cb;
#define CB (&cb)
static struct { uint32_t isr_t0, c3_seen; } hwd;
static struct { uint32_t events, isr_max_ticks; } ble_hw_stat;
static volatile uint32_t s3_irq_stage;
static volatile uint8_t s3_adv_events;
static uint32_t s3_adv_at, fm1_ble_crumb_irqs, now;
static int pending, rx, connect, counter, reads, acks, tails, cols, ends, receives;
static uint32_t fm1_ticks(void) { return now; }
static int fm1_ble_event_pending(int n) {
    assert(!n && s3_irq_stage == 2);
    ++reads;
    return pending;
}
static void fm1_ble_event_ack(int n) { assert(!n && s3_irq_stage == 2); ++acks; }
static int fm1_ble_rx_pending(int n) {
    assert(!n && s3_irq_stage == (drv.state == HW_ADV ? 3 : 4));
    return rx;
}
static void fm1_ble_rx_ack(int n) { assert(!n && (s3_irq_stage == 1 || s3_irq_stage == 3 || s3_irq_stage == 4)); }
static void hw_rx_service(void) {
    assert(s3_irq_stage == (drv.state == HW_ADV ? 3 : 4));
    if (connect) drv.state = HW_CONN;
    ++receives;
}
static void hw_rx_adv_late(void) { assert(s3_irq_stage == 3); hw_rx_service(); }
static void hw_rx_adv_isr(uint32_t t) { assert(t == now && s3_irq_stage == 1); }
static void hw_tx_service(void) { assert(0); }
static int fm1_ble_col_rd(int n, int col) {
    assert(!n && col == 3 && drv.state == HW_CONN && s3_irq_stage == 5);
    ++cols;
    return counter;
}
static void hw_instants(uint16_t n) { assert(n == counter - 1 && s3_irq_stage == 6); }
#define cb_window(...) assert(0)
#define fm1_ble_col_wr(...) assert(0)
#define cb_rfprio(...) assert(0)
static void ble_ll_hw_event_end(uint16_t n, int good) {
    assert(n == counter - 1 && !good && s3_irq_stage == 6);
    ++ends;
}
static void fm1_ble_event_tail(int n) { assert(!n && s3_irq_stage == 7); ++tails; }
'''

exercise = r'''
static void event(void) {
    int n = acks;
    uint32_t before = fm1_ble_crumb_irqs;
    ble_wl82_event_irq();
    assert(acks == n + 1 && tails == acks && !s3_irq_stage && fm1_ble_crumb_irqs == before + 1);
}
int main(void) {
    drv.state = HW_ADV;
    drv.last_evt = 0xffff;
    now = UINT32_MAX - 100;
    ble_wl82_rx_irq();
    assert(!s3_irq_stage && fm1_ble_crumb_irqs == 1);
    event();  /* spurious */
    assert(!s3_adv_events && reads == 1);
    pending = 1;
    event(); event(); /* duplicate timestamp */
    assert(s3_adv_events == 1 && reads == 3);
    now += 100000u * 60u;
    event(); /* timer wrap */
    assert(s3_adv_events == 2 && reads == 4);
    for (int i = 0; i < 70000; ++i) event();
    assert(s3_adv_events == 2 && reads == 4 && !cols && !ends && receives == acks);
    connect = 1;
    event(); /* late CONNECT_IND while handling ADV, zero column 3 */
    assert(drv.state == HW_CONN && cols == 1 && !ends);
    rx = 1; counter = 1;
    event(); event(); /* data and duplicate event */
    assert(cols == 3 && ends == 1 && receives == acks);
    rx = 0; counter = 2;
    event(); /* existing link, no pending RX */
    assert(cols == 4 && ends == 2 && receives + 1 == acks && reads == 4);
    drv.state = HW_ADV; rx = 1; s3_adv_events = 0;
    event(); /* early CONNECT_IND in pending RX */
    assert(drv.state == HW_CONN && cols == 5 && reads == 5);
    event();
    assert(cols == 6 && reads == 5);
    printf("PASS SOLO IRQ stages 0..7: %d EVENTs, RX, late/early connect, duplicate, wrap, no extra ADV reads after gate (PC stubs)\n", tails);
}
'''

with tempfile.TemporaryDirectory() as tmp:
    out = Path(tmp)
    gate = generated(out, 0)
    solo = generated(out, 1)
    # Removing only the new stores and short circuit must yield the exact Gate driver.
    lines = [line for line in solo.splitlines() if 's3_irq_stage =' not in line or
             line.strip() in ('s3_irq_stage = 0;', 's3_irq_stage = 1u;', 's3_irq_stage = 2u;')]
    assert '\n'.join(lines).replace('s3_adv_events < 2u && ', '') == gate.rstrip('\n')
    radio = Path('ble/live_radio.c').read_text()
    code = stubs + function(radio, 'static inline void s3_adv_seen(')
    for signature in ('static void hw_event_service(', 'static void hw_isr_end(',
                      'void ble_wl82_rx_irq(', 'void ble_wl82_event_irq('):
        code += function(solo, signature)
    exe = out / 'irq'
    subprocess.run(['cc', '-std=c11', '-O2', '-Wall', '-Wextra', '-Werror', '-fno-pie', '-no-pie',
                    '-fsanitize=address,undefined', '-fno-sanitize-recover=undefined',
                    '-x', 'c', '-', '-o', exe], input=code + exercise, text=True, check=True)
    subprocess.run([exe], check=True)
