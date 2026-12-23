// Lets cores open games in the folder the player picked. Android gives access to those by content
// address only, never by path, but cores want a path. So such games get a made-up path under
// kRoot, and this library stands in for the few C library functions that take one.
//
// It is linked with "-z global": the linker looks here first for every library loaded after it.
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>

static constexpr char kRoot[] = "/emberdeck-games/"; // same as LinkedFiles.ROOT
static JavaVM *gVm = nullptr;
static jclass gClass = nullptr;
static jmethodID gOpen = nullptr;

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass cls = env->FindClass("com/emberdeck/emu/library/LinkedFiles");
    if (!cls) return JNI_ERR;
    gClass = static_cast<jclass>(env->NewGlobalRef(cls));
    gOpen = env->GetStaticMethodID(gClass, "openFd", "(Ljava/lang/String;)I");
    if (!gOpen) return JNI_ERR;
    gVm = vm;
    return JNI_VERSION_1_6;
}

/** Looked up on every call. That is quick next to opening a file, and needs no locking here. */
template <typename F> static F libc(const char *name) { return reinterpret_cast<F>(dlsym(RTLD_NEXT, name)); }
#define REAL(name) const auto real = libc<decltype(&::name)>(#name)

static bool linked(const char *path) { return path && strncmp(path, kRoot, sizeof(kRoot) - 1) == 0; }

/** A descriptor of its own every time, so that readers don't move each other's position. */
static int openLinked(const char *path, int flags) {
    if ((flags & O_ACCMODE) != O_RDONLY) { errno = EROFS; return -1; }
    if (!gVm) { errno = ENOENT; return -1; }
    JNIEnv *env = nullptr;
    const bool attach = gVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_EDETACHED;
    if (attach && gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) { errno = ENOENT; return -1; }
    int fd = -1;
    if (jstring text = env->NewStringUTF(path)) {
        fd = env->CallStaticIntMethod(gClass, gOpen, text);
        env->DeleteLocalRef(text);
    }
    if (env->ExceptionCheck()) { env->ExceptionClear(); fd = -1; }
    if (attach) gVm->DetachCurrentThread();
    if (fd < 0) errno = ENOENT;
    return fd;
}

static int statLinked(const char *path, struct stat *out) {
    const int fd = openLinked(path, O_RDONLY);
    if (fd < 0) return -1;
    const int result = fstat(fd, out);
    close(fd);
    return result;
}

static mode_t modeOf(int flags, va_list args) {
    return flags & (O_CREAT | O_TMPFILE) ? static_cast<mode_t>(va_arg(args, int)) : 0;
}

#pragma GCC visibility push(default)
#pragma clang diagnostic ignored "-Wnullability-completeness"
#undef open
#undef openat
extern "C" {
int open(const char *path, int flags, ...) {
    if (linked(path)) return openLinked(path, flags);
    va_list args; va_start(args, flags); const mode_t mode = modeOf(flags, args); va_end(args);
    const auto real = libc<int (*)(const char *, int, ...)>("open");
    return real(path, flags, mode);
}
int open64(const char *path, int flags, ...) {
    va_list args; va_start(args, flags); const mode_t mode = modeOf(flags, args); va_end(args);
    return open(path, flags, mode);
}
int openat(int dir, const char *path, int flags, ...) {
    if (linked(path)) return openLinked(path, flags);
    va_list args; va_start(args, flags); const mode_t mode = modeOf(flags, args); va_end(args);
    const auto real = libc<int (*)(int, const char *, int, ...)>("openat");
    return real(dir, path, flags, mode);
}
int openat64(int dir, const char *path, int flags, ...) {
    va_list args; va_start(args, flags); const mode_t mode = modeOf(flags, args); va_end(args);
    return openat(dir, path, flags, mode);
}
int __open_2(const char *path, int flags) {
    if (linked(path)) return openLinked(path, flags);
    const auto real = libc<int (*)(const char *, int)>("__open_2");
    return real(path, flags);
}
int __openat_2(int dir, const char *path, int flags) {
    if (linked(path)) return openLinked(path, flags);
    const auto real = libc<int (*)(int, const char *, int)>("__openat_2");
    return real(dir, path, flags);
}
FILE *fopen(const char *path, const char *mode) {
    if (linked(path)) {
        const int fd = openLinked(path, strpbrk(mode, "wa+") ? O_RDWR : O_RDONLY);
        return fd < 0 ? nullptr : fdopen(fd, "rb");
    }
    REAL(fopen);
    return real(path, mode);
}
FILE *fopen64(const char *path, const char *mode) { return fopen(path, mode); }
int stat(const char *path, struct stat *out) {
    if (linked(path)) return statLinked(path, out);
    const auto real = libc<int (*)(const char *, struct stat *)>("stat");
    return real(path, out);
}
int stat64(const char *path, struct stat64 *out) { return stat(path, reinterpret_cast<struct stat *>(out)); }
int lstat(const char *path, struct stat *out) {
    if (linked(path)) return statLinked(path, out);
    const auto real = libc<int (*)(const char *, struct stat *)>("lstat");
    return real(path, out);
}
int lstat64(const char *path, struct stat64 *out) { return lstat(path, reinterpret_cast<struct stat *>(out)); }
int fstatat(int dir, const char *path, struct stat *out, int flags) {
    if (linked(path)) return statLinked(path, out);
    const auto real = libc<int (*)(int, const char *, struct stat *, int)>("fstatat");
    return real(dir, path, out, flags);
}
int fstatat64(int dir, const char *path, struct stat64 *out, int flags) {
    return fstatat(dir, path, reinterpret_cast<struct stat *>(out), flags);
}
int access(const char *path, int mode) {
    if (linked(path)) {
        struct stat ignored;
        if (mode & W_OK) { errno = EROFS; return -1; }
        return statLinked(path, &ignored);
    }
    REAL(access);
    return real(path, mode);
}
}
#pragma GCC visibility pop
