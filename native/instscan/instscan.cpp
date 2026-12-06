// instscan: read-only live scanner (process_vm_readv, needs root).
//   instscan find  <pid> <module_substr> <vtable_rva_hex>
//       Finds the module base (first mapping at file offset 0, ELF magic checked),
//       then reports every 8-byte aligned value in writable anon/heap memory that
//       equals base + rva. Those are candidate object addresses (vptr).
//   instscan watch <pid> <seconds> <addr_hex> [addr_hex ...]
//       Samples each candidate object every 50 ms for <seconds> and prints a line
//       only when its fields change (t=<ms since start>).
// Nothing is written to the target process.
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>
#include <unistd.h>
#include <sys/uio.h>

namespace {

struct Region {
    uintptr_t start = 0, end = 0, file_off = 0;
    bool rw = false;
    std::string path;
};

bool read_mem(pid_t pid, uintptr_t addr, void* buf, size_t len) {
    iovec local{buf, len};
    iovec remote{reinterpret_cast<void*>(addr), len};
    return process_vm_readv(pid, &local, 1, &remote, 1, 0) == static_cast<ssize_t>(len);
}

std::vector<Region> read_maps(pid_t pid) {
    std::vector<Region> out;
    char p[64];
    snprintf(p, sizeof p, "/proc/%d/maps", pid);
    std::ifstream f(p);
    std::string line;
    while (std::getline(f, line)) {
        std::istringstream is(line);
        std::string range, perms, off, dev, inode, path;
        is >> range >> perms >> off >> dev >> inode;
        std::getline(is >> std::ws, path);
        auto dash = range.find('-');
        if (dash == std::string::npos) continue;
        Region r;
        r.start = strtoull(range.substr(0, dash).c_str(), nullptr, 16);
        r.end = strtoull(range.substr(dash + 1).c_str(), nullptr, 16);
        r.file_off = strtoull(off.c_str(), nullptr, 16);
        r.rw = perms.size() >= 2 && perms[0] == 'r' && perms[1] == 'w';
        r.path = path;
        out.push_back(r);
    }
    return out;
}

int cmd_find(pid_t pid, const std::string& mod, uintptr_t rva) {
    auto regs = read_maps(pid);
    uintptr_t base = 0;
    for (const auto& r : regs) {
        if (r.file_off == 0 && r.path.find(mod) != std::string::npos) { base = r.start; break; }
    }
    unsigned char mag[4] = {};
    if (!base || !read_mem(pid, base, mag, 4) || memcmp(mag, "\x7f" "ELF", 4) != 0) {
        printf("module base not found or ELF magic mismatch (base=0x%lx)\n", (unsigned long)base);
        return 1;
    }
    const uintptr_t target = base + rva;
    printf("module base=0x%lx  vptr target=0x%lx\n", (unsigned long)base, (unsigned long)target);

    constexpr size_t CH = 1u << 20;
    std::vector<unsigned char> buf(CH + 8);
    size_t hits = 0, skipped = 0;
    for (const auto& r : regs) {
        if (!r.rw) continue;
        bool anon = r.path.empty() || r.path.rfind("[anon", 0) == 0 || r.path == "[heap]";
        if (!anon) continue;
        for (uintptr_t a = r.start; a < r.end; a += CH) {
            size_t len = std::min<uintptr_t>(CH + 8, r.end - a);
            if (!read_mem(pid, a, buf.data(), len)) { ++skipped; continue; }
            size_t lim = std::min(len, CH);
            for (size_t i = 0; i + 8 <= len && i < lim; i += 8) {
                uint64_t v;
                memcpy(&v, &buf[i], 8);
                if (v == target) {
                    printf("candidate object 0x%lx\n", (unsigned long)(a + i));
                    ++hits;
                }
            }
        }
    }
    printf("done: %zu candidate(s), %zu unreadable chunk(s)\n", hits, skipped);
    return 0;
}

int cmd_watch(pid_t pid, int seconds, const std::vector<uintptr_t>& addrs) {
    using clock = std::chrono::steady_clock;
    const auto t0 = clock::now();
    const auto end = t0 + std::chrono::seconds(seconds);
    std::vector<std::string> last(addrs.size());
    while (clock::now() < end) {
        for (size_t k = 0; k < addrs.size(); ++k) {
            const uintptr_t a = addrs[k];
            unsigned char b[0x180];
            char line[320];
            if (!read_mem(pid, a, b, sizeof b)) {
                snprintf(line, sizeof line, "0x%lx unreadable", (unsigned long)a);
            } else {
                uint64_t vptr; int32_t i8, state; uint8_t f40, f17c;
                double x, y, f20, f30;
                memcpy(&vptr, b + 0x00, 8);
                memcpy(&i8, b + 0x08, 4);
                memcpy(&x, b + 0x10, 8);
                memcpy(&y, b + 0x18, 8);
                memcpy(&f20, b + 0x20, 8);
                memcpy(&f30, b + 0x30, 8);
                memcpy(&f40, b + 0x40, 1);
                memcpy(&state, b + 0x44, 4);
                memcpy(&f17c, b + 0x17c, 1);
                snprintf(line, sizeof line,
                         "0x%lx vptr=0x%lx i8=%d pos=(%.4f, %.4f) +20=%.4f +30=%.4f flag40=%u state44=%d flag17c=%u",
                         (unsigned long)a, (unsigned long)vptr, i8, x, y, f20, f30, f40, state, f17c);
            }
            if (last[k] != line) {  // log only changes, keeps a whole match small
                last[k] = line;
                long ms = (long)std::chrono::duration_cast<std::chrono::milliseconds>(clock::now() - t0).count();
                printf("t=%ldms %s\n", ms, line);
            }
        }
        fflush(stdout);
        usleep(50000);
    }
    return 0;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 4) {
        fprintf(stderr, "usage:\n  %s find <pid> <module_substr> <vtable_rva_hex>\n"
                        "  %s watch <pid> <seconds> <addr_hex> [addr_hex ...]\n", argv[0], argv[0]);
        return 2;
    }
    pid_t pid = static_cast<pid_t>(atoi(argv[2]));
    std::string cmd = argv[1];
    if (cmd == "find" && argc == 5) {
        return cmd_find(pid, argv[3], strtoull(argv[4], nullptr, 16));
    }
    if (cmd == "watch" && argc >= 5) {
        int seconds = atoi(argv[3]);
        if (seconds <= 0 || seconds > 3600) { fprintf(stderr, "bad seconds\n"); return 2; }
        std::vector<uintptr_t> addrs;
        for (int i = 4; i < argc; ++i) addrs.push_back(strtoull(argv[i], nullptr, 16));
        return cmd_watch(pid, seconds, addrs);
    }
    fprintf(stderr, "bad arguments\n");
    return 2;
}
