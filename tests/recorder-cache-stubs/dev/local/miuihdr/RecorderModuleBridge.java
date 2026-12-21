package dev.local.miuihdr;
import android.os.Bundle;
class RecorderModuleBridge {
    static boolean busy;
    static boolean recording(){return busy;}
    static Bundle snapshot(){return new Bundle();}
}
