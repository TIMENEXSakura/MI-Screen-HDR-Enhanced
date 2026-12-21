#pragma once
#include <cstdint>

// The producer stamps its frame before the fence wait. Use that instant when
// it belongs to the monotonic or boot clock; do not treat vendor relative PTS
// as absolute. CLOCK_BOOTTIME and CLOCK_MONOTONIC differ by suspend time.
inline int64_t captureOriginUs(int64_t pts, int64_t mono, int64_t boot) {
    constexpr int64_t maxAge = 500000000;
    if (pts > 0 && pts <= mono && mono - pts <= maxAge)
        return (boot - (mono - pts)) / 1000;
    if (pts > 0 && pts <= boot && boot - pts <= maxAge) return pts / 1000;
    return boot / 1000;
}
