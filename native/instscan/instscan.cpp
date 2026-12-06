// instscan: read-only live scanner (process_vm_readv, needs root).
//   instscan find  <pid> <module_hint> <vtable_rva_hex>
//       Finds the module by its ELF header in memory, not by path: every readable mapping
//       whose first bytes are an ELF64 shared object with PT_LOAD segments is a candidate.
//       The largest one (or the one whose path contains <module_hint>) is taken as the module
//       base, then reports every 8-byte aligned value in writable anon/heap memory that equals
//       base + rva. Those are candidate object addresses (vptr).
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
    bool readable = false;
    std::string perms;
    std::string path;
};

struct ElfHit {
    uintptr_t base = 0;
    uint64_t image_size = 0;
    uint16_t phnum = 0;
    const Region* region = nullptr;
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
        r.readable = !perms.empty() && perms[0] == 'r';
        r.perms = perms;
        r.path = path;
        out.push_back(r);
    }
    return out;
}

// Reads the ELF64 header and program headers at `base`. Accepts only a shared object
// (ET_DYN, little-endian, 64-bit) that has at least one PT_LOAD segment.
bool read_elf_module(pid_t pid, uintptr_t base, uint16_t& phnum_out, uint64_t& image_out) {
    unsigned char eh[64];
    if (!read_mem(pid, base, eh, sizeof eh)) return false;
    if (memcmp(eh, "\x7f" "ELF", 4) != 0) return false;
    if (eh[4] != 2 || eh[5] != 1) return false;  // ELFCLASS64, ELFDATA2LSB

    uint16_t e_type, e_phentsize, e_phnum;
    uint64_t e_phoff;
    memcpy(&e_type, eh + 16, 2);
    memcpy(&e_phoff, eh + 32, 8);
    memcpy(&e_phentsize, eh + 54, 2);
    memcpy(&e_phnum, eh + 56, 2);
    if (e_type != 3 /* ET_DYN */ || e_phentsize != 56 || e_phnum == 0 || e_phnum > 64) return false;

    uint64_t image_end = 0;
    int loads = 0;
    for (uint16_t i = 0; i < e_phnum; ++i) {
        unsigned char ph[56];
        if (!read_mem(pid, base + static_cast<uintptr_t>(e_phoff) + i * 56u, ph, sizeof ph)) return false;
        uint32_t p_type;
        uint64_t p_vaddr, p_memsz;
        memcpy(&p_type, ph + 0, 4);
        memcpy(&p_vaddr, ph + 16, 8);
        memcpy(&p_memsz, ph + 40, 8);
        if (p_type == 1 /* PT_LOAD */) {
            ++loads;
            if (p_vaddr + p_memsz > image_end) image_end = p_vaddr + p_memsz;
        }
    }
    if (loads == 0) return false;
    phnum_out = e_phnum;
    image_out = image_end;
    return true;
}

int cmd_find(pid_t pid, const std::string& hint, uintptr_t rva) {
    const auto regs = read_maps(pid);

    // Every readable mapping whose first bytes are an ELF shared object is a candidate.
    std::vector<ElfHit> hits;
    for (const auto& r : regs) {
        if (!r.readable) continue;
        ElfHit h;
        if (read_elf_module(pid, r.start, h.phnum, h.image_size)) {
            h.base = r.start;
            h.region = &r;
            hits.push_back(h);
        }
    }
    if (hits.empty()) {
        printf("no ELF shared object found in /proc/%d/maps memory\n", pid);
        return 1;
    }

    for (const auto& h : hits) {
        printf("elf: base=0x%lx image=0x%lx phnum=%u perms=%s off=0x%lx path=%s\n",
               (unsigned long)h.base, (unsigned long)h.image_size, (unsigned)h.phnum,
               h.region->perms.c_str(), (unsigned long)h.region->file_off, h.region->path.c_str());
    }

    // Prefer a candidate whose path contains the hint; otherwise take the largest image.
    const ElfHit* best = nullptr;
    for (const auto& h : hits) {
        if (!hint.empty() && h.region->path.find(hint) != std::string::npos) {
            if (!best || h.image_size > best->image_size) best = &h;
        }
    }
    if (!best) {
        for (const auto& h : hits) {
            if (!best || h.image_size > best->image_size) best = &h;
        }
    }
    if (best->image_size < 0x1000000ULL) {
        printf("module base not chosen: largest ELF image is only 0x%lx bytes\n",
               (unsigned long)best->image_size);
        return 1;
    }

    const uintptr_t base = best->base;
    const uintptr_t target = base + rva;
    printf("module base=0x%lx  image=0x%lx  vptr target=0x%lx\n",
           (unsigned long)base, (unsigned long)best->image_size, (unsigned long)target);

    constexpr size_t CH = 1u << 20;
    std::vector<unsigned char> buf(CH + 8);
    size_t found = 0, skipped = 0;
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
                    ++found;
                }
            }
        }
    }
    printf("done: %zu candidate(s), %zu unreadable chunk(s)\n", found, skipped);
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
        fprintf(stderr, "usage:\n  %s find <pid> <module_hint> <vtable_rva_hex>\n"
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
