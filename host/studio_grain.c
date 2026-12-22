/* SPDX-License-Identifier: GPL-3.0-only
 * Offline TU. Reset private GRAIN state only between complete renders. */
#include <string.h>
#include "../engine/grain.c"

void studio_reset_grain(void)
{
    memset(SL,0,sizeof SL);
    memset(slot_trk,0,sizeof slot_trk);
    memset(slot_last,0,sizeof slot_last);
    next_tag=1;
}
