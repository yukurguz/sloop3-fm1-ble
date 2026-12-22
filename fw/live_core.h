/* SPDX-License-Identifier: GPL-3.0-only
 * The renderer may run while flash is closed. Store only aligned words
 * from RAM there. No function pointers, strings or waits in the trace.
 * Keep the worker's only write on a separate 32-byte line, including
 * from adjacent retained objects, irrespective of linker ordering. */
#pragma once
enum { VC_PICK=1, VC_SEND, VC_HALF, VC_WAIT, VC_STOP, VC_RETRY,
       VC_SINGLE, VC_BUSY, VC_JOIN, VC_COUNT };
enum { VW_RUN=1, VW_DONE };
static volatile struct {
    uint32_t main, held, pad[10];
    uint32_t worker, tail[11];
} bt_core __attribute__((section(".noinit.bt_core")));

/* CPU1 receives the block number through the checked mailbox. A single
 * store captures both the job and its phase. A previous job may have
 * finished, or the worker may not yet have seen this request. */
#define VOICE_MAIN(stage) (bt_core.main=(stage))
#define VOICE_WORKER(block,phase) (bt_core.worker=((block)<<2)|(phase))
#define VOICE_ARG gb_blocks
