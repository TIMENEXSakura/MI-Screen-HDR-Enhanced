package dev.local.miuihdr;

import java.util.List;
import dev.local.miuihdr.TeePatchMath.Output;

public final class TeePatchTest {
    static void check(boolean ok){if(!ok)throw new AssertionError("tee patch calculation");}
    public static void main(String[] args){
        Output raw=new Output(69,48000,864,43),normal=new Output(13,48000,960,61);
        Output sink=new Output(277,48000,1024,85),other=new Output(90,44100,882,61);
        check(TeePatchMath.estimateUs(raw,sink,48000)==60666);
        check(TeePatchMath.estimateUs(normal,sink,48000)==62666);
        check(TeePatchMath.estimateUs(other,new Output(40,48000,480,10),48000)==40000);
        check(TeePatchMath.source(List.of(raw,normal),61)==normal);
        check(TeePatchMath.source(List.of(raw,normal),43)==raw);
        check(TeePatchMath.source(List.of(raw,normal),-1)==null);
        check(TeePatchMath.source(List.of(raw,normal),120)==null);
        check(TeePatchMath.source(List.of(other,normal),-1)!=null);
        check(TeePatchMath.source(List.of(raw,new Output(9,48000,1920,43)),43)==null);
        check(TeePatchMath.estimateUs(null,sink,48000)<0);
        check(TeePatchMath.estimateUs(raw,raw,48000)<0);
        check(TeePatchMath.estimateUs(raw,new Output(15,48000,0,0),48000)<0);
        System.out.println("PASS TeePatch rate conversion, dynamic output profiles and ambiguity fallback");
    }
}
