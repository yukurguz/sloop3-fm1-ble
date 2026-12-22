/* SPDX-License-Identifier: GPL-3.0-only
 * Calls from .capture to RAM would exceed the +/-4 MiB pi32v2 branch
 * range. These tail jumps from near XIP preserve rets and all arguments.
 * Only the live_transfer.o dispatcher is redirected here. */
	.section .xtext.capture,"ax"
	.balign 2
	.globl capture_memcpy
	.type capture_memcpy,@function
capture_memcpy:
	goto memcpy
	.size capture_memcpy,.-capture_memcpy

	.globl capture_memset
	.type capture_memset,@function
capture_memset:
	goto memset
	.size capture_memset,.-capture_memset
