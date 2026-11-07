package com.ltseverydayyou.androidmcp;

import android.content.SharedPreferences;
import java.util.Locale;

final class TermuxSetup {
    static final String MESSAGE = "Termux is blocking external commands. In Android MCP → Setup → Termux, turn on Allow external apps and tap Apply setting, or run the copied enable command inside Termux. Then check the connection again. Installing Termux:API does not enable this separate setting.";
    private final SharedPreferences prefs;
    TermuxSetup(SharedPreferences prefs) { this.prefs = prefs; }
    String state() { return prefs.getString("termuxSetup", "unknown"); }
    boolean blocked() { return state().equals("blocked") || state().equals("disabled"); }
    void require() { if (blocked()) throw new IllegalStateException(state().equals("disabled") ? "External apps are disabled in Termux. Enable Allow external apps in Android MCP → Setup → Termux to run commands." : MESSAGE); }
    void disable() { prefs.edit().putString("termuxSetup", "disabled").apply(); }
    void retry() { prefs.edit().putString("termuxSetup", "unknown").apply(); }
    synchronized boolean record(int error, int code, String message) {
        if (error >= 0 && message.toLowerCase(Locale.ROOT).contains("allow-external-apps")) {
            prefs.edit().putString("termuxSetup", "blocked").apply(); return true;
        }
        if (error < 0 && code >= 0) prefs.edit().putString("termuxSetup", "verified").apply();
        return false;
    }
}
