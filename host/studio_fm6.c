/* SPDX-License-Identifier: GPL-3.0-only
 * Offline TU. Reset private FM6 state only between complete renders. */
#include <string.h>
#include "../engine/fm6.c"

void studio_reset_fm6(void)
{
    memset(LF,0,sizeof LF);
    memset(EF,0,sizeof EF);
}
