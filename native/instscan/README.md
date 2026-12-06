# instscan: live root scanner

Read-only. Uses `process_vm_readv`, so it needs root. It writes nothing to the game.

Build on the phone (Termux):
```bash
pkg install -y clang
clang++ -std=c++20 -O2 -o ~/instscan ~/storage/downloads/JahidAim/native/instscan/instscan.cpp
```

Find StrikerLogic candidates (vtable RVA 0x2732210, from the static analysis in `docs/`):
```bash
PID=$(su -c 'pidof com.miniclip.carrom' | cut -d' ' -f1)
su -c "$HOME/instscan find $PID libgame-CARROM 2732210"
```

Watch candidates while moving the striker:
```bash
su -c "$HOME/instscan watch $PID 25 ADDR1 ADDR2" > ~/watch.txt
```

Note: `su` may use a different HOME. If `$HOME` fails under `su`, use the full path `/data/data/com.termux/files/home/instscan`.
