/* SPDX-License-Identifier: GPL-3.0-only
 * Offline TU. Reset private PHYS state only between complete renders. */
#include <string.h>
#include "../engine/phys.c"

void studio_reset_phys(void)
{
    memset(SL,0,sizeof SL);
    next_tok=1;
}
