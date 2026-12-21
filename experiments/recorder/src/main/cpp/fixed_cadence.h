#pragma once
#include <cstdint>

// Slot zero is the first real image. Wall time only decides when to wake up.
// Encoder timestamps are computed from the slot index with a single rounding.
class FixedCadence {
    static constexpr int64_t N=1'000'000'000LL;
    int64_t fps, start=0, base=0, slot=0;
public:
    explicit FixedCadence(int rate):fps(rate) {}
    void begin(int64_t wall,int64_t pts){start=wall;base=pts;slot=0;}
    int64_t offset() const {return (slot*N+fps/2)/fps;}
    int64_t deadline() const {
        // Give the compositor a quarter period for delivery jitter.
        return start+offset()+(slot?N/(4*fps):0);
    }
    int64_t take(){auto pts=base+offset();++slot;return pts;}
    // Normally every slot is submitted. Catch up after a brief stall, but
    // never let a saturated encoder build unbounded A/V skew.
    int64_t backlog(int64_t now) const {
        auto delta=now-deadline();
        return delta<=0?0:(delta*fps+fps/2)/N;
    }
    int64_t recover(int64_t now){
        if(now-deadline()<=N/2)return 0;
        auto n=backlog(now);slot+=n;return n;
    }
    int64_t index() const {return slot;}
};
