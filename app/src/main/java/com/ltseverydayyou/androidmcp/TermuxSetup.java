package com.ltseverydayyou.androidmcp;

import android.content.SharedPreferences;
import java.util.Locale;

final class TermuxSetup {
    static final String MESSAGE = "Termux is blocking external commands. In Android MCP → Setup → Termux, copy the setup command and run it inside Termux, then tap Check again after setup. Installing Termux:API does not enable this separate Termux setting.";
    private final SharedPreferences prefs;
    TermuxSetup(SharedPreferences prefs) { this.prefs = prefs; }
    String state() { return prefs.getString("termuxSetup", "unknown"); }
    boolean blocked() { return state().equals("blocked"); }
    void require() { if (blocked()) throw new IllegalStateException(MESSAGE); }
    void retry() { prefs.edit().putString("termuxSetup", "unknown").apply(); }
    synchronized boolean record(int error, int code, String message) {
        if (error >= 0 && message.toLowerCase(Locale.ROOT).contains("allow-external-apps")) {
            prefs.edit().putString("termuxSetup", "blocked").apply(); return true;
        }
        if (error < 0 && code >= 0) prefs.edit().putString("termuxSetup", "verified").apply();
        return false;
    }
}
