#!/usr/bin/env python3
# Read-only. Prints the RELATIVE relocation(s) for the GOT slot that
# StrikerLogic's constructor loads its vtable pointer from (0x27ad758 in
# libgame-CARROM ... Module-1498.so, build 19.7.0). Compares the addend with
# the candidate vtable VA 0x2732210.
# Usage: python3 -I tools/got_check.py <elf>
import struct, sys

data = open(sys.argv[1], 'rb').read()
e_shoff, = struct.unpack_from('<Q', data, 0x28)
e_shentsize, e_shnum = struct.unpack_from('<HH', data, 0x3A)
secs = [struct.unpack_from('<IIQQQQIIQQ', data, e_shoff + i * e_shentsize) for i in range(e_shnum)]
rela = next(s for s in secs if s[1] == 4 and s[3] == 0x7b7c8)  # SHT_RELA at .rela.dyn
targets = {0x27ad758: 'GOT slot used by StrikerLogic ctor'}
for i in range(rela[5] // 24):
    r_off, r_info, r_add = struct.unpack_from('<QQq', data, rela[4] + i * 24)
    if r_off in targets:
        print(f"slot 0x{r_off:x} ({targets[r_off]}): type={r_info & 0xffffffff} addend=0x{r_add:x}")
        print(f"addend == candidate vtable 0x2732210 ? {r_add == 0x2732210}")
        print(f"addend + 0x10 = 0x{r_add + 0x10:x}")
