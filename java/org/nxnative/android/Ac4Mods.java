package org.nxnative.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.system.Os;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * AC4 display / frame-rate / driver-profile plumbing (v1.3.0).
 *
 * Interactive cheat menu and unstable extra toggles have been removed.
 * All remaining settings are stable port settings that become dm host
 * environment variables at game start; ADPF and thermal guard stay at
 * host defaults (stock Snapdragon / Adreno 710 behavior preserved).
 */
public final class Ac4Mods {

    static final String PREF_RENDER_QUALITY = "render_quality";
    static final String PREF_FRAME_RATE = "frame_rate";
    static final String PREF_BUNDLED_TURNIP = "bundled_turnip";

    static final String[] QUALITIES = {"360", "480", "540", "600", "720", "900", "1080"};
    static final String[] QUALITY_LABELS_EN = {
            "360p \u00b7 0.50\u00d7 (lowest load)",
            "480p \u00b7 0.67\u00d7",
            "540p \u00b7 0.75\u00d7 (Adreno 710 sweet spot)",
            "600p \u00b7 0.83\u00d7",
            "720p (default handheld)",
            "900p (docked 1080 \u00d7 0.83)",
            "1080p (docked, sharpest)"};
    static final String[] QUALITY_LABELS_RU = {
            "360p \u00b7 0.50\u00d7 (\u043c\u0438\u043d\u0438\u043c\u0443\u043c \u043d\u0430\u0433\u0440\u0443\u0437\u043a\u0438)",
            "480p \u00b7 0.67\u00d7",
            "540p \u00b7 0.75\u00d7 (\u043e\u043f\u0442\u0438\u043c\u0430\u043b\u044c\u043d\u043e \u0434\u043b\u044f Adreno 710)",
            "600p \u00b7 0.83\u00d7",
            "720p (\u043f\u043e \u0443\u043c\u043e\u043b\u0447\u0430\u043d\u0438\u044e)",
            "900p (\u0434\u043e\u043a 1080 \u00d7 0.83)",
            "1080p (\u0434\u043e\u043a, \u043c\u0430\u043a\u0441\u0438\u043c\u0443\u043c \u0447\u0451\u0442\u043a\u043e\u0441\u0442\u0438)"};

    static final String[] FPS_VALUES = {"60", "30", "game", "40exp", "uncapped"};
    static final String[] FPS_LABELS_EN = {
            "60 fps (ported 60-fps patch)",
            "30 fps (original step)",
            "Game's own step (DM_FPS_TARGET=0)",
            "40 fps \u00b7 experimental (540p profile: 40 Hz pacing)",
            "Uncapped (profiling; pacing warning, battery drain)"};
    static final String[] FPS_LABELS_RU = {
            "60 fps (\u043f\u043e\u0440\u0442-\u043f\u0430\u0442\u0447 60 fps)",
            "30 fps (\u043e\u0440\u0438\u0433\u0438\u043d\u0430\u043b\u044c\u043d\u044b\u0439 \u0448\u0430\u0433)",
            "\u0428\u0430\u0433 \u0438\u0433\u0440\u044b (DM_FPS_TARGET=0)",
            "40 fps \u00b7 \u044d\u043a\u0441\u043f\u0435\u0440\u0438\u043c\u0435\u043d\u0442 (\u043f\u0440\u043e\u0444\u0438\u043b\u044c 540p: 40 \u0413\u0446)",
            "\u0411\u0435\u0437 \u043e\u0433\u0440\u0430\u043d\u0438\u0447\u0435\u043d\u0438\u044f (\u043f\u0440\u043e\u0444\u0438\u043b\u0438\u0440\u043e\u0432\u0430\u043d\u0438\u0435)"};

    private Ac4Mods() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("game", 0);
    }

    static boolean ru(Context c) {
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    /* ---------------- render quality ---------------- */

    static String renderQuality(Context c) {
        String q = prefs(c).getString(PREF_RENDER_QUALITY, "720");
        for (String s : QUALITIES) if (s.equals(q)) return s;
        return "720";
    }

    static int renderHeight(Context c) {
        try {
            return Integer.parseInt(renderQuality(c));
        } catch (Exception e) {
            return 720;
        }
    }

    static int baseHeight(Context c) {
        String q = renderQuality(c);
        return ("900".equals(q) || "1080".equals(q)) ? 1080 : 720;
    }

    static String scaleFor(String q) {
        if ("360".equals(q)) return "0.5";
        if ("480".equals(q)) return "0.6666667";
        if ("540".equals(q)) return "0.75";
        if ("600".equals(q)) return "0.8333333";
        if ("900".equals(q)) return "0.8333333";
        return "1.0";
    }

    /** Called from GameStart.applyBlackFlagDisplay (replaces the original call). */
    static void applyDisplay(GameStart gs) throws Exception {
        Context c = gs;
        String q = renderQuality(c);
        Os.setenv("DM_OPMODE", ("900".equals(q) || "1080".equals(q)) ? "1" : "0", true);
        Os.setenv("DM_RENDER_SCALE", scaleFor(q), true);
        Os.setenv("DM_SCREEN_ASPECT", "0", true);
        Diag.log(c, "[Display] quality=" + q + "p base=" + baseHeight(c)
                + " scale=" + scaleFor(q) + " target=" + renderHeight(c) + "p aspect=16:9\n");
    }

    /* ---------------- frame rate & pacing ---------------- */

    static String frameRate(Context c) {
        String f = prefs(c).getString(PREF_FRAME_RATE, "60");
        for (String s : FPS_VALUES) if (s.equals(f)) return f;
        return "60";
    }

    static String frameRateValue(Context c) {
        String f = frameRate(c);
        if ("30".equals(f)) return "30 fps";
        if ("game".equals(f)) return ru(c) ? "\u0428\u0430\u0433 \u0438\u0433\u0440\u044b" : "Game step";
        if ("40exp".equals(f)) return "40 fps (exp)";
        if ("uncapped".equals(f)) return ru(c) ? "\u0411\u0435\u0437 \u043b\u0438\u043c\u0438\u0442\u0430" : "Uncapped";
        return "60 fps";
    }

    static String profileValue(Context c) {
        String f = frameRate(c);
        String fps = "60";
        if ("30".equals(f)) fps = "30";
        else if ("game".equals(f)) fps = ru(c) ? "\u0448\u0430\u0433" : "game";
        else if ("40exp".equals(f)) fps = "40";
        else if ("uncapped".equals(f)) fps = ru(c) ? "\u043c\u0430\u043a\u0441" : "max";
        return fps + " \u00b7 " + renderHeight(c) + "p";
    }

    /**
     * Called from GameStart.start after the stock environment setup. Applies
     * frame-rate, pacing and driver profile env, then arms the permanent cheat engine.
     */
    static void applyEnv(Context c) {
        try {
            String f = frameRate(c);
            if ("30".equals(f)) {
                Os.setenv("DM_FPS_TARGET", "30", true);
            } else if ("game".equals(f)) {
                Os.setenv("DM_FPS_TARGET", "0", true);
            } else if ("40exp".equals(f)) {
                Os.setenv("DM_FPS_TARGET", "60", true);
                Os.setenv("DM_VSYNC_HZ", "40", true);
                Os.setenv("DM_PRESENT_HZ", "40", true);
            } else if ("uncapped".equals(f)) {
                Os.setenv("DM_FPS_TARGET", "60", true);
                Os.setenv("DM_PRESENT_HZ", "0", true);
            } else {
                Os.setenv("DM_FPS_TARGET", "60", true);
            }
            // ADPF, thermal guard, and present-timing auto-detect stay at host defaults.
            Diag.log(c, "[Perf] frame_rate=" + f + " adpf=default thermal=default\n");
        } catch (Throwable t) {
            try { Diag.log(c, "[Perf] applyEnv failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
        applyDriverProfile(c);
        Ac4Cheats.arm(c);
    }

    /* ---------------- driver profile ---------------- */

    static File shimFile(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libturniphal.so");
    }

    static File driverFile(Context c) {
        return new File(c.getFilesDir(), "turnip-driver.so");
    }

    static String bundledTurnip(Context c) {
        return prefs(c).getString(PREF_BUNDLED_TURNIP, "");
    }

    static boolean usingBundledTurnip(Context c) {
        String b = bundledTurnip(c);
        return b.length() > 0 && "turnip".equals(GameStart.driverMode(c)) && driverFile(c).isFile();
    }

    static void applyDriverProfile(Context c) {
        try {
            if (usingBundledTurnip(c) && shimFile(c).isFile()) {
                Os.setenv("AC4_TURNIP_HAL", driverFile(c).getAbsolutePath(), true);
                Os.setenv("DM_VK_DRIVER", shimFile(c).getAbsolutePath(), true);
                Diag.log(c, "[Driver] bundled Turnip (HAL) via libturniphal shim: "
                        + driverFile(c).getName() + " (" + bundledTurnip(c) + ")\n");
            }
        } catch (Throwable t) {
            try { Diag.log(c, "[Driver] profile failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    static boolean installBundledTurnip(Context c) {
        try {
            File out = driverFile(c);
            InputStream in = c.getAssets().open("game/turnip/Turnip-710-720-722-v4.7.zip");
            ZipInputStream z = new ZipInputStream(in);
            ZipEntry e;
            byte[] buf = new byte[65536];
            boolean ok = false;
            while ((e = z.getNextEntry()) != null) {
                if (e.getName().endsWith("libvulkan_freedreno.so")) {
                    OutputStream o = new FileOutputStream(out);
                    int r;
                    while ((r = z.read(buf)) > 0) o.write(buf, 0, r);
                    o.close();
                    ok = true;
                }
                z.closeEntry();
            }
            z.close();
            if (ok) {
                prefs(c).edit().putString(PREF_BUNDLED_TURNIP, "710-720-722-v4.7").apply();
                GameStart.setDriverMode(c, "turnip");
                Diag.log(c, "[Driver] bundled Turnip " + bundledTurnip(c) + " installed ("
                        + out.length() + " bytes)\n");
            }
            return ok;
        } catch (Throwable t) {
            try { Diag.log(c, "[Driver] install failed: " + t + "\n"); } catch (Throwable ignored) { }
            return false;
        }
    }

    /* ---------------- overlay label ---------------- */

    static String fpsLabel(Context c, double fps) {
        try {
            return String.format(Locale.ROOT, "%.0f fps \u00b7 %dp", fps, renderHeight(c));
        } catch (Throwable t) {
            return String.format(Locale.ROOT, "%.0f fps", fps);
        }
    }

    /* ---------------- port settings dialogs ---------------- */

    static void chooseRenderQuality(final Gamepad g) {
        try {
            final Context c = g.getContext();
            final String cur = renderQuality(c);
            String[] labels = new String[QUALITY_LABELS_EN.length];
            for (int i = 0; i < labels.length; i++) labels[i] = ru(c) ? QUALITY_LABELS_RU[i] : QUALITY_LABELS_EN[i];
            int sel = 0;
            for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i].equals(cur)) sel = i;
            new AlertDialog.Builder(c)
                    .setTitle(ru(c) ? "\u041a\u0430\u0447\u0435\u0441\u0442\u0432\u043e \u0440\u0435\u043d\u0434\u0435\u0440\u0430" : "Render quality")
                    .setSingleChoiceItems(labels, sel, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int i) {
                            d.dismiss();
                            if (QUALITIES[i].equals(renderQuality(c))) return;
                            GameStart.setRenderQuality(c, QUALITIES[i]);
                            toast(g, ru(c) ? "\u041f\u0435\u0440\u0435\u0437\u0430\u043f\u0443\u0441\u0442\u0438 \u0438\u0433\u0440\u0443, \u0447\u0442\u043e\u0431\u044b \u043f\u0440\u0438\u043c\u0435\u043d\u0438\u0442\u044c \u043a\u0430\u0447\u0435\u0441\u0442\u0432\u043e \u0433\u0440\u0430\u0444\u0438\u043a\u0438."
                                    : "Restart the game to apply render quality.");
                            g.invalidate();
                        }
                    })
                    .setNegativeButton(ru(c) ? "\u041e\u0442\u043c\u0435\u043d\u0430" : "Cancel", null)
                    .show();
        } catch (Throwable ignored) { }
    }

    static void chooseFrameRate(final Gamepad g) {
        try {
            final Context c = g.getContext();
            final String cur = frameRate(c);
            String[] labels = new String[FPS_LABELS_EN.length];
            for (int i = 0; i < labels.length; i++) labels[i] = ru(c) ? FPS_LABELS_RU[i] : FPS_LABELS_EN[i];
            int sel = 0;
            for (int i = 0; i < FPS_VALUES.length; i++) if (FPS_VALUES[i].equals(cur)) sel = i;
            new AlertDialog.Builder(c)
                    .setTitle(ru(c) ? "\u0427\u0430\u0441\u0442\u043e\u0442\u0430 \u043a\u0430\u0434\u0440\u043e\u0432" : "Frame rate")
                    .setSingleChoiceItems(labels, sel, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int i) {
                            d.dismiss();
                            prefs(c).edit().putString(PREF_FRAME_RATE, FPS_VALUES[i]).apply();
                            toast(g, ru(c) ? "\u041f\u0435\u0440\u0435\u0437\u0430\u043f\u0443\u0441\u0442\u0438 \u0438\u0433\u0440\u0443, \u0447\u0442\u043e\u0431\u044b \u043f\u0440\u0438\u043c\u0435\u043d\u0438\u0442\u044c."
                                    : "Restart the game to apply frame rate.");
                            g.invalidate();
                        }
                    })
                    .setNegativeButton(ru(c) ? "\u041e\u0442\u043c\u0435\u043d\u0430" : "Cancel", null)
                    .show();
        } catch (Throwable ignored) { }
    }

    static void chooseProfile(final Gamepad g) {
        try {
            final Context c = g.getContext();
            final String[] names = new String[]{
                    "Sustained 40 \u00b7 540p (Adreno 710)",
                    "Balanced 60 \u00b7 540p",
                    "Performance 60 \u00b7 720p",
                    "Battery 30 \u00b7 480p",
                    "Sharpness 60 \u00b7 1080p (docked)"};
            final String[][] kv = {{"540", "40exp"}, {"540", "60"}, {"720", "60"}, {"480", "30"}, {"1080", "60"}};
            new AlertDialog.Builder(c)
                    .setTitle(ru(c) ? "\u041f\u0440\u043e\u0444\u0438\u043b\u044c \u043f\u0440\u043e\u0438\u0437\u0432\u043e\u0434\u0438\u0442\u0435\u043b\u044c\u043d\u043e\u0441\u0442\u0438" : "Performance profile")
                    .setItems(names, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int i) {
                            d.dismiss();
                            GameStart.setRenderQuality(c, kv[i][0]);
                            prefs(c).edit().putString(PREF_FRAME_RATE, kv[i][1]).apply();
                            if (i == 0 && !usingBundledTurnip(c) && !GameStart.turnipFile(c).isFile()) {
                                confirmInstallTurnip(g, c);
                            } else {
                                toast(g, ru(c) ? "\u041f\u0435\u0440\u0435\u0437\u0430\u043f\u0443\u0441\u0442\u0438 \u0438\u0433\u0440\u0443, \u0447\u0442\u043e\u0431\u044b \u043f\u0440\u0438\u043c\u0435\u043d\u0438\u0442\u044c \u043f\u0440\u043e\u0444\u0438\u043b\u044c."
                                        : "Restart the game to apply the profile.");
                            }
                            g.invalidate();
                        }
                    })
                    .setNegativeButton(ru(c) ? "\u041e\u0442\u043c\u0435\u043d\u0430" : "Cancel", null)
                    .show();
        } catch (Throwable ignored) { }
    }

    static void confirmInstallTurnip(final Gamepad g, final Context c) {
        try {
            new AlertDialog.Builder(c)
                    .setTitle(ru(c) ? "Turnip \u0434\u043b\u044f Adreno 710?" : "Turnip for Adreno 710?")
                    .setMessage(ru(c)
                            ? "\u0423\u0441\u0442\u0430\u043d\u043e\u0432\u0438\u0442\u044c \u0432\u0441\u0442\u0440\u043e\u0435\u043d\u043d\u044b\u0439 Turnip (Mesa, HAL)? \u0414\u0440\u0430\u0439\u0432\u0435\u0440 \u043d\u0435 \u0438\u0437\u043c\u0435\u043d\u044f\u0435\u0442\u0441\u044f; \u0441\u0442\u043e\u043a-\u043f\u0443\u0442\u044c \u0438 \u0437\u0430\u0449\u0438\u0442\u0430 \u043e\u0442 \u0441\u0431\u043e\u0435\u0432 \u0441\u043e\u0445\u0440\u0430\u043d\u044f\u044e\u0442\u0441\u044f."
                            : "Install the bundled Turnip (Mesa, HAL format)? The driver is not modified; the stock path and crash fallback stay.")
                    .setPositiveButton(ru(c) ? "\u0423\u0441\u0442\u0430\u043d\u043e\u0432\u0438\u0442\u044c" : "Install", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dd, int w) {
                            dd.dismiss();
                            boolean ok = installBundledTurnip(c);
                            toast(g, ok
                                    ? (ru(c) ? "Turnip \u0443\u0441\u0442\u0430\u043d\u043e\u0432\u043b\u0435\u043d. \u041f\u043e\u043b\u043d\u044b\u0439 \u043f\u0435\u0440\u0435\u0437\u0430\u043f\u0443\u0441\u043a \u0438\u0433\u0440\u044b." : "Turnip installed. Fully restart the game.")
                                    : (ru(c) ? "\u0423\u0441\u0442\u0430\u043d\u043e\u0432\u043a\u0430 \u043d\u0435 \u0443\u0434\u0430\u043b\u0430\u0441\u044c \u2014 \u0441\u043c. \u043b\u043e\u0433." : "Install failed \u2014 see the log."));
                        }
                    })
                    .setNegativeButton(ru(c) ? "\u041e\u0442\u043c\u0435\u043d\u0430" : "Cancel", null)
                    .show();
        } catch (Throwable ignored) { }
    }

    /* ---------------- immortality (live switch) ---------------- */

    /**
     * Menu action for the "Immortality" row. Toggles the native engine live and shows a
     * short explanation, because OFF and ON are used for different things (story fights
     * vs. free-roaming). Every call is wrapped: a dialog failure can never crash the menu.
     */
    static void chooseImmortality(final Gamepad g) {
        try {
            final Context c = g.getContext();
            final boolean on = Ac4Cheats.toggle(c);
            new AlertDialog.Builder(c)
                    .setTitle((ru(c) ? "\u0411\u0435\u0441\u0441\u043c\u0435\u0440\u0442\u0438\u0435: " : "Immortality: ")
                            + (on ? "ON" : "OFF"))
                    .setMessage(on
                            ? (ru(c) ? "\u0417\u0434\u043e\u0440\u043e\u0432\u044c\u0435, \u0434\u044b\u0445\u0430\u043d\u0438\u0435 \u0438 \u043a\u043e\u0440\u0430\u0431\u043b\u044c \u0441\u043d\u043e\u0432\u0430 \u043d\u0435\u0443\u044f\u0437\u0432\u0438\u043c\u044b. \u0412\u043a\u043b\u044e\u0447\u0430\u0435\u0442\u0441\u044f \u043c\u0433\u043d\u043e\u0432\u0435\u043d\u043d\u043e."
                                    : "Health, breath and the Jackdaw are immortal again. Applied instantly.")
                            : (ru(c) ? "\u041e\u0431\u044b\u0447\u043d\u044b\u0435 \u043f\u043e\u0432\u0440\u0435\u0436\u0434\u0435\u043d\u0438\u044f, \u0437\u0434\u043e\u0440\u043e\u0432\u044c\u0435 \u0438 \u0441\u043a\u0440\u0438\u043f\u0442\u044b \u043c\u0438\u0441\u0441\u0438\u0439 \u0441\u043d\u043e\u0432\u0430 \u0440\u0430\u0431\u043e\u0442\u0430\u044e\u0442 \u043a\u0430\u043a \u0432 \u043e\u0440\u0438\u0433\u0438\u043d\u0430\u043b\u0435. \u0412\u044b\u043a\u043b\u044e\u0447\u0430\u0435\u0442\u0441\u044f \u043c\u0433\u043d\u043e\u0432\u0435\u043d\u043d\u043e."
                                    : "Normal damage, health and scripted mission behavior are back. Applied instantly."))
                    .setPositiveButton("OK", null)
                    .setNeutralButton(ru(c) ? "\u041a\u043b\u044e\u0447\u0435\u0432\u044b\u0435 \u043f\u0435\u0440\u0441\u043e\u043d\u0430\u0436\u0438" : "Key NPCs",
                            new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    d.dismiss();
                                    chooseNpcImmortality(g);
                                }
                            })
                    .show();
        } catch (Throwable t) {
            toast(g, Ac4Cheats.valueLabel(g.getContext()));
        }
        g.invalidate();
    }

    /**
     * Optional aid for scripted ship fights (e.g. Roberts' fleet, where a target ship must
     * survive while the others sink): key NPCs are no longer kept at full health by the
     * engine, while Edward stays immortal. Off by default.
     */
    static void chooseNpcImmortality(final Gamepad g) {
        try {
            final Context c = g.getContext();
            boolean on = !Ac4Cheats.npcsOn(c);
            prefs(c).edit().putBoolean(Ac4Cheats.PREF_NPC_IMMORTALITY, on).apply();
            Ac4Cheats.setNpcs(c, on);
            new AlertDialog.Builder(c)
                    .setTitle(ru(c) ? "\u041a\u043b\u044e\u0447\u0435\u0432\u044b\u0435 \u043f\u0435\u0440\u0441\u043e\u043d\u0430\u0436\u0438: " : "Key NPCs: "
                            + (on ? "ON" : "OFF"))
                    .setMessage(on
                            ? (ru(c) ? "\u042d\u0434\u0432\u0430\u0440\u0434 \u043e\u0441\u0442\u0430\u0451\u0442\u0441\u044f \u0431\u0435\u0441\u0441\u043c\u0435\u0440\u0442\u043d\u044b\u043c, \u0430 \u0446\u0435\u043b\u0438 \u0441\u043a\u0440\u0438\u043f\u0442\u043e\u0432\u044b\u0445 \u0441\u0440\u0430\u0436\u0435\u043d\u0438\u0439 \u0441\u043d\u043e\u0432\u0430 \u043f\u043e\u043b\u0443\u0447\u0430\u044e\u0442 \u0443\u0440\u043e\u043d. \u041f\u0440\u0438\u043c\u0435\u043d\u044f\u0435\u0442\u0441\u044f \u0441\u0440\u0430\u0437\u0443."
                                    : "Edward stays immortal; targets of scripted fights take damage again. Applied instantly.")
                            : (ru(c) ? "\u0412\u0441\u0435 \u043f\u0435\u0440\u0441\u043e\u043d\u0430\u0436\u0438 \u0441\u043d\u043e\u0432\u0430 \u043f\u043e\u0434 \u0434\u0435\u0439\u0441\u0442\u0432\u0438\u0435\u043c \u0431\u0435\u0441\u0441\u043c\u0435\u0440\u0442\u0438\u044f."
                                    : "All characters are affected by immortality again."))
                    .setPositiveButton("OK", null)
                    .show();
        } catch (Throwable ignored) { }
        g.invalidate();
    }

    /* ---------------- import / export data manager ---------------- */

    /** Menu value for the Data Manager row (cheap, cached). */
    static String dataManagerValue(Context c) {
        return DataManager.summary(c);
    }

    /** Menu action for the Data Manager row. */
    static void openDataManager(Gamepad g) {
        DataManager.open(g);
    }

    static void toast(Gamepad g, String s) {
        try {
            Toast.makeText(g.getContext(), s, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
