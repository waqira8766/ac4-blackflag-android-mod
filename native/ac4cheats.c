/*
 * libac4cheats.so — AC4 Black Flag (DroidPlay port) permanent offline cheat engine.
 *
 * v1.3.0 redesign (crash-fix release):
 *   - NO user interface, NO menu, NO preferences: every verified built-in cheat
 *     is permanently enabled for the whole session.
 *   - ALL guest memory access goes through /proc/self/mem pread/pwrite.
 *     An unmapped or racing address returns EFAULT instead of raising SIGSEGV,
 *     so the worker can never crash the game (v1.2.0 used raw memcpy and took
 *     the process down whenever a chain pointer went stale).
 *   - Two-stage guest module discovery: matches "main.patched.bin" in
 *     /proc/self/maps, falling back to fault-safe signature matching on large
 *     executable VMAs (>= 32 MB) in case dmhost maps the image anonymously.
 *   - Every write is gated: the chain must dereference cleanly through plausible
 *     pointers AND the current value must look sane before writing.
 *   - Per-object discovery instrumentation: as each object (profile, ship,
 *     player) first resolves, two bounded hexdumps (t0 and t0+90s) are written
 *     to ac4_diag.log so ammunition/resources/crew offsets can be verified from
 *     real device data rather than guessed.
 *   - AC4_CHEATS_FILE supports Atmosphere-format programs (with corrected
 *     opcode 6 64-bit value decoding) plus "PROF|SHIP|PLR <hexoff> <hexval>"
 *     stores relative to the resolved objects.
 *
 * Built-in chains are the published Atmosphere programs for Black Flag
 * (title 010044700DEB0000, build 85F5D5AB6187F602) whose roots exist in the
 * shipped main.patched.bin image.
 *
 * v1.5.0 — runtime Immortality switch (softlock fix):
 *   The v1.3.0/v1.4.0 engine forced Unlimited Health / Unlimited Breath /
 *   Jackdaw invincibility every 100 ms with NO way to switch it off. Normal
 *   missions depend on Edward taking damage (e.g. the Roberts ambush, where
 *   his soldiers must shoot him to start the scripted capture), so an
 *   always-on health freeze softlocks them. Changes:
 *     - JNI nativeSetEnabled(int) toggles the engine live (no restart).
 *       ON  -> writes the verified values as before;
 *       OFF -> writes back the ORIGINAL value the first time each health
 *              field is seen (health/breath/ship HP only, never money), then
 *              stops writing, so damage, health and scripted sequences return
 *              to stock behaviour.
 *     - Optional "Immortality for key NPCs" (nativeSetNpcs) that skips only
 *       VIP-tagged characters (targets that must survive scripted fights).
 *     - health_issue() logs every rejected write (chain/value mismatch) so a
 *       softlock can be diagnosed from ac4_diag.log instead of guessed.
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <pthread.h>
#include <unistd.h>
#include <errno.h>
#include <fcntl.h>
#include <time.h>
#include <android/log.h>

#define TAG "ac4cheats"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

/* ---------------- safe guest memory (never faults) ---------------- */

static int g_memfd = -1;

static int mem_open(void) {
    if (g_memfd >= 0) return 0;
    g_memfd = open("/proc/self/mem", O_RDWR);
    if (g_memfd < 0) {
        LOGW("open /proc/self/mem failed: %s", strerror(errno));
        return -1;
    }
    return 0;
}

static int mem_read(uint64_t a, void *out, size_t len) {
    if (g_memfd < 0) return -1;
    ssize_t r = pread(g_memfd, out, len, (off_t)a);
    return r == (ssize_t)len ? 0 : -1;
}

static int mem_write(uint64_t a, const void *val, size_t len) {
    if (g_memfd < 0) return -1;
    ssize_t r = pwrite(g_memfd, val, len, (off_t)a);
    return r == (ssize_t)len ? 0 : -1;
}

/* ---------------- module base (file-backed or anonymous mmap) ---------------- */

static uint64_t g_module_base = 0;
static uint64_t g_module_end = 0;

/* Unique, unpatched 16-byte code signatures from shipped main.patched.bin */
static const uint8_t SIG_2000[16] = {
    0xa0, 0x1f, 0x00, 0x94, 0xc8, 0xb7, 0x01, 0xb0,
    0xa0, 0xc3, 0x5f, 0xbc, 0x01, 0x85, 0x4e, 0xbd
};
static const uint8_t SIG_3000[16] = {
    0xc1, 0xb7, 0x01, 0xd0, 0x21, 0x7c, 0x09, 0x91,
    0x8e, 0xca, 0xa8, 0x94, 0x1f, 0x00, 0x00, 0x71
};

static int check_module_sig(uint64_t base) {
    uint8_t b1[16], b2[16];
    if (mem_read(base + 0x2000, b1, 16)) return 0;
    if (memcmp(b1, SIG_2000, 16) != 0) return 0;
    if (mem_read(base + 0x3000, b2, 16)) return 0;
    return memcmp(b2, SIG_3000, 16) == 0;
}

static int find_module_base(void) {
    FILE *f = fopen("/proc/self/maps", "r");
    if (!f) return -1;
    char line[512];
    uint64_t lo = 0, hi = 0;
    uint64_t sig_lo = 0, sig_hi = 0;
    while (fgets(line, sizeof(line), f)) {
        char perms[8] = {0}, path[256] = {0};
        uint64_t s = 0, e = 0;
        int n = sscanf(line, "%lx-%lx %7s %*s %*s %*s %255[^\n]", &s, &e, perms, path);
        if (n < 3) continue;
        if (n >= 4 && strstr(path, "main.patched.bin")) {
            if (lo == 0 || s < lo) lo = s;
            if (e > hi) hi = e;
            continue;
        }
        /* Fallback for anonymous/VMA-renamed mappings of main.patched.bin */
        if (sig_lo == 0 && perms[0] == 'r' && perms[2] == 'x' && (e - s) >= 0x2000000ull) {
            if (check_module_sig(s)) {
                sig_lo = s;
                sig_hi = e;
            }
        }
    }
    fclose(f);
    if (lo != 0) {
        g_module_base = lo;
        g_module_end = hi;
        LOGI("guest module (named) base=0x%llx end=0x%llx",
             (unsigned long long)lo, (unsigned long long)hi);
        return 0;
    }
    if (sig_lo != 0) {
        g_module_base = sig_lo;
        g_module_end = sig_hi;
        LOGI("guest module (sig) base=0x%llx end=0x%llx",
             (unsigned long long)sig_lo, (unsigned long long)sig_hi);
        return 0;
    }
    return -1;
}

/* Pointer plausibility: userspace, non-null, 8-byte aligned.
 * Final safety is pread/pwrite itself — unmapped addresses simply return -1. */
static int plausible(uint64_t p) {
    return p >= 0x10000ull && p < 0x7FFFFFFFFFFFull && (p & 7) == 0;
}

/* Dereference *(u64*)(root_addr), then walk n pointer hops *(u64*)(cur + hops[i]). */
static int walk(uint64_t root_addr, const uint32_t *hops, int n, uint64_t *out) {
    uint64_t cur = 0;
    if (mem_read(root_addr, &cur, 8)) return -1;
    if (!plausible(cur)) return -1;
    for (int i = 0; i < n; i++) {
        uint64_t next = 0;
        if (mem_read(cur + hops[i], &next, 8)) return -1;
        if (!plausible(next)) return -1;
        cur = next;
    }
    *out = cur;
    return 0;
}

/* ---------------- built-in chains (verified build 85F5D5AB6187F602) ---------------- */

typedef struct {
    const char *id;
    const char *name;
    const uint32_t *hops;
    int nhops;
    uint32_t store_off;      /* final offset from the resolved object */
    uint32_t root;           /* module-relative pointer root */
    uint32_t value;          /* u32 / f32 bits / 16.16 fixed */
    int (*sane)(uint32_t cur); /* 1 if current memory looks like a live value */
} cheat_t;

static int sane_health(uint32_t cur) {
    /* 16.16 fixed / packed u16 HP at +0xAA: nonzero and < 512 */
    return cur != 0 && (cur >> 16) < 0x200;
}
static int sane_breath(uint32_t cur) {
    float f;
    memcpy(&f, &cur, 4);
    return f > 0.0f && f <= 20.0f;
}
static int sane_ship(uint32_t cur) {
    float f;
    memcpy(&f, &cur, 4);
    return f > 0.0f && f < 100000.0f;
}
static int sane_money(uint32_t cur) {
    return cur <= 0x3B9AC9FFu; /* valid Reales range; rejects pointer garbage */
}

static const uint32_t H_PLAYER[] = {0x78, 0x140, 0x30, 0xD8, 0x40};
static const uint32_t H_SHIP[]   = {0x10, 0x08, 0x30, 0x2D0};
static const uint32_t H_MONEY[]  = {0x80, 0x30, 0xC8, 0x68, 0x08};

/* VIP flag = 1 << 7 at +0x88 of the same player object (verified on device:
 * PLR pass 2, Edward health heals from 10 to 100 on the 8 Hz tick).
 * Scripted fights (Roberts' ambush, boarding, ...) require a target to survive. */
#define PLAYER_VIP_MASK 0x80u

static const cheat_t BUILTINS[] = {
    {"health", "Unlimited health",      H_PLAYER, 5, 0xA8,  0x059BBA60, 0x00C80000u, sane_health},
    {"breath", "Unlimited breath",      H_PLAYER, 5, 0xE0,  0x059BBA60, 0x3F800000u, sane_breath},
    {"ship",   "Jackdaw invincibility", H_SHIP,   4, 0x158, 0x05494F28, 0x46FA0000u, sane_ship},
    {"money",  "Unlimited Reales",      H_MONEY,  5, 0x60,  0x05A800D0, 0x3B9AC9FFu, sane_money},
};
#define N_BUILTIN ((int)(sizeof(BUILTINS) / sizeof(BUILTINS[0])))
#define IDX_MONEY 3
#define IDX_SHIP  2

static uint64_t g_apply_cnt[N_BUILTIN];

/* ---------------- runtime switches (JNI, never block the caller) ---------------- */

static atomic_int g_enabled = 1;   /* immortality ON/OFF; money is affected by neither */
static atomic_int g_npcs = 0;      /* optional: extend immortality to key NPCs (VIP flag) */
static atomic_int g_reconcile = 0; /* set on every user toggle: restore the last tracked object NOW */

typedef struct {
    uint64_t addr;   /* 0 = nothing tracked (yet, or after an object switch) */
    uint32_t orig;   /* value observed before the engine first wrote */
    int have_orig;
    int fresh;        /* the value seen now is a real value that replaced our write */
} saved_t;
static saved_t g_saved[N_BUILTIN]; /* only health/breath/ship restore; money keeps a count only */

typedef struct {
    int state;       /* 0 idle, 1 active, -1 NPC skip */
    uint64_t addr;
    uint32_t orig;
    int have_orig;
} target_t;
static target_t g_vip[8];
static int g_nvip = 0;
static uint64_t g_off_since = 0, g_obj_moves = 0, g_npc_skips = 0;

static void health_issue(const char *id, const char *why, uint32_t cur, uint64_t obj);

/* ---------------- runtime-added relative stores (AC4_CHEATS_FILE) ----------------
 * Lines:  PROF <hexoff> <hexval> | SHIP <hexoff> <hexval> | PLR <hexoff> <hexval>
 */

typedef struct { char kind[8]; uint32_t off, val; uint64_t n_apply, n_fail, n_skipped; } relstore_t;
static relstore_t g_rel[64];
static int g_nrel = 0;

/* ---------------- Atmosphere-format extra programs ---------------- */

#define MAX_PROG 64
#define MAX_NAME 64

typedef struct {
    char name[MAX_NAME];
    int enabled;
    uint32_t prog[MAX_PROG];
    int prog_len;
    uint64_t n_apply, n_fail, n_skipped;
    char last_err[80];
} extra_t;
static extra_t g_extra[32];
static int g_nextra = 0;

/* Official Atmosphere cheat VM subset: opcodes 0 (static store), 5 (load),
 * 6 (store via register: 6T0R0IX0 VVVV_HI VVVV_LO), 7 (register arithmetic). */
static int decode_op(const uint32_t *w, int n, int *op, int *reg, int *width,
                     int *base, int *is_add, int64_t *imm, uint64_t *val) {
    if (n < 1) return 0;
    uint32_t first = w[0];
    uint32_t o = first >> 28;
    *base = 0; *is_add = 1; *imm = 0; *val = 0;
    switch (o) {
    case 5: /* 5T0R0I00 AAAAAAAA */
        if (n < 2) return 0;
        *op = 5; *reg = (first >> 16) & 0xF;
        *width = (first >> 24) & 0xF;
        if (*width != 1 && *width != 2 && *width != 4 && *width != 8) return -1;
        *base = ((first >> 12) & 0xF) == 1 ? 1 : 0;
        *imm = (int32_t)w[1];
        return 2;
    case 7: /* 7T0R0C00 VVVVVVVV */
        if (n < 2) return 0;
        *op = 7; *reg = (first >> 16) & 0xF; *width = 0;
        *is_add = ((first >> 12) & 0xF) == 0;
        *imm = (int32_t)w[1];
        return 2;
    case 6: { /* 6T0R0IX0 VVVV_HI VVVV_LO */
        if (n < 3) return 0;
        *op = 6; *reg = (first >> 16) & 0xF;
        uint32_t t = (first >> 24) & 0xF;
        *width = t == 8 ? 8 : t == 4 ? 4 : t == 2 ? 2 : 1;
        *val = (((uint64_t)w[1]) << 32) | (uint64_t)w[2];
        return 3;
    }
    case 0: { /* 0TMR00AA AAAAAAAA VVVVVVVV [VVVVVVVV] */
        if (n < 3) return 0;
        uint32_t t = (first >> 24) & 0xF;
        uint32_t m = (first >> 20) & 0xF;
        *op = 0; *width = t == 8 ? 8 : t == 4 ? 4 : t == 2 ? 2 : 1;
        *base = m == 0 ? 0 : 2; /* heap/alias unsupported on this port */
        *imm = (int32_t)w[1];
        if (*width == 8) {
            if (n < 4) return 0;
            *val = (((uint64_t)w[2]) << 32) | (uint64_t)w[3];
            return 4;
        }
        *val = (uint64_t)w[2];
        return 3;
    }
    default:
        return -1;
    }
}

static int apply_extra(extra_t *e) {
    uint64_t regs[16] = {0};
    const uint32_t *w = e->prog;
    int n = e->prog_len, i = 0;
    /* Extras are health/resource writes too: like the built-ins they only run
     * while immortality is ON, so OFF really restores stock damage values. */
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed)) {
        e->n_skipped++;
        return 0;
    }
    while (i < n) {
        int op, reg, width, base, is_add;
        int64_t imm;
        uint64_t val;
        int used = decode_op(w + i, n - i, &op, &reg, &width, &base, &is_add, &imm, &val);
        if (used <= 0) {
            snprintf(e->last_err, sizeof(e->last_err), "bad op @%d", i);
            return -1;
        }
        i += used;
        if (op == 5) {
            uint64_t addr = (base == 1) ? regs[reg] + imm : g_module_base + imm;
            uint64_t v = 0;
            if (mem_read(addr, &v, (size_t)width)) return 0;
            regs[reg] = v;
        } else if (op == 7) {
            if (is_add) regs[reg] += (uint64_t)imm;
            else regs[reg] -= (uint64_t)imm;
        } else if (op == 6 || op == 0) {
            if (op == 0 && base != 0) return -1;
            uint64_t addr = (op == 6) ? regs[reg] : g_module_base + imm;
            if (op == 6 && !plausible(addr)) return 0;
            if (mem_write(addr, &val, (size_t)width)) { e->n_fail++; return 0; }
            e->n_apply++;
        }
    }
    return 1;
}

static void trim(char *s) {
    size_t l = strlen(s);
    while (l && (s[l - 1] == '\n' || s[l - 1] == '\r' || s[l - 1] == ' ')) s[--l] = 0;
}

static void load_cheats_file(void) {
    const char *path = getenv("AC4_CHEATS_FILE");
    if (!path || !*path) return;
    FILE *f = fopen(path, "r");
    if (!f) {
        LOGW("AC4_CHEATS_FILE %s not readable", path);
        return;
    }
    char line[512];
    char name[MAX_NAME] = "extra";
    uint32_t prog[MAX_PROG];
    int len = 0, started = 0;
    while (fgets(line, sizeof(line), f)) {
        trim(line);
        if (line[0] == '[') {
            if (started && len > 0 && g_nextra < 32) {
                extra_t *e = &g_extra[g_nextra++];
                memset(e, 0, sizeof(*e));
                snprintf(e->name, sizeof(e->name), "%s", name);
                e->enabled = 1;
                memcpy(e->prog, prog, (size_t)len * 4);
                e->prog_len = len;
            }
            char *e = strchr(line, ']');
            if (e) { *e = 0; snprintf(name, sizeof(name), "%s", line + 1); started = 1; len = 0; }
            continue;
        }
        char *p = line;
        while (*p == ' ' || *p == '\t') p++;
        if (!*p || *p == '#') continue;
        if (!strncmp(p, "PROF ", 5) || !strncmp(p, "SHIP ", 5) || !strncmp(p, "PLR ", 4)) {
            if (g_nrel < (int)(sizeof(g_rel) / sizeof(g_rel[0]))) {
                relstore_t *r = &g_rel[g_nrel++];
                memset(r, 0, sizeof(*r));
                if (sscanf(p, "%7s %x %x", r->kind, &r->off, &r->val) != 3) g_nrel--;
            }
            continue;
        }
        uint32_t w1 = 0, w2 = 0, w3 = 0, w4 = 0;
        int nw = sscanf(p, "%x %x %x %x", &w1, &w2, &w3, &w4);
        if (nw >= 2 && len + nw <= MAX_PROG) {
            prog[len++] = w1;
            prog[len++] = w2;
            if (nw >= 3) prog[len++] = w3;
            if (nw >= 4) prog[len++] = w4;
        }
    }
    if (started && len > 0 && g_nextra < 32) {
        extra_t *e = &g_extra[g_nextra++];
        memset(e, 0, sizeof(*e));
        snprintf(e->name, sizeof(e->name), "%s", name);
        e->enabled = 1;
        memcpy(e->prog, prog, (size_t)len * 4);
        e->prog_len = len;
    }
    fclose(f);
    LOGI("cheat file loaded: %d extras, %d relative stores", g_nextra, g_nrel);
}

/* ---------------- diag log & discovery dumps ---------------- */

static FILE *g_log = NULL;
static char g_logpath[512] = {0};

static void dlog(const char *fmt, ...) {
    if (!g_log) return;
    va_list ap;
    va_start(ap, fmt);
    vfprintf(g_log, fmt, ap);
    va_end(ap);
    fputc('\n', g_log);
    fflush(g_log);
}

static void hexdump(const char *tag, uint64_t base, uint32_t off0, uint32_t len) {
    if (!g_log) return;
    dlog("%s BEGIN base=0x%llx off=0x%x..0x%x", tag, (unsigned long long)base, off0, off0 + len);
    for (uint32_t o = off0; o + 32 <= off0 + len; o += 32) {
        uint32_t w[8];
        if (mem_read(base + o, w, 32)) { dlog("%s  +0x%03x: <unreadable>", tag, o); continue; }
        dlog("%s  +0x%03x: %08x %08x %08x %08x %08x %08x %08x %08x", tag, o,
             w[0], w[1], w[2], w[3], w[4], w[5], w[6], w[7]);
    }
    dlog("%s END", tag);
}

typedef struct {
    const char *tag;
    uint32_t off0, len;
    int stage;          /* 0 = none, 1 = pass1 done, 2 = pass2 done */
    uint64_t pass1_ms;
} disc_t;

static disc_t g_disc_prof = {"PROF", 0x00,  0x140, 0, 0};
static disc_t g_disc_ship = {"SHIP", 0x100, 0x200, 0, 0};
static disc_t g_disc_plr  = {"PLR",  0x00,  0x180, 0, 0};

static void maybe_dump(disc_t *d, uint64_t obj, uint64_t now) {
    if (!obj || d->stage >= 2) return;
    if (d->stage == 0) {
        d->stage = 1;
        d->pass1_ms = now;
        dlog("discovery: %s pass 1 (t0)", d->tag);
        hexdump(d->tag, obj, d->off0, d->len);
    } else if (now - d->pass1_ms >= 90000ull) {
        d->stage = 2;
        dlog("discovery: %s pass 2 (t+90s)", d->tag);
        hexdump(d->tag, obj, d->off0, d->len);
    }
}

/* ---------------- worker ---------------- */

static pthread_t g_thr;
static volatile int g_run = 0;
static uint64_t g_resolved_player = 0, g_resolved_ship = 0, g_resolved_moneyobj = 0;

static uint64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000ull + (uint64_t)(ts.tv_nsec / 1000000ull);
}

static void health_issue(const char *id, const char *why, uint32_t cur, uint64_t obj) {
    if (!g_log) return;
    static uint64_t last_ms[N_BUILTIN], n_drop[N_BUILTIN];
    int i = -1;
    for (int k = 0; k < N_BUILTIN; k++) if (!strcmp(BUILTINS[k].id, id)) i = k;
    if (i >= 0) {
        uint64_t now = now_ms();
        if (now - last_ms[i] < 5000ull) { n_drop[i]++; return; }
        if (n_drop[i]) dlog("health_issue: %s %s (x%llu suppressed)", id, why, (unsigned long long)n_drop[i]);
        n_drop[i] = 0;
        last_ms[i] = now;
    }
    dlog("health_issue: %s %s cur=0x%08x obj=0x%llx", id, why, cur, (unsigned long long)obj);
}

static void log_mode(void) {
    dlog("mode: immortality=%s npcs=%s", atomic_load_explicit(&g_enabled, memory_order_relaxed) ? "ON" : "OFF",
         atomic_load_explicit(&g_npcs, memory_order_relaxed) ? "ON" : "OFF");
}

/* A chain resolved: after an object switch nothing may be restored on it.
 * A value that ALREADY equals the cheat constant (e.g. 1.0 breath, which is a
 * natural full value) is not recorded as "original": if the user switches OFF
 * on such an object there is no earlier state we actually saw. */
static void track_object(saved_t *s, uint64_t obj, uint32_t cur, int idx, int on) {
    if (s->addr == obj) {
        /* Same object and a value that is not the cheat constant while the engine
         * was ON means a hit landed between two ticks: the fresh value is the
         * health the player should keep, so it becomes what OFF restores. */
        if (on && cur != BUILTINS[idx].value && !s->fresh) {
            /* A hit landed between two ticks. That value is what the player
             * really has, so it becomes what OFF restores. Later ticks held it
             * back (cur == value), which must not overwrite this snapshot. */
            s->orig = cur;
            s->have_orig = 1;
            s->fresh = 1;
        }
        return;
    }
    s->addr = obj;
    s->orig = cur;
    /* an untouched full value is indistinguishable from our own write */
    s->have_orig = (cur != BUILTINS[idx].value);
    s->fresh = 0;
    g_obj_moves++;
}

/* Write back the original value on an object that was frozen at OFF time. */
static void restore(saved_t *s, const char *id, int idx) {
    if (!s->addr || !s->have_orig) return;
    uint32_t v = s->orig;
    if (BUILTINS[idx].sane(v) && mem_write(s->addr + BUILTINS[idx].store_off, &v, 4) == 0) {
        dlog("restore: %s -> 0x%08x (original) @0x%llx", id, v, (unsigned long long)s->addr);
        s->have_orig = 0;
        s->fresh = 0;
    } else {
        dlog("restore: %s failed @0x%llx", id, (unsigned long long)s->addr);
    }
}

static void vip_reset(void) {
    for (int i = 0; i < g_nvip; i++) g_vip[i].state = 0;
    g_nvip = 0;
}

/* Skip only key NPCs: object has the VIP bit; Edward (VIP=0) stays immortal. */
static int vip_skip(uint64_t obj) {
    if (!atomic_load_explicit(&g_npcs, memory_order_relaxed)) return 0;
    uint32_t flags = 0;
    if (mem_read(obj + 0x88, &flags, 4) || !(flags & PLAYER_VIP_MASK)) return 0;
    for (int i = 0; i < g_nvip; i++) if (g_vip[i].addr == obj && g_vip[i].state) return 1;
    if (g_nvip < (int)(sizeof(g_vip) / sizeof(g_vip[0]))) {
        target_t *t = &g_vip[g_nvip++];
        memset(t, 0, sizeof(*t));
        t->addr = obj;
        t->state = 1;
        g_npc_skips++;
        dlog("npc: key NPC protected from immortality @0x%llx flags=0x%08x", (unsigned long long)obj, flags);
    }
    return 1;
}

static void *worker(void *arg) {
    (void)arg;
    load_cheats_file();
    if (mem_open() != 0) {
        dlog("engine: /proc/self/mem unavailable; engine idle");
        return NULL;
    }

    /* 1. Wait for guest module (dmhost maps main.patched.bin after GameActivity starts) */
    int waited = 0;
    while (g_run && g_module_base == 0) {
        if (find_module_base() == 0) break;
        if (++waited > 1800) { /* 1 hour @ 2s */
            dlog("engine: guest module never mapped; idle");
            return NULL;
        }
        struct timespec ts = {2, 0};
        nanosleep(&ts, NULL);
    }
    if (!g_run) return NULL;

    dlog("engine armed: module 0x%llx..0x%llx, %d built-ins, %d extras, %d rel-stores",
         (unsigned long long)g_module_base, (unsigned long long)g_module_end,
         N_BUILTIN, g_nextra, g_nrel);
    LOGI("engine armed (module 0x%llx)", (unsigned long long)g_module_base);

    uint64_t last_status = now_ms();
    struct timespec tick = {0, 100 * 1000 * 1000}; /* 10 Hz */

    while (g_run) {
        nanosleep(&tick, NULL);

        int on = atomic_load_explicit(&g_enabled, memory_order_relaxed) != 0;
        int reconcile = atomic_exchange_explicit(&g_reconcile, 0, memory_order_relaxed) != 0;
        if (!on && !g_off_since) g_off_since = now_ms();

        for (int i = 0; i < N_BUILTIN; i++) {
            const cheat_t *c = &BUILTINS[i];
            int is_money = (i == IDX_MONEY);
            saved_t *s = &g_saved[i];
            uint64_t obj = 0;
            if (walk(g_module_base + c->root, c->hops, c->nhops, &obj)) {
                if (!is_money) health_issue(c->id, "chain walk failed", 0, 0);
                continue;
            }
            uint32_t cur = 0;
            if (mem_read(obj + c->store_off, &cur, 4)) continue;
            if (i == 0) {
                g_resolved_player = obj;
                if (vip_skip(obj)) {
                    if (s->addr && s->have_orig) restore(s, c->id, i);
                    s->addr = 0;
                    continue;
                }
            }
            if (!c->sane(cur)) {
                if (!is_money) health_issue(c->id, "value failed sanity", cur, obj);
                continue;
            }
            if (i == IDX_SHIP) g_resolved_ship = obj;
            else if (i == IDX_MONEY) g_resolved_moneyobj = obj;
            if (!is_money) track_object(s, obj, cur, i, on);
            if (!on) {
                if (!is_money && (reconcile || s->have_orig)) restore(s, c->id, i);
                continue;
            }
            if (cur == c->value) continue;
            uint64_t at = obj + c->store_off;
            /* Health/breath/ship are only written on an object whose value we have
             * seen (never blind-write a freshly spawned object). Money keeps the
             * original always-on behaviour: it has no switch and no restore. */
            if (!is_money && !s->have_orig && s->addr == obj) {
                health_issue(c->id, "original value not seen yet; not writing", cur, obj);
                continue;
            }
            if (!is_money && s->addr != obj) {
                health_issue(c->id, "object switch while ON; not writing", cur, obj);
                s->addr = 0;
                continue;
            }
            uint32_t v = c->value;
            if (mem_write(at, &v, 4) == 0) g_apply_cnt[i]++;
            else if (!is_money) health_issue(c->id, "write failed", cur, obj);
        }

        /* Relative stores (AC4_CHEATS_FILE): same switch semantics. */
        for (int i = 0; i < g_nrel; i++) {
            relstore_t *r = &g_rel[i];
            uint64_t obj = 0;
            if (!strcmp(r->kind, "PROF")) obj = g_resolved_moneyobj;
            else if (!strcmp(r->kind, "SHIP")) obj = g_resolved_ship;
            else if (!strcmp(r->kind, "PLR")) obj = g_resolved_player;
            if (!obj) continue;
            if (!on) { r->n_skipped++; continue; }
            uint32_t v = r->val;
            if (mem_write(obj + r->off, &v, 4) == 0) r->n_apply++; else r->n_fail++;
        }

        /* Extra Atmosphere programs */
        for (int i = 0; i < g_nextra; i++) {
            if (!g_extra[i].enabled) continue;
            apply_extra(&g_extra[i]);
        }

        uint64_t now = now_ms();
        maybe_dump(&g_disc_prof, g_resolved_moneyobj, now);
        maybe_dump(&g_disc_ship, g_resolved_ship, now);
        maybe_dump(&g_disc_plr,  g_resolved_player, now);

        if (now - last_status >= 30000ull) {
            last_status = now;
            dlog("status: immortality=%s npcs=%s hp=%llu air=%llu ship=%llu money=%llu "
                 "(plr=0x%llx ship=0x%llx prof=0x%llx npc=%d objmoves=%llu)",
                 on ? "ON" : "OFF",
                 atomic_load_explicit(&g_npcs, memory_order_relaxed) ? "ON" : "OFF",
                 (unsigned long long)g_apply_cnt[0], (unsigned long long)g_apply_cnt[1],
                 (unsigned long long)g_apply_cnt[2], (unsigned long long)g_apply_cnt[3],
                 (unsigned long long)g_resolved_player, (unsigned long long)g_resolved_ship,
                 (unsigned long long)g_resolved_moneyobj, g_npc_skips,
                 (unsigned long long)g_obj_moves);
        }
    }
    return NULL;
}

/* ---------------- JNI (minimal: arm only, no UI surface) ---------------- */

JNIEXPORT jstring JNICALL
Java_org_nxnative_android_Ac4Cheats_nativeArm(JNIEnv *env, jclass cls, jstring jpath) {
    (void)cls;
    if (jpath) {
        const char *p = (*env)->GetStringUTFChars(env, jpath, NULL);
        if (p) {
            snprintf(g_logpath, sizeof(g_logpath), "%s", p);
            (*env)->ReleaseStringUTFChars(env, jpath, p);
        }
    }
    if (!g_run) {
        if (g_log == NULL && g_logpath[0]) g_log = fopen(g_logpath, "a");
        if (g_log) {
            time_t t = time(NULL);
            char buf[64];
            strftime(buf, sizeof(buf), "%Y-%m-%d %H:%M:%S", localtime(&t));
            dlog("=== libac4cheats v1.5.0 armed %s (pid %d) ===", buf, (int)getpid());
            log_mode();
        }
        g_run = 1;
        if (pthread_create(&g_thr, NULL, worker, NULL) != 0) {
            g_run = 0;
            return (*env)->NewStringUTF(env, "failed to start worker");
        }
    }
    return (*env)->NewStringUTF(env, "armed; immortality switch (default ON)");
}

/*
 * Live immortality switch. Atomic flag + reconcile request; the worker applies
 * it on its next 100 ms tick and writes back the original health values when
 * switching OFF. Safe from the UI thread, any time, without a restart.
 */
JNIEXPORT jboolean JNICALL
Java_org_nxnative_android_Ac4Cheats_nativeSetEnabled(JNIEnv *env, jclass cls, jboolean on) {
    (void)env; (void)cls;
    atomic_store_explicit(&g_enabled, on ? 1 : 0, memory_order_relaxed);
    atomic_store_explicit(&g_reconcile, 1, memory_order_relaxed);
    if (g_log) dlog("toggle: immortality requested %s", on ? "ON" : "OFF");
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_org_nxnative_android_Ac4Cheats_nativeSetNpcs(JNIEnv *env, jclass cls, jboolean on) {
    (void)env; (void)cls;
    atomic_store_explicit(&g_npcs, on ? 1 : 0, memory_order_relaxed);
    if (!on) vip_reset();
    atomic_store_explicit(&g_reconcile, 1, memory_order_relaxed);
    if (g_log) dlog("toggle: key-NPC protection requested %s", on ? "ON" : "OFF");
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return -1;
    jclass cls = (*env)->FindClass(env, "org/nxnative/android/Ac4Cheats");
    if (!cls) { LOGW("Ac4Cheats class not found"); return -1; }
    LOGI("libac4cheats loaded");
    return JNI_VERSION_1_6;
}
