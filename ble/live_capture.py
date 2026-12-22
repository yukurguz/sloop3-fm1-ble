# SPDX-License-Identifier: GPL-3.0-only
"""Add the optional audio characteristic to the generated LIVE stack.

Runs after adapt.py on a private build directory. Fail on drift in the pinned
stack. The older PHONE and standard LIVE images retain their original tables.
"""
from pathlib import Path
from uuid import UUID
import sys


def once(s, before, after):
    if s.count(before) != 1:
        raise ValueError("Unexpected generated BLE source: " + before)
    return s.replace(before, after)


out = Path(sys.argv[1])
p = out / 'ble_att.c'
s = p.read_text()
octets = UUID('fa13e003-2a54-49d6-91c7-8c11aa35f458').bytes[::-1]
uuid = ','.join('0x%02x' % v for v in octets)
s = once(s, 'H_MIDI_IO, H_MIDI_CCC, H_LAST = H_MIDI_IO',
         'H_MIDI_IO, H_AUDIO_D, H_AUDIO, H_AUDIO_CCC, '
         'H_MIDI_CCC = H_AUDIO_CCC, H_LAST = H_AUDIO_CCC')
s = once(s, 'static const uint8_t V_MIDI_D[]',
         'static const uint8_t V_AUDIO_D[] = {0x10,H_AUDIO,0,' + uuid + '};\n'
         'static const uint8_t V_MIDI_D[]')
s = once(s, '    {0, A_R | A_W | A_128, 0, 0},', '''    {0, A_R | A_W | A_128, 0, 0},
    {0x2803, A_R, 19, V_AUDIO_D},
    {0, A_128, 0, 0},
    {0x2902, A_R | A_W, 2, 0},''')
for op in ('ble_eq(u, ', 'ble_cpy(batt.buf + k + 2u, '):
    s = once(s, op + 'ATT_UUID_MIDI_IO, 16)',
             op + 'h == H_AUDIO ? V_AUDIO_D + 3 : ATT_UUID_MIDI_IO, 16)')

# The notification CCCD belongs exclusively to AUDIO. Do not invoke the
# vendor's MIDI connection callback here: it would invalidate the LIVE PIN,
# in-flight request and epoch. Only notify (bit 0) and disabled are valid.
start = s.index('        uint8_t was = batt.ccc_midi;')
end = s.index('\n    }\n    return 0;', start)
s = once(s, s[start:end], '''        if (v[0] > 1u || v[1]) return 0x13; /* Value Not Allowed */
        batt.ccc_midi = v[0];
        if (!v[0]) audio_drop();''')
s = once(s, '        batt.buf[0] = 0x03;',
         '        if (batt.mtu < BLE_ATT_MTU_MAX) audio_drop();\n'
         '        batt.buf[0] = 0x03;')
p.write_text(s)

# Keep the existing LL control queue, L2CAP ring and all retransmission and
# ACK handling. Only load an audio frame when both ordinary queues are empty.
# The data length is rechecked on dequeue before the frame reaches DMA.
p = out / 'ble_ll.c'
s = p.read_text()
s = once(s, '''    } else
        return 0;
    if (bll.ctrl_n || ll_data_ready())''',
         '''    } else if (audio_queued())
        n = audio_dequeue(pdu);
    else
        return 0;
    if (bll.ctrl_n || ll_data_ready() || audio_queued())''')
s = once(s, 'return bll.state == LL_CONN && (bll.ctrl_n || ll_data_ready());',
         'return bll.state == LL_CONN && (bll.ctrl_n || ll_data_ready() || audio_queued());')
s = once(s, '    bll.len_done = 1;\n    ble_hw_set_lengths',
         '    if (bll.max_tx < BLE_LL_MAX_OCTETS) audio_drop();\n'
         '    bll.len_done = 1;\n    ble_hw_set_lengths')
s = once(s, '    bll.acked++;', '    bll.acked++;\n    audio_ack(bll.acked);')
s = once(s, '        bll.term_rx = 1;', '        audio_drop();\n        bll.term_rx = 1;')
p.write_text(s)
