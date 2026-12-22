#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Add reset breadcrumbs to build-local copies only. No changes to RF values."""
from pathlib import Path
import os
import sys


def mark(text, line, phase):
    if text.count(line) != 1:
        raise ValueError(f'Unexpected BSP for phase {phase}: {line}')
    indent = line[:len(line) - len(line.lstrip())]
    return text.replace(line, f'{indent}fm1_ble_bc.gop = {phase}u;\n{line}')


def trace(bsp, out):
    if bsp.resolve() == out.resolve():
        raise ValueError('build directory required')
    early = os.environ.get('S3_RF_BOOT') == '1'
    gate = os.environ.get('S3_RF_GATE') == '1'
    solo = os.environ.get('S3_RF_SOLO') == '1'
    if solo and not (early and gate):
        raise ValueError('S3_RF_SOLO requires S3_RF_BOOT and S3_RF_GATE')
    (out / 'fm1_ble.h').write_bytes((bsp / 'fm1_ble.h').read_bytes())
    cal = (bsp / 'fm1_rf_cal.h').read_text()
    for phase, line in enumerate((
            '    r = fm1_rfc_rx_tune(c);',
            '    fm1_rfc_en_set(2);',
            '    r = fm1_rfc_txiq_tune(c);',
            '    fm1_rfc_d_wr(0x00, 3);                                  /* a test tone [M] */',
            '    fm1_rfc_adc_pp_tune();\n    c->abort = 0;',
            '    r = fm1_rfc_txlo_search(c, fm1_rfc_txlo_i);',
            '        r = fm1_rfc_txlo_search(c, fm1_rfc_txlo_q);',
            '    fm1_rfc_hp_close();',
            '    r = fm1_rfc_rxdc_tune(c);',
            '    fm1_rfc_hp_open();',
            '    fm1_rfc_record(c, x187);'), 101):
        cal = mark(cal, line, phase)
    if early:
        # Split the real 3.8.104 interval without changing any RF values.
        for phase, line in enumerate((
                '    fm1_rfc_d_wr(0x5F, 16);\n    fm1_rfc_d_wr(0x01, 20);',
                '    fm1_rfc_dp_wr(0x00, 62);\n    fm1_rfc_dp_wr(0x13, 30);',
                '    fm1_rfc_tx_neutral(c);\n    fm1_rfc_txlo_i(64);',
                '    fm1_rfc_txlo_i(64);\n    fm1_rfc_txlo_q(64);\n    fm1_ble_bc.gop = 105u;',
                '    fm1_rfc_txlo_q(64);\n    fm1_ble_bc.gop = 105u;'), 120):
            cal = mark(cal, line, phase)
        hw = out / 'ble_hw_wl82.c'
        code = hw.read_text()
        event = '    hw_event_service();\n    fm1_ble_event_tail(HW_LINK);'
        ack = '    fm1_ble_event_ack(HW_LINK);'
        if code.count(event) != 1 or code.count(ack) != 1:
            raise ValueError('unexpected event handler')
        if gate:
            head = '    fm1_ble_crumb_irqs++;'
            if code.count(head) != 2:
                raise ValueError('unexpected IRQ counters')
            for kind in ('rx', 'event'):
                lo = code.index('void ble_wl82_' + kind + '_irq(void)')
                i = code.index(head, lo)
                if i > code.index('\n}', lo):
                    raise ValueError('missing IRQ counter in ' + kind)
                code = code[:i] + f'    s3_irq_stage = {1 if kind == "rx" else 2}u;\n' + code[i:]
            end = 'static void hw_isr_end(uint32_t t0)\n{'
            if code.count(end) != 1:
                raise ValueError('missing IRQ exit')
            j = code.index('\n}', code.index(end))
            code = code[:j] + '\n    s3_irq_stage = 0;' + code[j:]
        adv = 'drv.state == HW_ADV && fm1_ble_event_pending(HW_LINK)'
        start = ack
        finish = event
        if solo:
            # IXEACDFT in crumb_report. Do not sample additional registers.
            # Once RF startup has been proved, go straight to EVENT ACK.
            adv = 's3_adv_events < 2u && ' + adv
            start += '\n    s3_irq_stage = drv.state == HW_ADV ? 3u : 4u;'
            # RX may accept CONNECT_IND inside this very EVENT. Mark the
            # connection-only column read after RX, not from the old state.
            col = '    c3 = (uint16_t)fm1_ble_col_rd(HW_LINK, 3);'
            if code.count(col) != 1:
                raise ValueError('unexpected connection event counter')
            code = code.replace(col, '    s3_irq_stage = 5u;\n' + col + '\n    s3_irq_stage = 6u;')
            finish = event.replace('\n', '\n    s3_irq_stage = 7u;\n')
        code = code.replace(ack, f'    int adv = {adv};\n' + start)
        hw.write_text(code.replace(event, finish + '\n    s3_adv_seen(adv, t0);'))
    (out / 'fm1_rf_cal.h').write_text(cal)
    rf = (bsp / 'fm1_ble_rf.h').read_text()
    if early:
        # This image enters with CLI. Never restore STI inside the burst.
        original = '    ie = fm1_icfg() & 0x200u;'
        if rf.count(original) != 1:
            raise ValueError('unexpected burst IRQ restore')
        rf = rf.replace(original, '    ie = 0; /* early bootstrap with interrupts disabled */')
    rf = mark(rf, '        fm1_rfc_trim_rc = fm1_rf_cal_trim(&fm1_rfc, fm1_rfc_x187);', 100)
    # The next RF tick recomputes gop from the operation counter, not gop.
    store = '            FM1_RF_REG(a) = v;\n            nt = rmw = 0;'
    if rf.count(store) != 1:
        raise ValueError('unexpected RF write')
    rf = rf.replace(store, '            if (fm1_ble_bc.gop == 111u && a == 0x1191Cu) fm1_ble_bc.gop = 112u;\n' + store)
    (out / 'fm1_ble_rf.h').write_text(rf)
    print('RF diagnostic: VM187 measurement substeps 100..112')


if __name__ == '__main__':
    trace(*map(Path, sys.argv[1:]))
