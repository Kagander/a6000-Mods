/* a6kmods: on-camera installer for the ILCE-6000 3.21 Mods menu (Look, PhotonBin 6MP, PerfFix
 * test row) and PhotonBin 6MP. A native port of mods/a6000/mods_menu/mm_install.py and
 * mods/a6000/photon_bin_6mp/pb_install.py: the same regions, the same checks.
 *
 *   a6kmods probe | install | status | revert       (run as root, e.g. from Tweak's telnet shell)
 *
 * RAM-only: it writes im.elf's memory through /proc/<pid>/mem and nothing else. Every region is
 * checked against its expected original bytes first; each write is read back; any failure rolls
 * back what was written. A power cycle is stock.
 *
 * The payloads come relocatable from tools/gen_payloads.py (native/payloads.h): built once on the
 * host for nominal library bases, moved here to this boot's bases.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include "payloads.h"

/* ---- Mods menu (mm_install.py) ---- */
#define STATE_OFF      0x10e2c20u      /* libObj .bss tail, 64 B */
#define NODES_OFF      0x10e2c80u      /* libObj .bss tail, ends at 0x10e3000 */
#define NODES_END      0x10e3000u
#define WS_SLOT_OFF    0x10aaec0u
#define CAVE_OFF       0x1e300u        /* libptp r-x tail */
#define CAVE_END       0x1f000u
#define LOOK_OFF       0x9800u         /* libmprdummy rw page: Look state */
#define LOOK_SIZE      0x1f0u
#define TABLES_OFF     0x9a00u         /* LogC3 + S-Log2 tables */
#define PB_STATE_OFF   0x9d00u         /* PhotonBin state */
#define MPD_ZERO_FROM  0x963cu         /* that page is zero from here (the loader leaves file bytes before) */
#define VT_AP          0x452e80u
#define CC_NODE_VPTR   0x18f2d8u
#define CC_PROPS_ON    0x1bc9acu
#define CC_PROPS_OFF   0x1c755cu
#define PAGE_OFF       0x4c63b0u       /* menu tree 29, Setup page 6 */
#define MM_MAGIC       0x53444f4du
#define LOOK_MAGIC     0x4b4f4f4cu
#define LV_OFF         1u
#define NOPT           5
#define PK_OFF         0x204u
/* ---- PhotonBin (pb_install.py) ---- */
#define PB_CAVE_OFF    0x146f8u        /* libHapiLib r-x tail */
#define PB_CAVE_END    0x15000u
#define PB_HOOK_OFF    0x381a18u       /* libmpr dcf_Lib::WriteRawFile */
#define PB_MAGIC       0x36424850u
static const uint8_t PB_HOOK_ORIG[8] = { 0x2d, 0xe9, 0xf0, 0x4f, 0x93, 0xb0, 0x06, 0xaf };

static const struct { uint32_t vt, orig, sym; } SLOTS[5] = {
    { 0x0c, 0x1b475b, MM_OFF_MM_GET_VALUE }, { 0x20, 0x1b4697, MM_OFF_MM_IS_GRAY },
    { 0x24, 0x1b467f, MM_OFF_MM_IS_VALUE_GRAY }, { 0x30, 0x1b463f, MM_OFF_MM_IS_INVALID },
    { 0x38, 0x1b460f, MM_OFF_MM_SET_VALUE } };
static const char *SLOT_NAME[5] = { "get", "gray", "vgray", "inval", "set" };
static const struct { uint32_t rid; const char *text; } TEXTS[5] = {
    { 0x04f290, "PerfFix" }, { 0x04f18c, "Look" }, { 0x04f20b, "LogC3" },
    { 0x04f6d9, "Classic Chrome" }, { 0x04f5b2, "PhotonBin 6MP" } };

/* LogC3 and S-Log2 tables (mods/a6000/mods_menu/look_*.inc), written into the data page */
static const uint32_t TABLES[192] = {
#include "../payload/mods_menu/look_logc3.inc"
#include "../payload/mods_menu/look_slog2.inc"
};

/* ---------------------------------------------------------------------------------------- */
static void die(const char *fmt, ...)
{
    va_list ap; va_start(ap, fmt);
    printf("A6KMODS-FAIL: "); vprintf(fmt, ap); printf("\n");
    va_end(ap); fflush(stdout); exit(1);
}

struct lib { const char *name; uint32_t base, end, rw_lo, rw_hi; char path[256]; };
static struct lib LIBS[] = {
    { "libptp.so" }, { "libObj.so" }, { "libmprdummy.so" }, { "viewUnified2.so" },
    { "libHapiLib.so" }, { "libmpr.so" }, { "CautionConfig.so" }, { "string_english.uxc" } };
enum { L_PTP, L_OBJ, L_MPD, L_VU, L_HAPI, L_MPR, L_CC, L_STR, L_N };
static int g_pid, g_mem = -1, g_dbg;
#define DBG(...) do { if (g_dbg) { fprintf(stderr, "dbg: " __VA_ARGS__); fputc('\n', stderr); } } while (0)

static int read_maps(int pid)
{
    char fn[64], line[512];
    snprintf(fn, sizeof fn, "/proc/%d/maps", pid);
    FILE *f = fopen(fn, "r");
    if (!f) return 0;
    for (int i = 0; i < L_N; i++) { LIBS[i].base = LIBS[i].end = LIBS[i].rw_lo = LIBS[i].rw_hi = 0; LIBS[i].path[0] = 0; }
    while (fgets(line, sizeof line, f)) {
        unsigned long lo, hi, off; char perm[8], dev[16], path[256] = ""; unsigned long ino;
        if (sscanf(line, "%lx-%lx %7s %lx %15s %lu %255s", &lo, &hi, perm, &off, dev, &ino, path) < 7) continue;
        const char *b = strrchr(path, '/'); b = b ? b + 1 : path;
        for (int i = 0; i < L_N; i++) {
            if (strcmp(b, LIBS[i].name)) continue;
            if (off == 0 && !LIBS[i].base) { LIBS[i].base = lo; LIBS[i].end = hi; snprintf(LIBS[i].path, sizeof LIBS[i].path, "%s", path); }
            if (perm[0] == 'r' && perm[1] == 'w' && !LIBS[i].rw_lo) { LIBS[i].rw_lo = lo; LIBS[i].rw_hi = hi; }
        }
    }
    fclose(f);
    for (int i = 0; i < L_N; i++) if (!LIBS[i].base) return 0;
    return 1;
}

/* the im.elf process that has every library mapped (im.elf also forks helpers) */
static void find_imelf(void)
{
    DIR *d = opendir("/proc");
    if (!d) die("cannot open /proc");
    struct dirent *e;
    while ((e = readdir(d))) {
        int pid = atoi(e->d_name);
        if (pid <= 0) continue;
        char fn[64], cmd[256] = ""; snprintf(fn, sizeof fn, "/proc/%d/cmdline", pid);
        int fd = open(fn, O_RDONLY); if (fd < 0) continue;
        ssize_t n = read(fd, cmd, sizeof cmd - 1); close(fd);
        if (n <= 0) continue;
        cmd[n] = 0;
        if (!strstr(cmd, "im.elf")) continue;
        DBG("candidate pid %d", pid);
        if (read_maps(pid)) { g_pid = pid; break; }
    }
    closedir(d);
    DBG("pid %d", g_pid);
    if (!g_pid) die("no im.elf process with all libraries mapped");
    if (LIBS[L_PTP].end < LIBS[L_PTP].base + CAVE_END) die("libptp cave not mapped to its page end");
    if (LIBS[L_HAPI].end < LIBS[L_HAPI].base + PB_CAVE_END) die("libHapiLib cave not mapped to its page end");
    uint32_t m = LIBS[L_MPD].base;
    if (!(LIBS[L_MPD].rw_lo <= m + MPD_ZERO_FROM && m + PB_STATE_OFF + 64 <= LIBS[L_MPD].rw_hi)) die("libmprdummy rw page not where expected");
    char fn[64]; snprintf(fn, sizeof fn, "/proc/%d/mem", g_pid);
    g_mem = open(fn, O_RDWR);
    if (g_mem < 0) die("open %s: %s (run as root)", fn, strerror(errno));
}

/* lseek64 + read/write: addresses above 2 GiB do not fit a 32-bit off_t, and the old static
 * bionic has no pread64/pwrite64 */
static int seek(uint32_t a) { return lseek64(g_mem, (off64_t)a, SEEK_SET) == (off64_t)a; }
static void rd(uint32_t a, void *buf, uint32_t n)
{
    if (!seek(a) || read(g_mem, buf, n) != (ssize_t)n) die("read %#x+%u: %s", a, n, strerror(errno));
}
static int wr(uint32_t a, const void *buf, uint32_t n) { return seek(a) && write(g_mem, buf, n) == (ssize_t)n; }
static uint32_t rd32(uint32_t a) { uint32_t v; rd(a, &v, 4); return v; }

/* ---- regions ---- */
#define MAXR 24
struct region { const char *name; uint32_t addr, len; uint8_t *orig, *neu; int done; };
static struct region R[MAXR]; static int NR;
static uint8_t *dup_bytes(const void *p, uint32_t n) { uint8_t *b = malloc(n); memcpy(b, p, n); return b; }
static void add(const char *name, uint32_t addr, const void *orig, const void *neu, uint32_t len)
{
    if (NR >= MAXR) die("too many regions");
    R[NR++] = (struct region){ name, addr, len, dup_bytes(orig, len), dup_bytes(neu, len), 0 };
}
static uint8_t ZERO[4096];

/* Puts back every region whose write was started, newest first. A region that still holds its
 * original bytes is left alone; anything else is restored, a partially written region included.
 * Returns the number of regions that could not be put back. */
static int rollback(void)
{
    int bad = 0;
    for (int i = NR - 1; i >= 0; i--) {
        if (!R[i].done) continue;
        uint8_t *live = malloc(R[i].len); rd(R[i].addr, live, R[i].len);
        if (memcmp(live, R[i].orig, R[i].len)) {
            if (!wr(R[i].addr, R[i].orig, R[i].len)) { printf("  ROLLBACK FAILED for %s\n", R[i].name); bad++; }
            else {
                rd(R[i].addr, live, R[i].len);
                if (memcmp(live, R[i].orig, R[i].len)) { printf("  ROLLBACK of %s did not verify\n", R[i].name); bad++; }
                else printf("  rolled back %s\n", R[i].name);
            }
        }
        free(live);
    }
    return bad;
}

/* roll back, then say in die()'s message whether the camera was left clean */
static const char *rb_note(void)
{
    return rollback() ? "; ROLLBACK INCOMPLETE, power the camera off" : "; rolled back";
}

static void apply_regions(const char *tag)
{
    for (int i = 0; i < NR; i++) {
        uint8_t *live = malloc(R[i].len); rd(R[i].addr, live, R[i].len);
        if (memcmp(live, R[i].orig, R[i].len)) die("%s: %s at %#x does not hold the expected original bytes; nothing written", tag, R[i].name, R[i].addr);
        free(live);
    }
    printf("%s: precheck ok (%d regions)\n", tag, NR);
    for (int i = 0; i < NR; i++) {
        uint8_t *back = malloc(R[i].len);
        R[i].done = 1;         /* before the write: a short write must still be rolled back */
        if (!wr(R[i].addr, R[i].neu, R[i].len)) die("%s: write %s failed%s", tag, R[i].name, rb_note());
        rd(R[i].addr, back, R[i].len);
        if (memcmp(back, R[i].neu, R[i].len)) die("%s: read-back of %s differs%s", tag, R[i].name, rb_note());
        free(back);
        printf("  wrote %s\n", R[i].name);
    }
}

/* ---- payload relocation ---- */
static uint8_t *relocate(const uint8_t *code, uint32_t len, const struct pl_reloc *rel, int nrel)
{
    static const int MAP[LIB_N] = { L_PTP, L_OBJ, L_MPD, L_VU, L_HAPI, L_MPR };
    uint8_t *c = dup_bytes(code, len);
    for (int i = 0; i < nrel; i++) {
        uint32_t d = LIBS[MAP[rel[i].lib]].base - PL_NOMINAL[rel[i].lib], off = rel[i].off;
        if (rel[i].kind == 0) {
            uint32_t v; memcpy(&v, c + off, 4); v += d; memcpy(c + off, &v, 4);
        } else {               /* Thumb-2 MOVW + MOVT (T3), the immediate split over both */
            uint16_t h[4]; memcpy(h, c + off, 8);
            uint32_t lo = ((h[0] & 0xf) << 12) | (((h[0] >> 10) & 1) << 11) | (((h[1] >> 12) & 7) << 8) | (h[1] & 0xff);
            uint32_t hi = ((h[2] & 0xf) << 12) | (((h[2] >> 10) & 1) << 11) | (((h[3] >> 12) & 7) << 8) | (h[3] & 0xff);
            uint32_t v = (lo | (hi << 16)) + d;
            for (int k = 0; k < 2; k++) {
                uint32_t imm = k ? v >> 16 : v & 0xffff;
                h[2 * k] = (h[2 * k] & ~0x040f) | (imm >> 12) | (((imm >> 11) & 1) << 10);
                h[2 * k + 1] = (h[2 * k + 1] & ~0x70ff) | (((imm >> 8) & 7) << 12) | (imm & 0xff);
            }
            memcpy(c + off, h, 8);
        }
    }
    return c;
}

/* ---- the Mods menu ---- */
static uint32_t uxc_offset(uint32_t rid, uint32_t *len, char *orig)
{
    FILE *f = fopen(LIBS[L_STR].path, "rb");
    if (!f) die("cannot read %s", LIBS[L_STR].path);
    fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
    uint8_t *d = malloc(n); if (fread(d, 1, n, f) != (size_t)n) die("short read of the string table"); fclose(f);
    uint8_t key[4] = { rid & 0xff, (rid >> 8) & 0xff, (rid >> 16) & 0xff, 0x1e };
    for (long i = 0; i + 4 < n; i++)
        if (!memcmp(d + i, key, 4)) {
            long j = i + 4; while (j < n && d[j]) j++;
            *len = (uint32_t)(j - (i + 4) + 1);
            if (*len > 64) die("string %#x too long", rid);
            memcpy(orig, d + i + 4, *len); free(d);
            return (uint32_t)(i + 4);
        }
    die("string %#x not in the table", rid);
    return 0;
}

static void node(uint8_t *p, uint32_t vptr, uint32_t kids, uint32_t count, uint32_t props)
{
    uint32_t w[10] = { vptr, kids, count, props, 0, 0, 0, 0, 0, 0 }; memcpy(p, w, 40);
}

static void mm_regions(void)
{
    uint32_t vu = LIBS[L_VU].base, obj = LIBS[L_OBJ].base, mpd = LIBS[L_MPD].base, cc = LIBS[L_CC].base;
    uint32_t page = vu + PAGE_OFF, kids = rd32(page + 4), cnt = rd32(page + 8);
    if (cnt == 0 || cnt > 4) die("page count %u out of range (already installed?)", cnt);
    uint32_t entries[4]; rd(kids, entries, cnt * 4);
    for (uint32_t i = 0; i < cnt; i++) if (!entries[i]) die("page has a NULL entry");
    for (int k = 0; k < 2; k++) {
        uint32_t lst = rd32(cc + (k ? CC_PROPS_OFF : CC_PROPS_ON)), n = rd32(cc + (k ? CC_PROPS_OFF : CC_PROPS_ON) + 4);
        if (!(lst >= cc && lst < LIBS[L_CC].end + 0x200000) || n != 6) die("stock %s props look wrong", k ? "Off" : "On");
    }
    uint32_t cave = LIBS[L_PTP].base + CAVE_OFF;
    if (sizeof MM_CODE > CAVE_END - CAVE_OFF) die("payload too big");
    /* state: magic, version 4, on[] = {0, Off, 0, 0}, ..., pf_state 0, reserved[2..3] = page kids/count */
    uint32_t st[16] = { MM_MAGIC, 4, 0, LV_OFF, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, kids - vu, cnt };
    add("state", obj + STATE_OFF, ZERO, st, 64);
    uint32_t lk[LOOK_SIZE / 4]; memset(lk, 0, sizeof lk); lk[0] = LOOK_MAGIC; lk[1] = LV_OFF;
    add("look", mpd + LOOK_OFF, ZERO, lk, LOOK_SIZE);
    add("tables", mpd + TABLES_OFF, ZERO, TABLES, sizeof TABLES);
    uint32_t clen = (sizeof MM_CODE + 3) & ~3u;
    uint8_t *code = relocate(MM_CODE, sizeof MM_CODE, MM_RELOC, sizeof MM_RELOC / sizeof MM_RELOC[0]);
    uint8_t *cpad = calloc(1, clen); memcpy(cpad, code, sizeof MM_CODE);
    add("cave", cave, ZERO, cpad, clen);
    /* nodes: row A (PerfFix) + On/Off, row B (Look) + NOPT options, row C (PhotonBin) + On/Off,
     * kids A[2], kids B[NOPT], kids C[2], page kids[cnt + 3] */
    uint32_t nb = obj + NODES_OFF, vptr = cc + CC_NODE_VPTR, ON = cc + CC_PROPS_ON, OFF = cc + CC_PROPS_OFF;
    uint8_t blob[0x380]; memset(blob, 0, sizeof blob);
#define AT(k) (nb + 0x28u * (k))
    uint32_t kA = AT(3 + 1 + NOPT + 3), kB = kA + 8, kC = kB + 4 * NOPT, pk = kC + 8;
    if (pk - nb != PK_OFF) die("node layout");
    node(blob + 0x00, vptr, kA, 2, cave + MM_OFF_MM_ROW_PROPS);
    node(blob + 0x28, vptr, 0, 0, ON); node(blob + 0x50, vptr, 0, 0, OFF);
    node(blob + 0x78, vptr, kB, NOPT, cave + MM_OFF_MM_LOOK_PROPS);
    for (int i = 0; i < NOPT; i++) node(blob + 0xa0 + 0x28 * i, vptr, 0, 0, cave + MM_OFF_MM_LOOK_OPTS + 8 * i);
    uint32_t rC = AT(4 + NOPT);
    node(blob + (rC - nb), vptr, kC, 2, cave + MM_OFF_MM_PB_PROPS);
    node(blob + (rC - nb) + 0x28, vptr, 0, 0, ON); node(blob + (rC - nb) + 0x50, vptr, 0, 0, OFF);
    uint32_t w;
    w = AT(1); memcpy(blob + (kA - nb), &w, 4); w = AT(2); memcpy(blob + (kA - nb) + 4, &w, 4);
    for (int i = 0; i < NOPT; i++) { w = AT(4 + i); memcpy(blob + (kB - nb) + 4 * i, &w, 4); }
    w = rC + 0x28; memcpy(blob + (kC - nb), &w, 4); w = rC + 0x50; memcpy(blob + (kC - nb) + 4, &w, 4);
    memcpy(blob + PK_OFF, entries, cnt * 4);
    w = AT(0); memcpy(blob + PK_OFF + 4 * cnt, &w, 4);
    w = AT(3); memcpy(blob + PK_OFF + 4 * cnt + 4, &w, 4);
    memcpy(blob + PK_OFF + 4 * cnt + 8, &rC, 4);
    uint32_t blen = (PK_OFF + 4 * (cnt + 3) + 15) & ~15u;
    if (NODES_OFF + blen > NODES_END) die("nodes do not fit");
    add("nodes", nb, ZERO, blob, blen);
#undef AT
    for (int i = 0; i < 5; i++) {
        uint32_t len; char orig[64], neu[64] = { 0 };
        uint32_t off = uxc_offset(TEXTS[i].rid, &len, orig);
        if (strlen(TEXTS[i].text) + 1 > len) die("label %s longer than its slot", TEXTS[i].text);
        strcpy(neu, TEXTS[i].text);
        add(TEXTS[i].text, LIBS[L_STR].base + off, orig, neu, len);
    }
    for (int i = 0; i < 5; i++) {
        uint32_t o = vu + SLOTS[i].orig, n = (cave + SLOTS[i].sym) | 1u;
        add(SLOT_NAME[i], vu + VT_AP + SLOTS[i].vt, &o, &n, 4);
    }
    uint32_t pkv = nb + PK_OFF, cntv = cnt + 3;
    add("page_kids", page + 4, &kids, &pkv, 4);
    add("page_cnt", page + 8, &cnt, &cntv, 4);
}

/* ---- PhotonBin ---- */
static void pb_regions(void)
{
    uint32_t cave = LIBS[L_HAPI].base + PB_CAVE_OFF, clen = (sizeof PB_CODE + 3) & ~3u;
    if (clen > PB_CAVE_END - PB_CAVE_OFF) die("PhotonBin payload too big");
    uint32_t st[16] = { PB_MAGIC, 0, 0, 0 };
    add("pb_state", LIBS[L_MPD].base + PB_STATE_OFF, ZERO, st, 64);
    uint8_t *code = relocate(PB_CODE, sizeof PB_CODE, PB_RELOC, sizeof PB_RELOC / sizeof PB_RELOC[0]);
    uint8_t *cpad = calloc(1, clen); memcpy(cpad, code, sizeof PB_CODE);
    add("pb_cave", cave, ZERO, cpad, clen);
    uint8_t hook[8] = { 0xdf, 0xf8, 0x00, 0xf0 };            /* ldr.w pc, [pc, #0] */
    uint32_t tgt = (cave + PB_OFF_PB_ENTRY) | 1u; memcpy(hook + 4, &tgt, 4);
    add("pb_hook", LIBS[L_MPR].base + PB_HOOK_OFF, PB_HOOK_ORIG, hook, 8);
}

/* ---- commands ---- */
static int mm_installed(void) { return rd32(LIBS[L_OBJ].base + STATE_OFF) == MM_MAGIC; }
static int pb_installed(void) { uint8_t h[8]; rd(LIBS[L_MPR].base + PB_HOOK_OFF, h, 8); return h[0] == 0xdf && h[1] == 0xf8; }

static void status(void)
{
    uint32_t vu = LIBS[L_VU].base, st[16], lk[4], pb[16];
    printf("im.elf pid %d\n", g_pid);
    rd(LIBS[L_OBJ].base + STATE_OFF, st, 64);
    rd(LIBS[L_MPD].base + LOOK_OFF, lk, 16);
    rd(LIBS[L_MPD].base + PB_STATE_OFF, pb, 64);
    static const char *LOOKS[5] = { "LogC3", "Off", "S-Log2", "Black & White", "Classic Chrome" };
    printf("Mods menu: %s", st[0] == MM_MAGIC ? "installed" : "not installed");
    if (st[0] == MM_MAGIC) printf(" (PerfFix row %s, set calls %u)", st[2] ? "On" : "Off", st[7]);
    printf("\nLook: %s", lk[0] == LOOK_MAGIC ? (lk[1] < 5 ? LOOKS[lk[1]] : "?") : "-");
    if (lk[0] == LOOK_MAGIC) printf(" (err %u, calls %u)", lk[2], lk[3]);
    printf("\nPhotonBin: %s", pb[0] == PB_MAGIC ? (pb[1] ? "On" : "Off") : "not installed");
    if (pb[0] == PB_MAGIC) printf(" (shots binned %u, skipped %u, last skip %u)", pb[4], pb[5], pb[6]);
    printf("\nPhotonBin hook: %s\n", pb_installed() ? "installed" : "stock");
    for (int i = 0; i < 5; i++) {
        uint32_t v = rd32(vu + VT_AP + SLOTS[i].vt);
        printf("  slot %-5s %s\n", SLOT_NAME[i], v == vu + SLOTS[i].orig ? "stock" : "ours");
    }
}

static void install(void)
{
    if (mm_installed() || pb_installed()) die("already installed this boot (status shows what is there)");
    NR = 0; mm_regions(); pb_regions();
    apply_regions("install");
    printf("A6KMODS-OK installed into im.elf pid %d\n", g_pid);
}

static void restore(uint32_t a, const void *stock, const void *ours, uint32_t n, const char *name)
{
    uint8_t *live = malloc(n); rd(a, live, n);
    if (!memcmp(live, stock, n)) printf("  %s already stock\n", name);
    else if (!ours || !memcmp(live, ours, n)) {
        if (!wr(a, stock, n)) die("restore %s failed", name);
        rd(a, live, n);
        if (memcmp(live, stock, n)) die("restore %s: read-back differs", name);
        printf("  restored %s\n", name);
    } else printf("  %s holds foreign bytes, left alone\n", name);
    free(live);
}

static void revert(void)
{
    uint32_t vu = LIBS[L_VU].base, obj = LIBS[L_OBJ].base, mpd = LIBS[L_MPD].base;
    uint32_t lk[2]; rd(mpd + LOOK_OFF, lk, 8);
    if (lk[0] == LOOK_MAGIC && lk[1] != LV_OFF) die("Look is not Off: set MENU > Look > Off first");
    /* PhotonBin: hook first */
    uint8_t h[8]; rd(LIBS[L_MPR].base + PB_HOOK_OFF, h, 8);
    int had_pb = (rd32(mpd + PB_STATE_OFF) == PB_MAGIC) || (h[0] == 0xdf && h[1] == 0xf8);
    if (h[0] == 0xdf && h[1] == 0xf8) restore(LIBS[L_MPR].base + PB_HOOK_OFF, PB_HOOK_ORIG, h, 8, "pb_hook");
    /* menu: page, slots, labels, state */
    uint32_t st[16]; rd(obj + STATE_OFF, st, 64);
    /* Note both before the state is zeroed: they decide what may be cleared below. */
    int had_mm = (st[0] == MM_MAGIC) || (lk[0] == LOOK_MAGIC);
    if (st[0] == MM_MAGIC) {
        uint32_t page = vu + PAGE_OFF, kids = vu + st[14], cnt = st[15], live_kids = rd32(page + 4);
        if (live_kids == obj + NODES_OFF + PK_OFF) {
            uint32_t ncnt = cnt + 3, nk = obj + NODES_OFF + PK_OFF;
            restore(page + 8, &cnt, &ncnt, 4, "page_cnt");
            restore(page + 4, &kids, &nk, 4, "page_kids");
        }
        for (int i = 0; i < 5; i++) {
            uint32_t o = vu + SLOTS[i].orig, n = (LIBS[L_PTP].base + CAVE_OFF + SLOTS[i].sym) | 1u;
            restore(vu + VT_AP + SLOTS[i].vt, &o, &n, 4, SLOT_NAME[i]);
        }
        for (int i = 0; i < 5; i++) {
            uint32_t len; char orig[64];
            uint32_t off = uxc_offset(TEXTS[i].rid, &len, orig);
            restore(LIBS[L_STR].base + off, orig, NULL, len, TEXTS[i].text);
        }
        restore(obj + STATE_OFF, ZERO, NULL, 64, "state");
    }
    /* Clear only what this installer put there. The library tails and the .bss area the payloads
     * live in are not ours by right: without our state magic another tool may be using them, and
     * zeroing them would break it. */
    if (had_mm || had_pb) sleep(2);   /* let any thread leave the code before it is cleared */
    if (had_mm) {
        if (!wr(mpd + LOOK_OFF, ZERO, LOOK_SIZE) || !wr(mpd + TABLES_OFF, ZERO, sizeof TABLES)) die("clear look/tables");
        if (!wr(obj + NODES_OFF, ZERO, NODES_END - NODES_OFF)) die("clear nodes");
        if (!wr(LIBS[L_PTP].base + CAVE_OFF, ZERO, CAVE_END - CAVE_OFF)) die("clear menu code");
        printf("  cleared menu code and data\n");
    }
    if (had_pb) {
        if (!wr(LIBS[L_HAPI].base + PB_CAVE_OFF, ZERO, PB_CAVE_END - PB_CAVE_OFF)) die("clear PhotonBin code");
        if (!wr(mpd + PB_STATE_OFF, ZERO, 64)) die("clear PhotonBin state");
        printf("  cleared PhotonBin code and state\n");
    }
    if (!had_mm && !had_pb) printf("  nothing of ours was installed; left everything alone\n");
    printf("A6KMODS-OK reverted im.elf pid %d\n", g_pid);
}

int main(int argc, char **argv)
{
    setvbuf(stdout, NULL, _IONBF, 0);
    g_dbg = getenv("A6KMODS_DEBUG") != NULL;
    DBG("start");
    const char *cmd = argc > 1 ? argv[1] : "status";
    if (geteuid() != 0) die("must run as root (e.g. from OpenMemories-Tweak's telnet shell)");
    find_imelf();
    printf("a6kmods (ILCE-6000 3.21): im.elf pid %d, libObj %#x, libmpr %#x, viewUnified2 %#x\n",
           g_pid, LIBS[L_OBJ].base, LIBS[L_MPR].base, LIBS[L_VU].base);
    if (!strcmp(cmd, "probe")) {
        NR = 0;
        if (!mm_installed()) mm_regions();
        if (!pb_installed()) pb_regions();
        for (int i = 0; i < NR; i++) {
            uint8_t *live = malloc(R[i].len); rd(R[i].addr, live, R[i].len);
            printf("  %-14s %08x %5u B  %s\n", R[i].name, R[i].addr, R[i].len, memcmp(live, R[i].orig, R[i].len) ? "NOT STOCK" : "stock");
            free(live);
        }
        printf("A6KMODS-OK probe\n");
    } else if (!strcmp(cmd, "install")) install();
    else if (!strcmp(cmd, "revert")) revert();
    else if (!strcmp(cmd, "status")) { status(); printf("A6KMODS-OK status\n"); }
    else die("usage: a6kmods probe|install|status|revert");
    return 0;
}
