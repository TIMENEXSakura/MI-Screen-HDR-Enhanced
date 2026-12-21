package dev.local.miuihdr;

import java.util.Locale;

/** Host apps and the standalone installer do not have the manager's resources. */
final class Lang {
    private Lang() {}
    static String pick(String zh, String en) {
        return "zh".equals(Locale.getDefault().getLanguage()) ? zh : en;
    }
}
