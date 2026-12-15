package dev.local.miuihdr;
import java.util.*;
import java.io.IOException;
import static dev.local.miuihdr.PatchChoice.*;
public class PatchChoiceTest {
    static List<Item> ask(Site... sites) throws Exception {
        List<Item> results=new ArrayList<>();
        try {resolve(List.of(sites),null,line->results.add(parse(line)));throw new AssertionError();}
        catch(Pending expected){return results;}
    }
    static void stale(Item item,Site... sites)throws Exception{
        try{resolve(List.of(sites),item.token(),s->{});throw new AssertionError();}
        catch(IOException expected){if(expected instanceof Pending)throw new AssertionError();}
    }
    static Site site(String path,String sha,String offset,String method,String state){
        return new Site(path,sha.repeat(64),true,offset,"0x5000",method,"_Zname%20test",state);
    }
    public static void main(String[] args)throws Exception{
        Site a=site("导入的 SO","a","0x300","symbol-dataflow","original");
        Site b=site("导入的 SO","a","0x400","symbol-dataflow","original");
        Site c=site("/system/lib64/libother.so","c","0x300","legacy-exact","original");
        Site p=site("导入的 SO","a","0x400","symbol-dataflow","patched");
        if(resolve(List.of(a),null,s->{})!=a)throw new AssertionError();
        List<Item> rows=ask(a,b);
        if(rows.size()!=2||rows.stream().anyMatch(Item::recommended))throw new AssertionError();
        if(resolve(List.of(b,a),rows.get(1).token(),s->{})!=b)throw new AssertionError();
        if(!ask(a,c).get(0).recommended()||ask(a,c).get(1).recommended())throw new AssertionError();
        stale(rows.get(0),a);
        stale(rows.get(1),a,c);
        stale(rows.get(1),a,site("导入的 SO","b","0x400","symbol-dataflow","original"));
        stale(ask(a,p).get(0),a,p);
        if(!ask(a,p).get(1).recommended())throw new AssertionError();
        System.out.println("PASS candidate identity, duplicate functions, cross-library ranking, stale choice rejection and patched site isolation");
    }
}
