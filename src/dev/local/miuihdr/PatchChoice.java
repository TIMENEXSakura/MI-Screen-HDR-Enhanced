package dev.local.miuihdr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;

/** Only choices from a complete, identical second scan can reach the writer. */
final class PatchChoice {
    static final int WAIT = 42;
    static final String PREFIX = "HDR_SITE ";
    static final class Pending extends IOException {}
    record Site(String path, String sha, boolean loaded, String offset, String address,
                String method, String symbol, String state) {
        boolean semantic() { return "symbol-dataflow".equals(method); }
        boolean patched() { return "patched".equals(state); }
        String payload() {
            String file = Base64.getUrlEncoder().withoutPadding().encodeToString(path.getBytes(StandardCharsets.UTF_8));
            return String.join(" ",file,sha,String.valueOf(loaded),offset,address,method,symbol,state);
        }
    }
    record Item(String token, Site site, boolean available, boolean recommended) {
        String line() { return PREFIX+token+" "+available+" "+recommended+" "+site.payload(); }
    }
    static Item parse(String line) {
        if(!line.startsWith(PREFIX)) throw new IllegalArgumentException();
        String[] t=line.substring(PREFIX.length()).split(" ");
        if(t.length!=11||!t[0].matches("[a-f0-9]{64}")||!t[4].matches("[a-f0-9]{64}")||
            !t[6].matches("0x[a-f0-9]{1,8}")||!t[8].matches("legacy-exact|symbol-dataflow")||
            !t[10].matches("original|patched"))throw new IllegalArgumentException(Lang.pick("候选信息不完整","Incomplete candidate"));
        Site site=new Site(new String(Base64.getUrlDecoder().decode(t[3]),StandardCharsets.UTF_8),
            t[4],Boolean.parseBoolean(t[5]),t[6],t[7],t[8],t[9],t[10]);
        Item item=new Item(t[0],site,Boolean.parseBoolean(t[1]),Boolean.parseBoolean(t[2]));
        if(!item.line().equals(line))throw new IllegalArgumentException(Lang.pick("候选信息无效","Invalid candidate"));
        return item;
    }
    private static String digest(String text) throws Exception {
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex=new StringBuilder();
        for(byte b:bytes)hex.append(String.format(Locale.ROOT,"%02x",b&255));
        return hex.toString();
    }
    static Site resolve(List<Site> sites,String answer,Consumer<String> output)throws Exception {
        if(sites.isEmpty()||sites.size()>32)throw new IOException(Lang.pick("候选数量异常，已停止。请查看扫描日志。","Unexpected number of matches. Check the scan log."));
        if(sites.size()==1&&answer==null)return sites.get(0);
        List<String> keys=new ArrayList<>();
        int proven=0,patched=0;
        for(Site site:sites){
            keys.add(site.payload());
            if(site.semantic())proven++;
            if(site.patched())patched++;
        }
        Collections.sort(keys);
        if(new HashSet<>(keys).size()!=keys.size()||patched>1)
            throw new IOException(Lang.pick("候选重复或已有多处修补，请先核对原库。","Duplicate matches or multiple patches. Check the original library."));
        String group=digest(String.join("\n",keys));
        for(Site site:sites){
            boolean enabled=patched==0||site.patched();
            Item item=new Item(digest(group+" "+site.payload()),site,enabled,
                enabled&&(site.patched()||proven==1&&site.semantic()));
            if(answer==null)output.accept(item.line());
            else if(enabled&&answer.equals(item.token()))return site;
        }
        if(answer!=null)throw new IOException(Lang.pick("LIBRARY_CHANGED: 运行库或候选已变化，请重新扫描。","LIBRARY_CHANGED: Library or results changed. Scan again."));
        throw new Pending();
    }
}
