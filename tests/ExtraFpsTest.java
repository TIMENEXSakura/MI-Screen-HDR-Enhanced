package dev.local.miuihdr;

import java.util.Arrays;
import static dev.local.miuihdr.RecorderExtraFps.*;

public class ExtraFpsTest {
    static void check(boolean result){if(!result)throw new AssertionError();}
    public static void main(String[] args){
        String[] labels={"120fps","90fps","60fps","30fps"};
        String[] codes={"120","90","60","30"};
        Range wide=new Range(144,24);
        String[] stock={"15","24","30","48","60","90"};
        String[] stockLabels={"15fps","24fps","30fps","48fps","60fps","90fps"};
        Options xiaomi=merge(stockLabels,stock,119.98f,new Range(120,15));
        check(Arrays.equals(xiaomi.values(),new String[]{"15","24","30","48","60","72","90"}));
        check(Arrays.equals(merge(stockLabels,stock,144,new Range(144,15)).values(),
                new String[]{"15","24","30","48","60","72","90","144"}));
        Options phone=merge(labels,codes,120,wide);
        check(Arrays.equals(phone.values(),new String[]{"120","90","72","60","30"}));
        check(Arrays.equals(phone.labels(),new String[]{"120fps","90fps","72fps","60fps","30fps"}));
        check(merge(phone.labels(),phone.values(),120,wide)==null);
        check(Arrays.equals(merge(labels,codes,144,null).values(),phone.values()));
        check(Arrays.equals(merge(labels,codes,144,new Range(120,30)).values(),phone.values()));
        Options full=merge(labels,codes,143.99f,wide);
        check(Arrays.equals(full.values(),new String[]{"144","120","90","72","60","30"}));
        check(merge(full.labels(),full.values(),144,wide)==null);
        check("60".equals(codes[2])&&"60fps".equals(labels[2]));
        Options ascending=merge(new String[]{"30 fps","60 fps"},new String[]{"30","60"},90,new Range(90,30));
        check(Arrays.equals(ascending.labels(),new String[]{"30 fps","60 fps","72 fps"}));
        Options localized=merge(new String[]{"١٢٠ إطار","٦٠ إطار"},new String[]{"120","60"},120,null);
        check("٧٢ إطار".equals(localized.labels()[1])&&"72".equals(localized.values()[1]));
        check(merge(labels,codes,60,wide)==null);
        check(merge(labels,codes,Float.NaN,wide)==null);
        check(merge(labels,codes,144,new Range(60,30))==null);
        check(merge(labels,codes,144,new Range(144,90))==null);
        check(merge(labels,new String[]{"120","90"},144,wide)==null);
        check(merge(labels,new String[]{"120","90","abc","30"},144,wide)==null);
        check(merge(new String[]{"120fps","60fps","90fps"},new String[]{"120","60","90"},144,wide)==null);
        check(merge(new String[]{"120fps","90fps"},new String[]{"120","60"},144,wide)==null);
        check(merge(new String[]{"120fps","60hz"},new String[]{"120","60"},144,wide)==null);
        check(merge(new String[]{"120fps","120fps"},new String[]{"120","120"},144,wide)==null);
        System.out.println("Additional Xiaomi frame rate choices passed");
    }
}
