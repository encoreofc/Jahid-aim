// JahidAim root reader.
//
// Runs as uid 0 (spawned by the app via `su -c`). Takes a target pid and a
// path to offsets.json on argv. Finds the configured module in the target's
// memory map, resolves a pointer chain for the striker (and, once filled in,
// the coins), validates every intermediate pointer before dereferencing it,
// and writes one JSON line per sample to stdout for the app to read.
//
// Every build-dependent number (module name, offsets, stride, count) comes
// only from offsets.json. If that file still says "status": "unknown" for
// a field, this program refuses to guess and reports offsets_unset instead
// of reading garbage. There is no fallback table of "likely" offsets here.

#include <cctype>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cstdint>
#include <cmath>
#include <string>
#include <vector>
#include <fstream>
#include <sstream>
#include <unistd.h>
#include <sys/uio.h>
#include <sys/types.h>
#include <csignal>

namespace {

volatile sig_atomic_t g_stop = 0;
void on_signal(int) { g_stop = 1; }

// ---- very small JSON reading, just enough for our own flat schema --------
// We do not pull in a JSON library for a single-file root helper; this is
// not a general parser and must not be reused for anything else.

std::string slurp(const std::string& path) {
    std::ifstream f(path);
    if (!f.is_open()) return {};
    std::stringstream ss;
    ss << f.rdbuf();
    return ss.str();
}

// Finds "key": <value> and returns the raw value text (string without quotes,
// or number text). Returns empty string if the key is absent.
std::string json_field(const std::string& doc, const std::string& key) {
    std::string needle = "\"" + key + "\"";
    size_t pos = doc.find(needle);
    if (pos == std::string::npos) return {};
    pos = doc.find(':', pos);
    if (pos == std::string::npos) return {};
    pos++;
    while (pos < doc.size() && (doc[pos] == ' ' || doc[pos] == '\t' || doc[pos] == '\n')) pos++;
    if (pos >= doc.size()) return {};
    if (doc[pos] == '"') {
        size_t end = doc.find('"', pos + 1);
        if (end == std::string::npos) return {};
        return doc.substr(pos + 1, end - pos - 1);
    }
    size_t end = pos;
    while (end < doc.size() && (isdigit(static_cast<unsigned char>(doc[end])) || doc[end] == '-' || doc[end] == 'x' ||
           (doc[end] >= 'a' && doc[end] <= 'f') || (doc[end] >= 'A' && doc[end] <= 'F')))
        end++;
    return doc.substr(pos, end - pos);
}

bool parse_int_array(const std::string& doc, const std::string& key, std::vector<int64_t>& out) {
    std::string needle = "\"" + key + "\"";
    size_t pos = doc.find(needle);
    if (pos == std::string::npos) return false;
    pos = doc.find('[', pos);
    size_t end = doc.find(']', pos);
    if (pos == std::string::npos || end == std::string::npos) return false;
    std::string body = doc.substr(pos + 1, end - pos - 1);
    std::stringstream ss(body);
    std::string tok;
    out.clear();
    while (std::getline(ss, tok, ',')) {
        if (tok.find_first_not_of(" \t\n") == std::string::npos) continue;
        out.push_back(strtoll(tok.c_str(), nullptr, 0));
    }
    return true;
}

int64_t parse_int(const std::string& s, int64_t def) {
    if (s.empty()) return def;
    return strtoll(s.c_str(), nullptr, 0);
}

// ---- module + memory -------------------------------------------------------

// A configured module ending in '*' matches by file-name prefix (the engine
// file name carries a build-specific suffix); otherwise the name must match exactly.
bool module_matches(const std::string& line, const std::string& module_name) {
    size_t sp = line.find_last_of(" \t");
    std::string path = (sp == std::string::npos) ? line : line.substr(sp + 1);
    size_t sl = path.find_last_of('/');
    std::string base = (sl == std::string::npos) ? path : path.substr(sl + 1);
    if (!module_name.empty() && module_name.back() == '*')
        return base.compare(0, module_name.size() - 1, module_name, 0, module_name.size() - 1) == 0;
    return base == module_name;
}

bool find_module_range(pid_t pid, const std::string& module_name,
                        uintptr_t& start, uintptr_t& end) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    std::ifstream f(path);
    if (!f.is_open()) return false;
    std::string line;
    bool found = false;
    uintptr_t first_start = 0, last_end = 0;
    while (std::getline(f, line)) {
        if (!module_matches(line, module_name)) continue;
        uintptr_t s = 0, e = 0;
        if (sscanf(line.c_str(), "%lx-%lx", &s, &e) != 2) continue;
        if (!found) { first_start = s; found = true; }
        last_end = e;
    }
    if (!found) return false;
    start = first_start;
    end = last_end;
    return true;
}

// Android arm64 heap pointers may carry a tag in the top byte (TBI). Strip it
// before validating or dereferencing. Assumption, not yet confirmed on the
// target device: harmless for untagged pointers.
inline uintptr_t untag(uintptr_t p) { return p & 0x00ff'ffff'ffff'ffffULL; }

bool process_alive(pid_t pid) { return kill(pid, 0) == 0 || errno == EPERM; }

bool read_mem(pid_t pid, uintptr_t addr, void* buf, size_t len) {
    if (addr < 0x1000) return false; // reject null-ish addresses outright
    struct iovec local{buf, len};
    struct iovec remote{reinterpret_cast<void*>(addr), len};
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    return n == static_cast<ssize_t>(len);
}

// Follows base -> *(base) -> *(.. + off) -> ... Every intermediate pointer
// must be non-null and look like a plausible userspace address; an invalid
// link aborts the whole chain (returns false) rather than reading on with a
// bad pointer.
bool resolve_chain(pid_t pid, uintptr_t base, const std::vector<int64_t>& offsets,
                    uintptr_t& out) {
    if (offsets.empty()) { out = base; return true; }
    uintptr_t cur = base;
    for (size_t i = 0; i + 1 < offsets.size(); ++i) {
        uintptr_t ptr = 0;
        if (!read_mem(pid, cur + static_cast<uintptr_t>(offsets[i]), &ptr, sizeof(ptr))) return false;
        ptr = untag(ptr);
        if (ptr < 0x1000 || ptr > 0x0000'7fff'ffff'ffffULL) return false; // plausible userspace VA on arm64
        cur = ptr;
    }
    out = cur + static_cast<uintptr_t>(offsets.back());
    return true;
}

struct Offsets {
    std::string game_package;
    std::string module;
    int64_t striker_base = 0;
    std::vector<int64_t> striker_chain;
    int64_t striker_x_off = 0;
    int64_t striker_y_off = 0;
    int64_t coin_list_base = 0;
    std::vector<int64_t> coin_list_chain;
    int64_t coin_stride = 0;
    int64_t coin_count = 0;
    int64_t coin_x_off = 0;
    int64_t coin_y_off = 0;
    bool valid = false;
    std::string why_invalid;
};

Offsets load_offsets(const std::string& path) {
    Offsets o;
    std::string doc = slurp(path);
    if (doc.empty()) { o.why_invalid = "offsets file not found or empty: " + path; return o; }

    std::string status = json_field(doc, "status");
    if (status != "ready") {
        o.why_invalid = "offsets.status is \"" + (status.empty() ? std::string("unknown") : status) +
                         "\", not \"ready\" — this build has not been confirmed yet";
        return o;
    }

    o.game_package = json_field(doc, "game_package");
    o.module = json_field(doc, "module");
    if (o.game_package.empty() || o.module.empty()) {
        o.why_invalid = "game_package or module missing";
        return o;
    }

    o.striker_base = parse_int(json_field(doc, "striker_base"), 0);
    parse_int_array(doc, "striker_chain", o.striker_chain);
    o.striker_x_off = parse_int(json_field(doc, "striker_x_off"), 0);
    o.striker_y_off = parse_int(json_field(doc, "striker_y_off"), 0);

    o.coin_list_base = parse_int(json_field(doc, "coin_list_base"), 0);
    parse_int_array(doc, "coin_list_chain", o.coin_list_chain);
    o.coin_stride = parse_int(json_field(doc, "coin_stride"), 0);
    o.coin_count = parse_int(json_field(doc, "coin_count"), 0);
    o.coin_x_off = parse_int(json_field(doc, "coin_x_off"), 0);
    o.coin_y_off = parse_int(json_field(doc, "coin_y_off"), 0);

    if (o.striker_chain.empty()) {
        o.why_invalid = "striker_chain is empty — nothing to resolve";
        return o;
    }

    o.valid = true;
    return o;
}

} // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: reader <pid> <offsets.json path>\n");
        return 1;
    }
    signal(SIGTERM, on_signal);
    signal(SIGINT, on_signal);

    pid_t pid = static_cast<pid_t>(atoi(argv[1]));
    Offsets off = load_offsets(argv[2]);
    if (!off.valid) {
        printf("{\"status\":\"offsets_unset\",\"reason\":\"%s\"}\n", off.why_invalid.c_str());
        fflush(stdout);
        return 2;
    }

    uintptr_t mod_start = 0, mod_end = 0;
    // The module may not be mapped yet (game still loading): keep waiting and
    // keep reporting, instead of exiting while the app says "waiting".
    while (!g_stop) {
        if (!process_alive(pid)) {
            printf("{\"status\":\"module_gone\"}\n");
            fflush(stdout);
            return 4;
        }
        if (find_module_range(pid, off.module, mod_start, mod_end)) break;
        printf("{\"status\":\"module_not_found\",\"module\":\"%s\"}\n", off.module.c_str());
        fflush(stdout);
        usleep(1000000);
    }
    if (g_stop) return 0;

    const unsigned char elf_magic[4] = {0x7f, 'E', 'L', 'F'};
    unsigned char magic[4] = {};
    if (!read_mem(pid, mod_start, magic, sizeof(magic)) || memcmp(magic, elf_magic, 4) != 0) {
        printf("{\"status\":\"module_bad_header\"}\n");
        fflush(stdout);
        return 5;
    }
    if (off.striker_base < 0 || static_cast<uintptr_t>(off.striker_base) >= mod_end - mod_start) {
        printf("{\"status\":\"offsets_out_of_module\"}\n");
        fflush(stdout);
        return 6;
    }

    int bad_reads = 0;
    const int max_consecutive_bad_reads = 90; // ~3s at 30Hz before we give up and say so

    while (!g_stop) {
        uintptr_t s2 = 0, e2 = 0;
        if (!find_module_range(pid, off.module, s2, e2) || s2 != mod_start) {
            printf("{\"status\":\"module_gone\"}\n");
            fflush(stdout);
            break;
        }

        uintptr_t striker_obj = 0;
        bool ok = resolve_chain(pid, mod_start + static_cast<uintptr_t>(off.striker_base),
                                 off.striker_chain, striker_obj);
        float sx = 0.f, sy = 0.f;
        if (ok) {
            ok = read_mem(pid, striker_obj + static_cast<uintptr_t>(off.striker_x_off), &sx, sizeof(sx)) &&
                 read_mem(pid, striker_obj + static_cast<uintptr_t>(off.striker_y_off), &sy, sizeof(sy));
        }
        if (!ok || !std::isfinite(sx) || !std::isfinite(sy) ||
            std::fabs(sx) > 1e6f || std::fabs(sy) > 1e6f) {
            if (++bad_reads > max_consecutive_bad_reads) {
                printf("{\"status\":\"stale\"}\n");
                fflush(stdout);
                bad_reads = 0;
            }
            usleep(33000);
            continue;
        }
        bad_reads = 0;

        printf("{\"status\":\"ok\",\"striker\":{\"x\":%.4f,\"y\":%.4f}}\n", sx, sy);
        fflush(stdout);
        usleep(33000); // ~30 Hz, matched to the overlay's redraw rate
    }
    return 0;
}
