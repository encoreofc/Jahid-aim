# Static analysis tools (read-only, run in Termux with python3)

- `rtti_scan.py <elf> StrikerLogic PuckLogic ...`: finds RTTI names, `_ZTI` and vtables with their function slots.
- `got_check.py <elf>`: prints the relocation for the StrikerLogic constructor's GOT slot (0x27ad758).

Run with `python3 -I`. Output is static candidate information, not runtime-verified offsets.
