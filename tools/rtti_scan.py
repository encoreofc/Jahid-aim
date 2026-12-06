#!/usr/bin/env python3
# Read-only static scan of an AArch64 ELF. For each class name given, finds the
# Itanium typeinfo name string, the _ZTI object pointing at it, the vtable
# pointing at that _ZTI, and the function slots that point into .text.
# Uses R_AARCH64_RELATIVE relocations (type 1027) for data pointers.
# Usage: python3 -I tools/rtti_scan.py <elf> StrikerLogic PuckLogic ...
import struct, sys

R_AARCH64_RELATIVE = 1027
path = sys.argv[1]
classes = sys.argv[2:]
data = open(path, 'rb').read()
assert data[:4] == b'\x7fELF' and data[4] == 2 and data[5] == 1, 'not ELF64 little-endian'

e_shoff, = struct.unpack_from('<Q', data, 0x28)
e_shentsize, e_shnum, e_shstrndx = struct.unpack_from('<HHH', data, 0x3A)
secs = []
for i in range(e_shnum):
    f = struct.unpack_from('<IIQQQQIIQQ', data, e_shoff + i * e_shentsize)
    secs.append(dict(name=f[0], type=f[1], addr=f[3], off=f[4], size=f[5]))
strtab = secs[e_shstrndx]['off']
for s in secs:
    end = data.index(b'\0', strtab + s['name'])
    s['name_s'] = data[strtab + s['name']:end].decode('latin1')

def off_to_va(off):
    for s in secs:
        if s['addr'] and s['type'] != 8 and s['off'] <= off < s['off'] + s['size']:
            return s['addr'] + (off - s['off'])
    return None

text = next(s for s in secs if s['name_s'] == '.text')
def is_text(va):
    return text['addr'] <= va < text['addr'] + text['size']

rela = next(s for s in secs if s['name_s'] == '.rela.dyn')
slot_to_target = {}
target_to_slots = {}
for i in range(rela['size'] // 24):
    r_off, r_info, r_add = struct.unpack_from('<QQq', data, rela['off'] + i * 24)
    if r_info & 0xffffffff != R_AARCH64_RELATIVE:
        continue
    slot_to_target[r_off] = r_add
    target_to_slots.setdefault(r_add, []).append(r_off)

for cls in classes:
    tname = f"{len(cls)}{cls}".encode() + b'\0'
    pos = data.find(tname)
    if pos < 0:
        print(f"{cls}: name string not found")
        continue
    while pos >= 0:
        str_va = off_to_va(pos)
        print(f"{cls}: name string file_off=0x{pos:x} VA=0x{str_va:x}")
        for name_slot in target_to_slots.get(str_va, []):
            zti = name_slot - 8
            print(f"  _ZTI candidate VA=0x{zti:x}")
            for ti_slot in target_to_slots.get(zti, []):
                vt = ti_slot + 8
                funcs = []
                k = 0
                while k < 64:
                    tgt = slot_to_target.get(vt + 8 * k)
                    if tgt is None or not is_text(tgt):
                        break
                    funcs.append(tgt)
                    k += 1
                print(f"    vtable VA=0x{vt:x}, function slots: "
                      + (", ".join(f"0x{f:x}" for f in funcs) if funcs else "none"))
        pos = data.find(tname, pos + 1)
