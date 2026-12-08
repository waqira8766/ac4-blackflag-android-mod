package org.nxnative.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

/**
 * Bridge to libac4cheats.so — the offline cheat engine with a LIVE immortality switch (v1.5.0).
 *
 * v1.3.0/v1.4.0 forced Unlimited Health / Unlimited Breath / Jackdaw invincibility for the
 * whole session with no UI. Normal missions need Edward to take damage (e.g. the Roberts
 * ambush, where his soldiers must shoot him), so that softlocked them.
 *
 * Since v1.5.0 the engine is toggled from the stock pause menu ("Immortality" row):
 *   ON  — health, breath and the Jackdaw stay at the verified values (as before);
 *   OFF — the original health values are written back once, then nothing is written, so
 *         damage, health and scripted sequences behave exactly like the stock game.
 * The switch is native and atomic: it takes effect on the engine's next tick (100 ms),
 * needs no restart, touches no UI from the worker thread and never throws into the caller.
 * Unlimited Reales and everything else is unaffected by the switch.
 */
public final class Ac4Cheats {

    static final String PREF_IMMORTALITY = "immortality";
    static final String PREF_NPC_IMMORTALITY = "immortality_npcs";

    static boolean libLoaded = false;
    static String libError = "";

    static {
        try {
            System.loadLibrary("ac4cheats");
            libLoaded = true;
        } catch (Throwable t) {
            libError = String.valueOf(t);
        }
    }

    /** Starts the engine; the worker waits for the guest module itself. */
    static native String nativeArm(String diagLogPath);

    /** Live ON/OFF switch for health, breath and ship health. Never throws. */
    static native boolean nativeSetEnabled(boolean on);

    /** Optional: protect key NPCs (targets of scripted fights) from immortality too. */
    static native boolean nativeSetNpcs(boolean on);

    private Ac4Cheats() {
    }

    /** Default ON — preserves the behavior of earlier builds for existing players. */
    static boolean isOn(Context c) {
        try {
            return c.getSharedPreferences("game", 0)
                    .getBoolean(PREF_IMMORTALITY, true);
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean npcsOn(Context c) {
        try {
            return c.getSharedPreferences("game", 0)
                    .getBoolean(PREF_NPC_IMMORTALITY, false);
        } catch (Throwable t) {
            return false;
        }
    }

    static String valueLabel(Context c) {
        return isOn(c) ? "ON" : "OFF";
    }

    /** Called once from Ac4Mods.applyEnv at game start. */
    static void arm(Context c) {
        if (!libLoaded) {
            try { Diag.log(c, "[Cheats] lib not loaded: " + libError + "\n"); } catch (Throwable ignored) { }
            return;
        }
        try {
            File f = c.getExternalFilesDir(null);
            String path = (f != null) ? new File(f, "ac4_diag.log").getAbsolutePath()
                                      : new File("/data/local/tmp", "ac4_diag.log").getAbsolutePath();
            String s = nativeArm(path);
            try {
                Diag.log(c, "[Cheats] " + s + " (immortality=" + valueLabel(c)
                        + " npcs=" + (npcsOn(c) ? "ON" : "OFF") + "; log: " + path + ")\n");
            } catch (Throwable ignored) { }
            setEnabled(c, isOn(c));
            setNpcs(c, npcsOn(c));
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] arm failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    /** Pushes the switch to the native engine (no restart, no frame-rate hitch). */
    static void setEnabled(Context c, boolean on) {
        if (!libLoaded) return;
        try {
            nativeSetEnabled(on);
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] switch failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    static void setNpcs(Context c, boolean on) {
        if (!libLoaded) return;
        try {
            nativeSetNpcs(on);
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] npc switch failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    /** Persists and applies the switch. Returns the new state. */
    static boolean toggle(Context c) {
        boolean next = !isOn(c);
        try {
            SharedPreferences.Editor e = c.getSharedPreferences("game", 0).edit();
            e.putBoolean(PREF_IMMORTALITY, next);
            e.apply();
        } catch (Throwable ignored) { }
        setEnabled(c, next);
        try { Diag.log(c, "[Cheats] immortality " + (next ? "ON" : "OFF") + "\n"); } catch (Throwable ignored) { }
        return next;
    }
}
