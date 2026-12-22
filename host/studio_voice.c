/* SPDX-License-Identifier: GPL-3.0-only
 * Offline TU. Reset private VOICE state only between complete renders. */
#include <string.h>
#include "../engine/voice.c"

void studio_reset_voice(void)
{
    vnz=0x2545f491u; /* initial breath-noise state */
}
