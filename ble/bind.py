# SPDX-License-Identifier: GPL-3.0-only
"""Export a small, explicit ABI from exactly the app that will load this module."""
from pathlib import Path
import subprocess,sys
tc,base=map(Path,sys.argv[1:])
sym={}
for ln in subprocess.check_output([tc/'llvm-nm','-S',base/'ram.elf'],text=True).splitlines():
    a=ln.split()
    if len(a)==4: sym[a[3]]=(int(a[0],16),int(a[1],16))
start,n=sym['fxmem']
if start>0x01c59000 or start+n<0x01c7a000:
    raise ValueError("module/decoder/IRQ stack no longer inside FX scratch")
exports="""crc32_ieee store_init flash_erase_start flash_program_start flash_busy flash_read flash_wait_idle store_proj_find store_proj_begin store_proj_give
store_step store_proj_abort project_load_from memcpy memcmp memset memmove
gfx_target gfx_fill gfx_finish gfx_text_c font_m lcd_tile_start lcd_tile_busy
panel_step panel_button_edges panel_enc_take panel_dark time_ticks time_wait_us irq_start irq_on irq_off""".split()
(base.parent/'imports.ld').write_text(''.join(f'{k} = 0x{sym[k][0]:x};\n' for k in exports))
print(f'FX scratch {start:#x}..{start+n:#x}, overlay and IRQ stack within bounds')
