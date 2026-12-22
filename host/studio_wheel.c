/* SPDX-License-Identifier: GPL-3.0-only
 * Offline TU. Reset private WHEEL state only between complete renders. */
#include <string.h>
#include "../engine/wheel.c"

void studio_reset_wheel(void)
{
    memset(W,0,sizeof W);
}
