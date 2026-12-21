#pragma once
#include <algorithm>
#include <cstdint>
// Only limits delivery rate; it never invents frames or rewrites capture timestamps.
class FrameGate {
    const int64_t period, early;
    int64_t next=0, previous=0;
public:
    explicit FrameGate(int fps):period(1'000'000'000LL/fps), early(std::min<int64_t>(4'000'000, period*2/5)) {}
    void reset(){next=previous=0;}
    enum Result { Accepted, RateLimited, Invalid };
    Result accept(int64_t timestamp) {
        if(timestamp<=0 || timestamp<=previous) return Invalid;
        previous=timestamp;
        // A capture just before the deadline can still belong to this
        // interval. Allow less than half a frame of jitter; keep the
        // original cadence so a slightly faster display cannot run away.
        if(next && next-timestamp>early) return RateLimited;
        if(!next || timestamp-next>period) next=timestamp+period;
        else next+=period;
        return Accepted;
    }
};
