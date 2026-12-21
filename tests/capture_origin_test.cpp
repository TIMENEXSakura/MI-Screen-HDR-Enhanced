#include "../experiments/recorder/src/main/cpp/capture_origin.h"
#include <cassert>
#include <initializer_list>
#include <cstdio>

int main() {
    constexpr int64_t mono = 631991620673999LL;
    constexpr int64_t boot = mono + 123000000000LL;
    constexpr int64_t age = 8321777;
    assert(captureOriginUs(mono - age, mono, boot) == (boot - age) / 1000);
    assert(captureOriginUs(boot - age, mono, boot) == (boot - age) / 1000);
    assert(captureOriginUs(mono, mono, boot) == boot / 1000);
    assert(captureOriginUs(boot, mono, boot) == boot / 1000);
    assert(captureOriginUs(mono - age, mono, mono) == (mono - age) / 1000);
    // A later fence completion must not shift the frame's capture instant.
    assert(captureOriginUs(mono - age, mono + 16000000, boot + 16000000) == (boot - age) / 1000);
    // Crossing a suspend interval changes the mapping of monotonic timestamps.
    assert(captureOriginUs(mono - age, mono, boot + 1000000000) == (boot + 1000000000 - age) / 1000);
    for (int64_t now : {mono, boot}) {
        assert(captureOriginUs(now - 500000000, mono, boot) == (boot - 500000000) / 1000);
        assert(captureOriginUs(now - 500000001, mono, boot) == boot / 1000);
        assert(captureOriginUs(now + 1, mono, boot) == boot / 1000);
    }
    assert(captureOriginUs(0, mono, boot) == boot / 1000);
    assert(captureOriginUs(-1, mono, boot) == boot / 1000);
    assert(captureOriginUs(42000000, mono, boot) == boot / 1000);
    std::puts("PASS capture origin, monotonic/boot conversion, fence waits and invalid timestamps");
}
