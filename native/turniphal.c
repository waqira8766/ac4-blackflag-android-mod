/*
 * libturniphal.so — Vulkan HAL shim for the DroidPlay AC4 port.
 *
 * The bundled adrenotools expects a driver .so that exports
 * vkGetInstanceProcAddr directly (dmhost dlsyms it after
 * adrenotools_open_libvulkan). The vauzi "Turnip 710/720/722" Mesa driver is
 * an Android Vulkan HAL module: it exports only `HMI` (hw_module_t,
 * id "vulkan") whose methods->open() returns a 0x90-byte device with
 *   +0x78 vkEnumerateInstanceExtensionProperties
 *   +0x80 vkCreateInstance
 *   +0x88 vkGetInstanceProcAddr
 * (all verified statically against the shipped driver binary).
 *
 * This shim forwards the standard loader entry points into that device. The
 * real driver file is loaded through a memfd copy (app storage is noexec).
 * The driver itself is not modified in any way.
 */
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <unistd.h>
#include <sys/syscall.h>
#include <android/log.h>

#define TAG "ac4turnip"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

#define VK_ERROR_INITIALIZATION_FAILED (-3L)

static void *g_drv = NULL;
static long (*g_gipa)(const void *, const char *) = NULL;
static long (*g_create)(const void *, const void *, void *) = NULL;
static long (*g_enumext)(const void *, void *) = NULL;

static int load_driver(void) {
    const char *path = getenv("AC4_TURNIP_HAL");
    if (!path || !*path) { LOGW("AC4_TURNIP_HAL not set"); return -1; }
    int fd = open(path, O_RDONLY);
    if (fd < 0) { LOGW("open %s: %s", path, strerror(errno)); return -1; }
    int mfd = (int)syscall(__NR_memfd_create, "turnip-driver", 1 /* MFD_CLOEXEC */);
    if (mfd < 0) { close(fd); LOGW("memfd_create: %s", strerror(errno)); return -1; }
    char buf[65536];
    ssize_t r;
    size_t total = 0;
    while ((r = read(fd, buf, sizeof(buf))) > 0) {
        ssize_t w = 0;
        while (w < r) {
            ssize_t k = write(mfd, (char *)buf + w, r - w);
            if (k <= 0) { close(fd); close(mfd); LOGW("memfd write: %s", strerror(errno)); return -1; }
            w += k;
        }
        total += (size_t)r;
    }
    close(fd);
    if (total < 1024) { close(mfd); LOGW("driver file too small (%zu)", total); return -1; }
    char fdpath[64];
    snprintf(fdpath, sizeof(fdpath), "/proc/self/fd/%d", mfd);
    g_drv = dlopen(fdpath, RTLD_NOW | RTLD_LOCAL);
    if (!g_drv) { LOGW("dlopen driver: %s", dlerror()); close(mfd); return -1; }
    /* keep mfd open: the dlopen handle references it; leak is intentional */

    void *sym = dlsym(g_drv, "HMI");
    if (!sym) { LOGW("driver has no HMI symbol (not a HAL module)"); return -1; }
    void *methods = *(void **)((char *)sym + 0x18);
    if (!methods) { LOGW("HMI->methods null"); return -1; }
    void *open_fn = *(void **)methods;
    if (!open_fn) { LOGW("HMI->methods->open null"); return -1; }
    int (*open_dev)(const void *, const char *, void **) = (int (*)(const void *, const char *, void **))open_fn;
    void *dev = NULL;
    int rc = open_dev(sym, "vk", &dev);
    if (rc != 0 || !dev) { LOGW("HMI open(\"vk\") rc=%d", rc); return -1; }
    g_enumext = *(long (**)(const void *, void *))((char *)dev + 0x78);
    g_create = *(long (**)(const void *, const void *, void *))((char *)dev + 0x80);
    g_gipa = *(long (**)(const void *, const char *))((char *)dev + 0x88);
    if (!g_gipa) { LOGW("device+0x88 (vkGetInstanceProcAddr) null"); return -1; }
    LOGI("Turnip HAL driver loaded from %s (%zu bytes); gipa=%p create=%p enumext=%p",
         path, total, (void *)g_gipa, (void *)g_create, (void *)g_enumext);
    return 0;
}

__attribute__((visibility("default")))
long vkGetInstanceProcAddr(const void *instance, const char *name) {
    if (!g_gipa && load_driver() != 0) return 0;
    return g_gipa(instance, name);
}

__attribute__((visibility("default")))
long vkCreateInstance(const void *ci, const void *alloc, void *out) {
    if (!g_create && load_driver() != 0) return VK_ERROR_INITIALIZATION_FAILED;
    return g_create(ci, alloc, out);
}

__attribute__((visibility("default")))
long vkEnumerateInstanceExtensionProperties(const void *layer, void *props) {
    if (!g_enumext && load_driver() != 0) return VK_ERROR_INITIALIZATION_FAILED;
    return g_enumext(layer, props);
}

__attribute__((constructor))
static void ctor(void) {
    const char *p = getenv("AC4_TURNIP_HAL");
    LOGI("libturniphal ready (AC4_TURNIP_HAL=%s)", p ? p : "<unset>");
}
