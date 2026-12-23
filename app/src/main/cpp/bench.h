#pragma once
// Timing for debug builds, steered with system properties from `./dev bench`:
//   debug.emberdeck.bench  1 = normal speed (stutter), 2 = as fast as it goes,
//                          3 = the same, and profile the frame thread (4: with its waits)
//   debug.emberdeck.opts   core options to try, "key=value,key=value"
//   debug.emberdeck.core   path of another build of the core
#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include <android/log.h>
#include <sys/system_properties.h>

#ifdef EMBERDECK_BENCH
#include <atomic>
#include <csignal>
#include <cstdio>
#include <ctime>
#include <dlfcn.h>
#include <pthread.h>
#include <ucontext.h>
#include <unistd.h>

// Samples where the calling thread is, 1000 times per second of CPU time, following frame pointers.
// Mode 3 writes the stacks to `path` as "library+offset;library+offset;…", innermost first.
class Sampler {
    static constexpr int kDepth = 24, kMax = 6000;
    static inline uintptr_t stacks_[kMax][kDepth];
    static inline std::atomic<int> count_{0};
    static inline uintptr_t low_ = 0, high_ = 0;
    static inline timer_t timer_;

    static void hit(int, siginfo_t *, void *context) {
#ifdef __aarch64__
        const int at = count_.fetch_add(1);
        if (at >= kMax) return;
        const auto &regs = static_cast<ucontext_t *>(context)->uc_mcontext;
        uintptr_t *out = stacks_[at];
        int n = 0;
        out[n++] = regs.pc;
        out[n++] = regs.regs[30];
        for (uintptr_t fp = regs.regs[29]; n < kDepth && fp >= low_ && fp + 16 <= high_ && fp % 8 == 0;) {
            out[n++] = reinterpret_cast<uintptr_t *>(fp)[1];
            const uintptr_t next = *reinterpret_cast<uintptr_t *>(fp);
            if (next <= fp) break;
            fp = next;
        }
#else
        (void) context;
#endif
    }

public:
    static void start(int clock = CLOCK_THREAD_CPUTIME_ID) {
        pthread_attr_t attr;
        pthread_getattr_np(pthread_self(), &attr);
        void *base; size_t size;
        pthread_attr_getstack(&attr, &base, &size);
        pthread_attr_destroy(&attr);
        low_ = reinterpret_cast<uintptr_t>(base); high_ = low_ + size;
        struct sigaction action = {};
        action.sa_sigaction = hit;
        action.sa_flags = SA_SIGINFO | SA_RESTART | SA_ONSTACK;
        sigaction(SIGPROF, &action, nullptr);
        sigevent event = {};
        event.sigev_notify = SIGEV_THREAD_ID;
        event.sigev_signo = SIGPROF;
        event.sigev_notify_thread_id = gettid();
        timer_create(clock, &event, &timer_);
        const itimerspec every = {{0, 1000000}, {0, 1000000}};
        timer_settime(timer_, 0, &every, nullptr);
    }

    static void finish(const std::string &path) {
        timer_delete(timer_);
        FILE *f = std::fopen(path.c_str(), "w");
        if (!f) return;
        for (int i = 0; i < std::min<int>(count_, kMax); ++i) {
            for (int j = 0; j < kDepth && stacks_[i][j]; ++j) {
                Dl_info info;
                if (!dladdr(reinterpret_cast<void *>(stacks_[i][j] & 0x7fffffffffULL), &info) || !info.dli_fname) continue;
                const char *name = std::strrchr(info.dli_fname, '/');
                std::fprintf(f, "%s+%zx;", name ? name + 1 : info.dli_fname,
                             (stacks_[i][j] & 0x7fffffffffULL) - reinterpret_cast<uintptr_t>(info.dli_fbase));
            }
            std::fputc('\n', f);
        }
        std::fclose(f);
        __android_log_print(ANDROID_LOG_INFO, "Emberdeck-Bench", "%d samples in %s", count_.load(), path.c_str());
    }
};
#endif

class Bench {
public:
    static std::string property(const char *name) {
#ifdef EMBERDECK_BENCH
        char value[PROP_VALUE_MAX] = {};
        __system_property_get(name, value);
        return value;
#else
        (void) name;
        return {};
#endif
    }

    template <typename Set>
    void start(const std::string &dir, Set setOption) {
        profile_ = dir + "/bench.prof";
        rounds_ = 0;
        mode_ = std::atoi(property("debug.emberdeck.bench").c_str());
        std::string opts = property("debug.emberdeck.opts");
        for (size_t at = 0; at < opts.size();) {
            const size_t end = std::min(opts.find(',', at), opts.size());
            const std::string one = opts.substr(at, end - at);
            if (const size_t eq = one.find('='); eq != std::string::npos) setOption(one.substr(0, eq), one.substr(eq + 1));
            at = end + 1;
        }
        times_.clear();
        since_ = Clock::now();
    }

    bool on() const { return mode_ != 0; }
    bool uncapped() const { return mode_ >= 2; }

    template <typename Run>
    void time(Run run) {
        const auto before = Clock::now();
        run();
        const auto now = Clock::now();
        times_.push_back(std::chrono::duration<float, std::milli>(now - before).count());
        const double wall = std::chrono::duration<double>(now - since_).count();
        // Without a cap, the same frames each time, so that a faster core isn't timed in another scene
        if (uncapped() ? times_.size() < 1000 : wall < 4.0) return;
        std::sort(times_.begin(), times_.end());
        double sum = 0;
        for (float t : times_) sum += t;
        const size_t n = times_.size();
        const auto over = [&](float ms) { return static_cast<int>(times_.end() - std::upper_bound(times_.begin(), times_.end(), ms)); };
        const double ghz = clockSpeed();
        __android_log_print(ANDROID_LOG_INFO, "Emberdeck-Bench",
                            "round %d: %.2f GHz, %.2f Mcycles per frame, fps %.1f avg %.2f p50 %.2f p99 %.2f max %.1f ms, over 17/33/100 ms: %d/%d/%d",
                            rounds_ + 1, ghz, sum / n * ghz, n / wall, sum / n, times_[n / 2], times_[n * 99 / 100], times_[n - 1],
                            over(17), over(33), over(100));
        times_.clear();
        since_ = now;
        ++rounds_;
#ifdef EMBERDECK_BENCH
        if (mode_ >= 3 && rounds_ == 4) Sampler::start(mode_ == 4 ? CLOCK_MONOTONIC : CLOCK_THREAD_CPUTIME_ID);
        if (mode_ >= 3 && rounds_ == 5) Sampler::finish(profile_);
#endif
    }

private:
    using Clock = std::chrono::steady_clock;

    /** From a chain of additions that take one cycle each. Phones change speed with heat, so fps alone misleads. */
    static double clockSpeed() {
#ifdef __aarch64__
        const auto before = Clock::now();
        unsigned long x = 0;
        for (int i = 0; i < 100000; ++i) {
            __asm__ volatile("eor %0, %0, #1\n eor %0, %0, #2\n eor %0, %0, #1\n eor %0, %0, #2\n"
                             "eor %0, %0, #1\n eor %0, %0, #2\n eor %0, %0, #1\n eor %0, %0, #2\n" : "+r"(x));
        }
        return 800000.0 / std::chrono::duration<double, std::nano>(Clock::now() - before).count();
#else
        return 0;
#endif
    }

    int mode_ = 0;
    int rounds_ = 0;
    std::string profile_;
    std::vector<float> times_;
    Clock::time_point since_{};
};
