// Preloaded into an unmodified copy of the TV's capture tool (/vendor/bin/CaptureCmd.bin).
//
// The tool opens the capture HAL, allocates one frame buffer, calls setCaptureInfo + captureOnce, writes the frame
// to a file and exits. This library turns that single shot into a stream: inside the tool's captureOnce call it
// repeats setCaptureInfo + captureOnce and writes each frame to fd 3, until the reader goes away or it is asked to
// stop (SIGTERM, SIGHUP, SIGINT). The tool then closes its capture slot as usual. It must not be killed: the service
// never takes back the slot of a dead client.
//
// Everything is found by symbol name, never by address, so a rebuilt tool keeps working as long as the HAL
// interface (vendor.mediatek.hardware.capture@1.0) stays the same. If any piece is missing, the hooks pass
// straight through and the tool behaves as normal; the app then falls back to running it frame by frame.
//
// Environment:
//   HALO_FRAME   size of one frame in bytes (width * height * 4)
//   HALO_FD      where frames go (default 3)
//   HALO_NOSLEEP skip the tool's long start-up sleep

#include <dlfcn.h>
#include <errno.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/types.h>
#include <unistd.h>
#include <signal.h>

// Stand-in for android::hardware::Return<void>. A user-provided destructor makes it non-trivial, so the ABI
// passes it the same way as the real type: through a hidden pointer (r0 on arm, x8 on arm64). The real object
// is smaller than this; the first int is the exception code, 0 when the call worked.
struct HidlReturn {
    HidlReturn() {}
    ~HidlReturn() {}
    int exception;
    char rest[60];
};

namespace {

using SetInfoFn = HidlReturn (*)(void* self, int id, const void* info);
using CaptureFn = HidlReturn (*)(void* self, int id);
using MmapFn = void* (*)(void*, size_t, int, int, int, off_t);

void* next(const char* name) { return dlsym(RTLD_NEXT, name); }

size_t frameBytes() {
    static size_t n = [] {
        const char* e = getenv("HALO_FRAME");
        return e ? (size_t)strtoul(e, nullptr, 10) : (size_t)0;
    }();
    return n;
}

int outFd() {
    const char* e = getenv("HALO_FD");
    return e ? atoi(e) : 3;
}

void* gFrame = nullptr;          // the tool's mapping of the frame buffer
const void* gInfo = nullptr;     // the CaptureInfo the tool last passed
SetInfoFn gSetInfo = nullptr;
volatile sig_atomic_t gStop = 0;

void remember(void* p, size_t len) {
    if (p != MAP_FAILED && frameBytes() && len == frameBytes()) gFrame = p;
}

bool writeAll(int fd, const void* data, size_t len) {
    const char* p = static_cast<const char*>(data);
    while (len) {
        ssize_t w = write(fd, p, len);
        if (w < 0 && errno == EINTR && !gStop) continue;
        if (w <= 0) return false;
        p += w;
        len -= (size_t)w;
    }
    return true;
}

}  // namespace

extern "C" {

void* mmap(void* addr, size_t len, int prot, int flags, int fd, off_t off) {
    static MmapFn real = (MmapFn)next("mmap");
    void* p = real(addr, len, prot, flags, fd, off);
    if (fd >= 0) remember(p, len);
    return p;
}

#if !defined(__LP64__)
void* mmap64(void* addr, size_t len, int prot, int flags, int fd, off64_t off) {
    using Mmap64Fn = void* (*)(void*, size_t, int, int, int, off64_t);
    static Mmap64Fn real = (Mmap64Fn)next("mmap64");
    void* p = real(addr, len, prot, flags, fd, off);
    if (fd >= 0) remember(p, len);
    return p;
}
#endif

// The tool waits a fixed time after switching capture on; not needed when frames are requested in a loop.
int usleep(useconds_t us) {
    using UsleepFn = int (*)(useconds_t);
    static UsleepFn real = (UsleepFn)next("usleep");
    static const bool skip = getenv("HALO_NOSLEEP") != nullptr;
    if (skip && us >= 200000) return 0;
    return real(us);
}

}  // extern "C"

// vendor::mediatek::hardware::capture::V1_0::BpHwCapture::setCaptureInfo(int, CaptureInfo const&)
__attribute__((visibility("default"), used))
HidlReturn hookSetInfo(void* self, int id, const void* info)
    __asm__("_ZN6vendor8mediatek8hardware7capture4V1_011BpHwCapture14setCaptureInfoEiRKNS3_11CaptureInfoE");
HidlReturn hookSetInfo(void* self, int id, const void* info) {
    if (!gSetInfo) gSetInfo = (SetInfoFn)next(
        "_ZN6vendor8mediatek8hardware7capture4V1_011BpHwCapture14setCaptureInfoEiRKNS3_11CaptureInfoE");
    gInfo = info;
    return gSetInfo(self, id, info);
}

// vendor::mediatek::hardware::capture::V1_0::BpHwCapture::captureOnce(int)
__attribute__((visibility("default"), used))
HidlReturn hookCapture(void* self, int id)
    __asm__("_ZN6vendor8mediatek8hardware7capture4V1_011BpHwCapture11captureOnceEi");
HidlReturn hookCapture(void* self, int id) {
    static CaptureFn real = (CaptureFn)next(
        "_ZN6vendor8mediatek8hardware7capture4V1_011BpHwCapture11captureOnceEi");
    if (gFrame && gInfo && gSetInfo && frameBytes()) {
        signal(SIGPIPE, SIG_IGN);
        struct sigaction stop = {};
        stop.sa_handler = [](int) { gStop = 1; }; // no SA_RESTART: a blocked write returns
        const int signals[] = {SIGTERM, SIGHUP, SIGINT};
        for (int s : signals) sigaction(s, &stop, nullptr);
        int fd = outFd();
        while (!gStop) {
            HidlReturn a = gSetInfo(self, id, gInfo);
            if (a.exception != 0) break;
            HidlReturn b = real(self, id);
            if (b.exception != 0) break;
            if (!writeAll(fd, gFrame, frameBytes())) break;
        }
    }
    // One normal call so the tool finishes, cleans up and exits.
    return real(self, id);
}
