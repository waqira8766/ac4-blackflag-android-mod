/*
 * libcheatmenu.so — AC4 Black Flag (DroidPlay port) offline cheat engine.
 *
 * Runs inside the game process, finds the guest module image
 * (code/main.patched.bin; module-relative offsets equal the Atmosphere
 * "main" offsets for build 85F5D5AB6187F602...), and applies the selected
 * cheats on a periodic thread by translating published Atmosphere cheat
 * programs (opcodes 0x0 static store, 0x5 load, 0x6 store, 0x7 arithmetic)
 * to native memory accesses.
 *
 * Only programs whose offsets are verified against the shipped binary are
 * built in. Additional programs can be loaded at runtime from an
 * Atmosphere-format cheat file (AC4_CHEATS_FILE) — nothing guessed.
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>
#include <pthread.h>
#include <unistd.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <android/log.h>

#define TAG "ac4cheat"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

/* ---------------- Atmosphere-format decoder ---------------- */

typedef struct {
    uint32_t op;          /* 0 static, 5 load, 6 store, 7 add */
    uint8_t reg;
    uint8_t base;         /* 0 = module, 1 = register-relative, 2 = heap (unsupported) */
    uint8_t width;        /* bytes: 1/2/4/8 */
    uint8_t is_add;
    int64_t imm;
    uint64_t value;
} insn_t;

static int decode(const uint32_t *w, int n, insn_t *out) {
    if (n < 1) return 0;
    uint32_t first = w[0];
    uint32_t op = first >> 28;
    memset(out, 0, sizeof(*out));
    switch (op) {
    case 5: {
        if (n < 2) return 0;
        uint32_t t   = (first >> 24) & 0xF;   /* 1/2/4/8 bytes */
        uint32_t r   = (first >> 16) & 0xF;
        uint32_t rel = (first >> 12) & 0xF;   /* 0 fixed, 1 register-relative */
        out->op = 5;
        out->reg = r;
        out->width = t;
        out->base = rel == 1 ? 1 : 0;
        out->imm = (int32_t)w[1];
        return 2;
    }
    case 7: {
        if (n < 2) return 0;
        uint32_t r = (first >> 16) & 0xF;
        uint32_t c = (first >> 12) & 0xF;
        out->op = 7;
        out->reg = r;
        out->is_add = c == 0;
        out->imm = (int32_t)w[1];
        return 2;
    }
    case 6: {
        uint32_t t = (first >> 24) & 0xF;
        uint32_t r = (first >> 16) & 0xF;
        if (n < 3) return 0;
        out->op = 6;
        out->reg = r;
        out->width = t == 8 ? 8 : t == 4 ? 4 : t == 2 ? 2 : 1;
        out->imm = (int32_t)w[1];
        out->value = (uint64_t)w[2];
        if (out->width == 8) {
            if (n < 4) return 0;
            out->value |= ((uint64_t)w[3]) << 32;
            return 4;
        }
        return 3;
    }
    case 0: { /* static store: 0TMR00AA addr value(value) */
        uint32_t t = (first >> 24) & 0xF;
        uint32_t m = (first >> 20) & 0xF;
        if (n < 3) return 0;
        out->op = 0;
        out->width = t == 8 ? 8 : t == 4 ? 4 : t == 2 ? 2 : 1;
        out->base = m == 0 ? 0 : 2;  /* heap/alias unsupported on this port */
        out->imm = (int32_t)w[1];
        out->value = (uint64_t)w[2];
        if (out->width == 8) {
            if (n < 4) return 0;
            out->value |= ((uint64_t)w[3]) << 32;
            return 4;
        }
        return 3;
    }
    default:
        return -1;
    }
}

/* ---------------- guest memory ---------------- */

static uint64_t g_module_base = 0;
static int g_module_size = 0;

static int find_module_base(void) {
    FILE *f = fopen("/proc/self/maps", "r");
    if (!f) return -1;
    char line[512];
    uint64_t lo = 0, hi = 0;
    while (fgets(line, sizeof(line), f)) {
        char path[256]; path[0] = 0;
        uint64_t s, e;
        if (sscanf(line, "%lx-%lx %*s %*s %*s %*s %255[^\n]", &s, &e, path) < 2) continue;
        if (!strstr(path, "main.patched.bin")) continue;
        if (lo == 0 || s < lo) lo = s;
        if (e > hi) hi = e;
    }
    fclose(f);
    if (lo == 0) return -1;
    g_module_base = lo;
    g_module_size = (int)(hi - lo);
    LOGI("guest module base=0x%llx size=0x%x", (unsigned long long)lo, g_module_size);
    return 0;
}

static int g_ok_addr(uint64_t a) {
    return a >= 0x10000 && a < 0x1000000000000ULL && !(a & 1);
}
static int g_read(uint64_t a, void *out, int width) {
    if (!g_ok_addr(a)) return -1;
    memcpy(out, (void *)a, width);
    return 0;
}
static int g_write(uint64_t a, const void *val, int width) {
    if (!g_ok_addr(a)) return -1;
    memcpy((void *)a, val, width);
    return 0;
}

/* ---------------- program representation ---------------- */

#define MAX_PROG 64
#define MAX_NAME 64

typedef struct {
    char id[MAX_NAME];
    char name[MAX_NAME];
    int enabled;
    int fixed_value;                 /* 1: value settable from Java */
    uint64_t value_override;        /* active when fixed_value==1 and override_set */
    int override_set;
    uint32_t prog[MAX_PROG];
    int prog_len;
    int verified;                   /* 1: built-in, shipped-binary-verified */
    uint64_t n_apply, n_fail;
    char last_err[96];
} cheat_t;

static cheat_t g_cheats[64];
static int g_ncheats = 0;

static void add_cheat(const char *id, const char *name, int fixed_value,
                      int verified, const uint32_t *prog, int len) {
    if (g_ncheats >= (int)(sizeof(g_cheats) / sizeof(g_cheats[0]))) return;
    cheat_t *c = &g_cheats[g_ncheats++];
    memset(c, 0, sizeof(*c));
    snprintf(c->id, sizeof(c->id), "%s", id);
    snprintf(c->name, sizeof(c->name), "%s", name);
    c->fixed_value = fixed_value;
    c->verified = verified;
    if (len > MAX_PROG) len = MAX_PROG;
    memcpy(c->prog, prog, len * sizeof(uint32_t));
    c->prog_len = len;
}

/*
 * Built-in programs — offsets verified against the shipped main.patched.bin
 * image (build 85F5D5AB6187F602) and the published Atmosphere programs for
 * that exact build. Values marked fixed_value=1 are configurable from Java;
 * the published default is kept as-is until overridden.
 */

/* [Inf Health] */
static const uint32_t P_HEALTH[] = {
    0x580F0000u, 0x059BBA60u,
    0x580F1000u, 0x00000078u,
    0x580F1000u, 0x00000140u,
    0x580F1000u, 0x00000030u,
    0x580F1000u, 0x000000D8u,
    0x580F1000u, 0x00000040u,
    0x780F0000u, 0x000000A8u,
    0x640F0000u, 0x00000000u, 0x00C80000u,
};
/* [Inf Air] — underwater breath */
static const uint32_t P_AIR[] = {
    0x580F0000u, 0x059BBA60u,
    0x580F1000u, 0x00000078u,
    0x580F1000u, 0x00000140u,
    0x580F1000u, 0x00000030u,
    0x580F1000u, 0x000000D8u,
    0x580F1000u, 0x00000040u,
    0x780F0000u, 0x000000E0u,
    0x640F0000u, 0x00000000u, 0x3F800000u,
};
/* [inf ship health] — the Jackdaw */
static const uint32_t P_SHIP[] = {
    0x580F0000u, 0x05494F28u,
    0x580F1000u, 0x00000010u,
    0x580F1000u, 0x00000008u,
    0x580F1000u, 0x00000030u,
    0x580F1000u, 0x000002D0u,
    0x780F0000u, 0x00000158u,
    0x640F0000u, 0x00000000u, 0x46FA0000u,
};
/* [Infinite Money] — Reales; value configurable */
static const uint32_t P_MONEY[] = {
    0x580F0000u, 0x05A800D0u,
    0x580F1000u, 0x00000080u,
    0x580F1000u, 0x00000030u,
    0x580F1000u, 0x000000C8u,
    0x580F1000u, 0x00000068u,
    0x580F1000u, 0x00000008u,
    0x780F0000u, 0x00000060u,
    0x640F0000u, 0x00000000u, 0x3B9AC9FFu,
};
/* [Speed Up] — value configurable (published default 4.0f) */
static const uint32_t P_SPEED[] = {
    0x580F0000u, 0x05A13418u,
    0x580F1000u, 0x00000018u,
    0x580F1000u, 0x00000008u,
    0x580F1000u, 0x00000000u,
    0x580F1000u, 0x00000040u,
    0x580F1000u, 0x000001E8u,
    0x580F1000u, 0x00000170u,
    0x580F1000u, 0x00000028u,
    0x780F0000u, 0x00000008u,
    0x640F0000u, 0x00000000u, 0x40800000u,
};
/*
 * [Infinite/Max Health]: published as an 8-byte store at +0x100 whose second
 * word the public listing does not carry; only the verified 32-bit part
 * (0x00FF00FF at +0x100) is applied.
 */
static const uint32_t P_MAXHEALTH[] = {
    0x580F0000u, 0x059BBA60u,
    0x580F1000u, 0x00000078u,
    0x580F1000u, 0x00000140u,
    0x580F1000u, 0x00000030u,
    0x580F1000u, 0x000000D8u,
    0x580F1000u, 0x00000040u,
    0x780F0000u, 0x000000A8u,
    0x640F0000u, 0x00000100u, 0x00FF00FFu,
};

static void load_builtin(void) {
    if (g_ncheats) return;
    add_cheat("health",     "Unlimited health",         0, 1, P_HEALTH,     sizeof(P_HEALTH)/4);
    add_cheat("max_health", "Max health bar",            0, 1, P_MAXHEALTH, sizeof(P_MAXHEALTH)/4);
    add_cheat("air",        "Unlimited underwater breath", 0, 1, P_AIR,     sizeof(P_AIR)/4);
    add_cheat("ship",       "Jackdaw invincibility",     0, 1, P_SHIP,      sizeof(P_SHIP)/4);
    add_cheat("money",      "Unlimited Reales",          1, 1, P_MONEY,     sizeof(P_MONEY)/4);
    add_cheat("speed",      "Speed up",                  1, 1, P_SPEED,     sizeof(P_SPEED)/4);
}

/* Atmosphere-format cheat file loader (codes the user/analysis verified). */
static void load_cheats_file(void) {
    const char *path = getenv("AC4_CHEATS_FILE");
    if (!path || !*path) return;
    FILE *f = fopen(path, "r");
    if (!f) return;
    char line[512];
    char name[MAX_NAME] = "extra";
    char id[MAX_NAME];
    static uint32_t prog[MAX_PROG];
    int len = 0;
    int started = 0;
    while (fgets(line, sizeof(line), f)) {
        if (line[0] == '[') {
            if (started && len > 0) {
                /* register previous */
                snprintf(id, sizeof(id), "x_%s", name);
                for (int i = 0; i < g_ncheats; i++) {
                    if (!strcmp(g_cheats[i].id, id)) { g_cheats[i].prog_len = len; memcpy(g_cheats[i].prog, prog, len*4); len = 0; break; }
                }
                if (len) { add_cheat(id, name, 0, 0, prog, len); len = 0; }
            }
            char *e = strchr(line, ']');
            if (e) { *e = 0; snprintf(name, sizeof(name), "%s", line + 1); started = 1; }
        } else {
            char *p = line;
            while (*p == ' ' || *p == '\t') p++;
            if (!*p || *p == '\n' || *p == '#') continue;
            uint32_t w1 = 0, w2 = 0, w3 = 0;
            int nw = sscanf(p, "%x %x %x", &w1, &w2, &w3);
            if (nw >= 1 && len + 4 <= MAX_PROG) {
                prog[len++] = w1;
                if (nw >= 2) prog[len++] = w2; else prog[len++] = 0;
                if (nw >= 3) prog[len++] = w3; else prog[len++] = 0;
            }
        }
    }
    if (started && len > 0) {
        snprintf(id, sizeof(id), "x_%s", name);
        add_cheat(id, name, 0, 0, prog, len);
    }
    fclose(f);
    LOGI("cheat file loaded: %s (%d total)", path, g_ncheats);
}

/* ---------------- engine ---------------- */

static pthread_t g_thr;
static volatile int g_run = 0;
static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static char g_status[512];

static int apply_cheat(cheat_t *c, int probe_only, char *probe, size_t probe_sz) {
    uint64_t regs[16] = {0};
    const uint32_t *w = c->prog;
    int n = c->prog_len;
    int i = 0, rc = 0, steps = 0;
    while (i < n) {
        insn_t in;
        int used = decode(w + i, n - i, &in);
        if (used <= 0) {
            snprintf(c->last_err, sizeof(c->last_err), "bad opcode @%d", i);
            if (probe) snprintf(probe, probe_sz, "%s", c->last_err);
            return -1;
        }
        i += used;
        if (in.op == 5) {
            uint64_t addr = (in.base == 1) ? regs[in.reg] + in.imm : g_module_base + in.imm;
            if (in.width == 8) {
                uint64_t v;
                if (g_read(addr, &v, 8)) { snprintf(c->last_err, sizeof(c->last_err), "load64 @%llx", (unsigned long long)addr); if (probe) snprintf(probe, probe_sz, "%s", c->last_err); return -1; }
                regs[in.reg] = v;
            } else {
                uint32_t v = 0;
                if (g_read(addr, &v, in.width)) { snprintf(c->last_err, sizeof(c->last_err), "load%d @%llx", in.width, (unsigned long long)addr); if (probe) snprintf(probe, probe_sz, "%s", c->last_err); return -1; }
                regs[in.reg] = v;
            }
            steps++;
        } else if (in.op == 7) {
            if (in.is_add) regs[in.reg] += (uint64_t)in.imm;
        } else if (in.op == 6 || in.op == 0) {
            uint64_t addr = (in.op == 6) ? regs[in.reg] + in.imm : g_module_base + in.imm;
            uint64_t val = in.value;
            if (in.op == 6 && c->override_set) val = c->value_override;
            if (in.op == 0 && in.base != 0) { rc = 2; break; } /* heap region unsupported */
            if (probe_only) {
                snprintf(probe, probe_sz, "%s: [%s+%#llx] = %#llx (%d hops)",
                         c->id, in.op == 0 ? "main" : "ptr",
                         (unsigned long long)(in.op == 0 ? in.imm : (addr - g_module_base)),
                         (unsigned long long)val, steps);
                return 2;
            }
            if (g_write(addr, &val, in.width)) { snprintf(c->last_err, sizeof(c->last_err), "write @%llx", (unsigned long long)addr); if (probe) snprintf(probe, probe_sz, "%s", c->last_err); return -1; }
            rc = 1;
        }
    }
    return rc;
}

static void *worker(void *arg) {
    (void)arg;
    struct timespec ts = {0, 66 * 1000 * 1000}; /* ~15 Hz */
    while (g_run) {
        pthread_mutex_lock(&g_mu);
        for (int i = 0; i < g_ncheats; i++) {
            if (!g_cheats[i].enabled) continue;
            int rc = apply_cheat(&g_cheats[i], 0, NULL, 0);
            if (rc == 1) g_cheats[i].n_apply++;
            else if (rc < 0) g_cheats[i].n_fail++;
        }
        pthread_mutex_unlock(&g_mu);
        nanosleep(&ts, NULL);
    }
    return NULL;
}

/* ---------------- JNI ---------------- */

static pthread_once_t g_once = PTHREAD_ONCE_INIT;

static void init_once(void) {
    load_builtin();
    load_cheats_file();
    find_module_base();
    /* NOTE: no "ready"/"armed" wording while the guest module is unmapped —
       Java's arm() loop keys on "armed" and must keep retrying until the
       worker thread is actually running. */
    snprintf(g_status, sizeof(g_status),
             "engine loaded; guest base %s (%d cheats: %d verified built-in)",
             g_module_base ? "found" : "not mapped yet", g_ncheats,
             (g_ncheats >= 6) ? 6 : g_ncheats);
    LOGI("%s", g_status);
}

static jstring JNI_init(JNIEnv *env, jclass cls) {
    (void)cls;
    pthread_once(&g_once, init_once);
    if (g_module_base == 0) find_module_base();
    if (g_module_base == 0)
        return (*env)->NewStringUTF(env, "engine loaded; guest module not mapped yet — start the game world first");
    if (!g_run) {
        g_run = 1;
        pthread_create(&g_thr, NULL, worker, NULL);
    }
    snprintf(g_status, sizeof(g_status),
             "armed; guest base 0x%llx (%d cheats: %d verified built-in)",
             (unsigned long long)g_module_base, g_ncheats,
             (g_ncheats >= 6) ? 6 : g_ncheats);
    return (*env)->NewStringUTF(env, g_status);
}

static jstring JNI_id(JNIEnv *env, jclass cls, jint idx) {
    (void)cls;
    pthread_once(&g_once, init_once);
    if (idx < 0 || idx >= g_ncheats) return NULL;
    return (*env)->NewStringUTF(env, g_cheats[idx].id);
}

static jint JNI_count(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    pthread_once(&g_once, init_once);
    return g_ncheats;
}

static jstring JNI_info(JNIEnv *env, jclass cls, jint idx) {
    (void)cls;
    pthread_once(&g_once, init_once);
    if (idx < 0 || idx >= g_ncheats) return NULL;
    char buf[160];
    snprintf(buf, sizeof(buf), "%s\t%d\t%d\t%llu\t%llu\t%s",
             g_cheats[idx].name, g_cheats[idx].verified, g_cheats[idx].fixed_value,
             (unsigned long long)g_cheats[idx].n_apply, (unsigned long long)g_cheats[idx].n_fail,
             g_cheats[idx].last_err[0] ? g_cheats[idx].last_err : "-");
    return (*env)->NewStringUTF(env, buf);
}

static void JNI_set(JNIEnv *env, jclass cls, jint idx, jboolean on) {
    (void)env; (void)cls;
    pthread_once(&g_once, init_once);
    if (idx < 0 || idx >= g_ncheats) return;
    pthread_mutex_lock(&g_mu);
    g_cheats[idx].enabled = on ? 1 : 0;
    pthread_mutex_unlock(&g_mu);
    LOGI("cheat %s -> %s", g_cheats[idx].id, on ? "on" : "off");
}

static void JNI_value(JNIEnv *env, jclass cls, jint idx, jlong v) {
    (void)env; (void)cls;
    pthread_once(&g_once, init_once);
    if (idx < 0 || idx >= g_ncheats || !g_cheats[idx].fixed_value) return;
    pthread_mutex_lock(&g_mu);
    g_cheats[idx].value_override = (uint64_t)v;
    g_cheats[idx].override_set = 1;
    pthread_mutex_unlock(&g_mu);
    LOGI("cheat %s value -> %#llx", g_cheats[idx].id, (unsigned long long)v);
}

static jstring JNI_probe(JNIEnv *env, jclass cls) {
    (void)cls;
    pthread_once(&g_once, init_once);
    if (g_module_base == 0) find_module_base();
    char buf[4096];
    buf[0] = 0;
    snprintf(buf, sizeof(buf), "module base 0x%llx size 0x%x\n",
             (unsigned long long)g_module_base, g_module_size);
    pthread_mutex_lock(&g_mu);
    for (int i = 0; i < g_ncheats; i++) {
        char p[256]; p[0] = 0;
        apply_cheat(&g_cheats[i], 1, p, sizeof(p));
        snprintf(buf + strlen(buf), sizeof(buf) - strlen(buf),
                 "[%s] %s — %s, applied %llux, failed %llux\n    %s\n",
                 g_cheats[i].id, g_cheats[i].name,
                 g_cheats[i].enabled ? "ON" : "off",
                 (unsigned long long)g_cheats[i].n_apply,
                 (unsigned long long)g_cheats[i].n_fail,
                 p[0] ? p : "-");
    }
    pthread_mutex_unlock(&g_mu);
    return (*env)->NewStringUTF(env, buf);
}

static void JNI_term(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    if (g_run) { g_run = 0; pthread_join(g_thr, NULL); }
}

static const JNINativeMethod kM[] = {
    {"nativeInit",  "()Ljava/lang/String;",              (void *)JNI_init},
    {"nativeCount", "()I",                                (void *)JNI_count},
    {"nativeId",    "(I)Ljava/lang/String;",              (void *)JNI_id},
    {"nativeInfo",  "(I)Ljava/lang/String;",              (void *)JNI_info},
    {"nativeSet",   "(IZ)V",                              (void *)JNI_set},
    {"nativeValue", "(IJ)V",                              (void *)JNI_value},
    {"nativeProbe", "()Ljava/lang/String;",               (void *)JNI_probe},
    {"nativeTerm",  "()V",                                (void *)JNI_term},
};

jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return -1;
    jclass cls = (*env)->FindClass(env, "org/nxnative/android/Cheats");
    if (!cls) { LOGW("Cheats class not found"); return -1; }
    if ((*env)->RegisterNatives(env, cls, kM, sizeof(kM) / sizeof(kM[0])) != 0) {
        LOGW("RegisterNatives failed");
        return -1;
    }
    LOGI("libcheatmenu loaded");
    return JNI_VERSION_1_6;
}
