package org.nxnative.android;

import android.content.Context;
import java.io.File;

/**
 * Bridge to libac4cheats.so — the PERMANENT always-on cheat engine (v1.3.0).
 *
 * There is no cheat menu and no preferences: the engine enables the verified
 * built-in cheats for the whole session and handles the guest module not being
 * mapped yet by polling internally. The single native call starts the worker
 * thread; it never touches the UI and never throws into the caller.
 */
public final class Ac4Cheats {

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

    /** Starts the permanent engine; the worker waits for the guest module itself. */
    static native String nativeArm(String diagLogPath);

    private Ac4Cheats() {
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
            try { Diag.log(c, "[Cheats] " + s + " (log: " + path + ")\n"); } catch (Throwable ignored) { }
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] arm failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }
}
