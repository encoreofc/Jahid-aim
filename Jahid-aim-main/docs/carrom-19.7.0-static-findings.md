# Carrom Pool 19.7.0 (versionCode 1498): static findings

Source: `libgame-CARROM-GooglePlay-Gold-Release-Module-1498.so` (52 791 696 bytes),
pulled from the installed app on the device. Static analysis only. Nothing below is
verified at runtime. These are candidates, not `offsets.json` values.

## Confirmed by file structure
- AArch64 ELF64 shared object, base 0 (VA = RVA), stripped (no `.symtab`).
- `.dynsym` holds almost no C++ names, so game classes are not exported.
- RTTI name strings exist: `StrikerLogic`, `PuckLogic`, `PocketLogic`, `UpgradeableStriker`, `InPlayPuckFilter`, and others.
- Each of StrikerLogic, PuckLogic and PocketLogic has one `_ZTI` and one vtable (`tools/rtti_scan.py`).

## StrikerLogic vtable (candidate meanings)
| Slot | Address | Static reading | Confidence |
|---|---|---|---|
| 0 | 0x194cd40 | destructor: sets vptr, destroys sub-object at +0x130 or pointer at +0x150 | high |
| 1 | 0x1ad1bc0 | deleting destructor | high |
| 2 | 0x189eaec | returns int at +0x8 | high |
| 3 | 0x189eb14 | returns double at +0x20 | high |
| 4 | 0x189eb1c | returns double at +0x30 | high |
| 5 | 0x1ad1a6c | sends int at +0x8 to a callback on other+0x50 (vtable +0x30) | medium |
| 6, 7 | 0x194bc68, 0x194bc6c | empty | high |
| 8 | 0x1ad1ae8 | update: calls 0x194bc70 with dt, handles start/stop of motion using flag +0x40 and float +0x178 | medium |
| 9 | 0x1ad1b60 | if int +0x44 == 3, sets byte +0x17c = 1 | low |
| 10 | 0x1ad1b9c | clears byte +0x17c | low |

## Position candidate
- 0x194bc70 writes a double vector at this+0x10: linear interpolation from +0x108 (t=0) to +0xf8 (t=1), with t = elapsed / duration.
- Elapsed +0x120 (double), duration +0x118 (double), delay timer +0x128 (double), flag +0x40 (byte).
- 0x189eaf4 returns the pair at +0x10 as (d0, d1), which suggests (x, y).
- Impact: positions are double, not float. `reader.cpp` currently reads float and must change if this holds.

## Open
- Vptr value stored by the constructor: GOT slot 0x27ad758 addend (run `tools/got_check.py`).
- Unknown callees: 0x194cd0c, 0x194cd30, 0x194bb54, 0x1ad2f84.
- Runtime confirmation: `native/instscan` find and watch on the device with root.
