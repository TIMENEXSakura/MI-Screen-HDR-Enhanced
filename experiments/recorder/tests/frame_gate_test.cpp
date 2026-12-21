#include "../src/main/cpp/fixed_cadence.h"
#include "../src/main/cpp/frame_gate.h"
#include <cassert>
#include <iostream>
int main() {
    for(int rate:{24,30,60,90,120,144,240}){
        FixedCadence ticks(rate);
        const int64_t start=5'000'000'000LL,base=42'000'000'000LL;
        ticks.begin(start,base);
        int64_t last=-1;
        for(int n=0;n<rate*5400;n++){
            const auto deadline=ticks.deadline();
            assert(ticks.backlog(deadline)==0);
            auto time=ticks.take();
            if(n%rate==0)assert(time-base==1'000'000'000LL*(n/rate));
            if(last>=0)assert(time-last==1'000'000'000LL/rate||time-last==(1'000'000'000LL+rate-1)/rate);
            last=time;
        }
        assert(ticks.take()==base+5400LL*1'000'000'000);
        ticks.begin(start+2000,base+3000);
        assert(ticks.index()==0&&ticks.take()==base+3000);
    }
    FixedCadence still(120);
    still.begin(0,1'000'000'000);
    int duplicates=0;
    for(int i=0;i<120;i++){
        if(i>0&&i!=60)duplicates++;
        assert(still.take()==1'000'000'000LL+(i*1'000'000'000LL+60)/120);
    }
    assert(duplicates==118&&still.index()==120);
    auto delayed=still.deadline()+100'000'000LL;
    assert(still.recover(delayed)==0&&still.backlog(delayed)==12);
    for(auto n=still.backlog(delayed);n>0;--n)still.take();
    assert(still.index()==132&&still.backlog(delayed)==0);
    auto overloaded=still.deadline()+1'000'000'000LL;
    assert(still.recover(overloaded)==120&&still.backlog(overloaded)==0);
    std::cout << "PASS 24-240 FPS fixed cadence over 90 minutes, static scene, restart, 100 ms catch-up and overload accounting\n";
    FrameGate at60(60); int frames=0;
    for(int i=0;i<1200;i++) if(at60.accept(1'000'000'000LL+i*1'000'000'000LL/120)==FrameGate::Accepted) frames++;
    assert(frames==600);
    FrameGate at30(30); frames=0;
    for(int i=0;i<600;i++) if(at30.accept(1'000'000'000LL+i*1'000'000'000LL/60)==FrameGate::Accepted) frames++;
    assert(frames==300);
    FrameGate jitter(60); frames=0;
    for(int i=0;i<600;i++) if(jitter.accept(1'000'000'000LL+i*16'666'667LL+(i%2)*100'000)==FrameGate::Accepted) frames++;
    assert(frames==600);
    // A measured 120.58 Hz panel with alternating delivery jitter.
    // Keep the 120 Hz limit without repeatedly dropping the early slot.
    FrameGate high(120); frames=0;
    for(int i=0;i<1206;i++){
        int64_t stamp=1'000'000'000LL+i*100'000'000'000LL/12058+(i%2?1'500'000:-1'500'000);
        if(high.accept(stamp)==FrameGate::Accepted) frames++;
    }
    assert(frames>=1199 && frames<=1201);
    FrameGate gap(60);
    assert(gap.accept(1'000'000'000)==FrameGate::Accepted);
    assert(gap.accept(1'000'000'000)==FrameGate::Invalid);
    assert(gap.accept(999'000'000)==FrameGate::Invalid);
    assert(gap.accept(-1)==FrameGate::Invalid);
    assert(gap.accept(10'000'000'000)==FrameGate::Accepted);
    assert(gap.accept(10'001'000'000)==FrameGate::RateLimited);
    assert(gap.accept(10'016'666'667)==FrameGate::Accepted);
    std::cout << "PASS rate limiting, timestamp order, jitter tolerance and stalls\n";
}
