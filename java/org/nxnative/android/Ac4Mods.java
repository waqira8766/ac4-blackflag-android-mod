package org.nxnative.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.system.Os;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * AC4 display / frame-rate / driver-profile plumbing added by this mod.
 * All settings become dm host environment variables at game start; the host
 * validates them itself and falls back with a logged [RED] line when a value
 * is unsupported — nothing is forced past the host's runtime capability
 * detection (present timing auto-enables only when the driver reports
 * VK_GOOGLE_display_timing, thermal cap and ADPF stay at their defaults
 * unless explicitly switched off here).
 */
public final class Ac4Mods {

    static final String PREF_RENDER_QUALITY = "render_quality";
    static final String PREF_FRAME_RATE = "frame_rate";
    static final String PREF_ADPF = "adpf_off";
    static final String PREF_THERMAL_OFF = "thermal_off";
    static final String PREF_ADPF_THERMAL_KEEP = "adpf_thermal_keep";
    static final String PREF_BUNDLED_TURNIP = "bundled_turnip";
    static final String PREF_PROFILES = "profile_hint";

    static final String[] QUALITIES = {"360", "480", "540", "600", "720", "900", "1080"};
    static final String[] QUALITY_LABELS_EN = {
            "360p · 0.50\u00d7 (lowest load)",
            "480p · 0.67\u00d7",
            "540p · 0.75\u00d7",
            "600p · 0.83\u00d7",
            "720p (default handheld)",
            "900p (docked 1080 \u00d7 0.83)",
            "1080p (docked, sharpest)"};
    static final String[] QUALITY_LABELS_RU = {
            "360p · 0.50\u00d7 (минимум нагрузки)",
            "480p · 0.67\u00d7",
            "540p · 0.75\u00d7",
            "600p · 0.83\u00d7",
            "720p (по умолчанию)",
            "900p (док 1080 \u00d7 0.83)",
            "1080p (док, максимум чёткости)"};

    static final String[] FPS_VALUES = {"60", "30", "game", "40exp", "uncapped"};
    static final String[] FPS_LABELS_EN = {
            "60 fps (ported 60-fps patch)",
            "30 fps (original step)",
            "Game's own step (DM_FPS_TARGET=0)",
            "40 fps \u00b7 experimental (540p profile: 40 Hz pacing)",
            "Uncapped (profiling; pacing warning, battery drain)"};
    static final String[] FPS_LABELS_RU = {
            "60 fps (порт-патч 60 fps)",
            "30 fps (оригинальный шаг)",
            "Шаг игры (DM_FPS_TARGET=0)",
            "40 fps \u00b7 эксперимент (профиль 540p: 40 Гц)",
            "Без ограничения (профилирование; предупреждение)"};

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

    /** Base height the game renders before DM_RENDER_SCALE is applied. */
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

    /** Called from GameStart.applyBlackFlagDisplay (replaces the original body). */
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
        for (int i = 0; i < FPS_VALUES.length; i++) {
            if (FPS_VALUES[i].equals(f)) return ru(c) ? FPS_LABELS_RU[i] : FPS_LABELS_EN[i];
        }
        return "60 fps";
    }

    /** Short profile summary for the menu row: e.g. "40 · 540p". */
    static String profileValue(Context c) {
        String f = frameRate(c);
        String fps = "60";
        if ("30".equals(f)) fps = "30";
        else if ("game".equals(f)) fps = ru(c) ? "\u0448\u0430\u0433 \u0438\u0433\u0440\u044b" : "game";
        else if ("40exp".equals(f)) fps = "40";
        else if ("uncapped".equals(f)) fps = ru(c) ? "\u0431\u0435\u0437 \u043b\u0438\u043c\u0438\u0442\u0430" : "uncapped";
        return fps + " \u00b7 " + renderHeight(c) + "p";
    }

    /**
     * Called from GameStart.start after the stock environment setup. Applies
     * frame-rate, pacing and driver profile env, then arms the cheat engine.
     */
    static void applyEnv(Context c) {
        try {
            String f = frameRate(c);
            if ("30".equals(f)) {
                Os.setenv("DM_FPS_TARGET", "30", true);
            } else if ("game".equals(f)) {
                Os.setenv("DM_FPS_TARGET", "0", true);
            } else if ("40exp".equals(f)) {
                // Experimental: 40 Hz synthesized vsync + 40 Hz present tick.
                // The game's 60-fps step stays; pacing is host-driven.
                Os.setenv("DM_FPS_TARGET", "60", true);
                Os.setenv("DM_VSYNC_HZ", "40", true);
                Os.setenv("DM_PRESENT_HZ", "40", true);
            } else if ("uncapped".equals(f)) {
                // Host's own uncapped profiling mode (logs a warning).
                Os.setenv("DM_FPS_TARGET", "60", true);
                Os.setenv("DM_PRESENT_HZ", "0", true);
            } else {
                Os.setenv("DM_FPS_TARGET", "60", true);
            }
            // Verified host semantics (libdmhost strings): DM_VK_ADPF=0 turns the
            // ADPF performance-hint session off (default on); DM_VK_THERMAL=0 keeps
            // the frame step's thermal cap off (default on); DM_VK_ADPF_THERMAL=0
            // keeps the hint session alive during thermal states (default: it closes).
            // All are opt-outs — stock behavior is preserved unless the user disables.
            boolean adpfOff = prefs(c).getBoolean(PREF_ADPF, false);
            boolean thermalOff = prefs(c).getBoolean(PREF_THERMAL_OFF, false);
            boolean adpfThermalKeep = prefs(c).getBoolean(PREF_ADPF_THERMAL_KEEP, false);
            if (adpfOff) Os.setenv("DM_VK_ADPF", "0", true);
            if (thermalOff) Os.setenv("DM_VK_THERMAL", "0", true);
            if (adpfThermalKeep) Os.setenv("DM_VK_ADPF_THERMAL", "0", true);
            // Present-timing auto-detection (VK_GOOGLE_display_timing) stays untouched.
            Diag.log(c, "[Perf] frame_rate=" + f + " adpf=" + (adpfOff ? "off" : "on (default)")
                    + " thermal=" + (thermalOff ? "off (user opt-out)" : "on (default)")
                    + " adpf_thermal_keep=" + adpfThermalKeep + "\n");
        } catch (Throwable t) {
            try { Diag.log(c, "[Perf] applyEnv failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
        applyDriverProfile(c);
        Cheats.arm(c);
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

    /** true when the bundled HAL driver is installed and selected. */
    static boolean usingBundledTurnip(Context c) {
        String b = bundledTurnip(c);
        return b.length() > 0 && "turnip".equals(GameStart.driverMode(c)) && driverFile(c).isFile();
    }

    static void applyDriverProfile(Context c) {
        try {
            if (usingBundledTurnip(c) && shimFile(c).isFile()) {
                // HAL-format driver: adrenotools path cannot open it directly;
                // point DM_VK_DRIVER at our forwarding shim instead.
                Os.setenv("AC4_TURNIP_HAL", driverFile(c).getAbsolutePath(), true);
                Os.setenv("DM_VK_DRIVER", shimFile(c).getAbsolutePath(), true);
                Diag.log(c, "[Driver] bundled Turnip (HAL) via libturniphal shim: "
                        + driverFile(c).getName() + " (" + bundledTurnip(c) + ")\n");
            }
        } catch (Throwable t) {
            try { Diag.log(c, "[Driver] profile failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    /** Extracts the bundled HAL driver from assets to files/turnip-driver.so. */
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

    static void uninstallBundledTurnip(Context c) {
        driverFile(c).delete();
        prefs(c).edit().remove(PREF_BUNDLED_TURNIP).apply();
    }

    /* ---------------- Uplay rewards unlock ---------------- */

    static final String PREF_UPLAY_UNLOCK = "unlock_uplay_rewards";

    static boolean uplayUnlocked(Context c) {
        return prefs(c).getBoolean(PREF_UPLAY_UNLOCK, false);
    }

    /** Short value for the menu row. */
    static String uplayRewardsValue(Context c) {
        if (uplayUnlocked(c)) return ru(c) ? "Вкл." : "On";
        return ru(c) ? "Выкл." : "Off";
    }

    /**
     * The port launches the game with /gamerewardsPurchased:0, which tells the
     * engine that no Uplay "Bought" rewards were purchased. Its own format
     * strings accept a 16-bit mask, so 65535 marks every reward as owned — this
     * is the port's supported unlock path for the Uplay-exclusive outfits,
     * weapons and ship cosmetics. Applies at the next full game start.
     */
    static void chooseUplayRewards(final Gamepad g) {
        final Context c = g.getContext();
        final boolean on = uplayUnlocked(c);
        String title = ru(c) ? "Награды Uplay (Clothing, weapons, ship)" : "Uplay rewards (outfits, weapons, ship)";
        String msg = ru(c)
                ? "Открыть все награды Uplay (клубные костюмы/оружие/оформление корабля)?\n\nПрименяется при следующем полном запуске игры. Это не «Unlock All» — обычные награды, требующие прохождения, остаются как есть."
                : "Unlock every Uplay reward (club outfits, weapons, ship cosmetics)?\n\nApplies on the next full game start. This is not 'Unlock All' — progression rewards that need story still behave normally.";
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(on ? (ru(c) ? "Выключить" : "Turn off") : (ru(c) ? "Включить" : "Turn on"),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                d.dismiss();
                                prefs(c).edit().putBoolean(PREF_UPLAY_UNLOCK, !on).apply();
                                toast(g, ru(c) ? "Готово. Полный перезапуск игры, чтобы применить."
                                        : "Applied at the next full game restart.");
                                g.invalidate();
                            }
                        })
                .setNegativeButton(ru(c) ? "Отмена" : "Cancel", null)
                .show();
    }

    /* ---------------- Adreno 710 GPU knobs (menu rows 15/16/17) ---------------- */

    static boolean adpfOff(Context c) {
        return prefs(c).getBoolean(PREF_ADPF, false);
    }

    static boolean thermalOff(Context c) {
        return prefs(c).getBoolean(PREF_THERMAL_OFF, false);
    }

    static boolean adpfThermalKeep(Context c) {
        return prefs(c).getBoolean(PREF_ADPF_THERMAL_KEEP, false);
    }

    static String onOff(Context c, boolean on) {
        if (on) return ru(c) ? "Вкл." : "On";
        return ru(c) ? "Выкл." : "Off";
    }

    static String adpfValue(Context c) {
        // default = host default (hint session on)
        return onOff(c, !adpfOff(c));
    }

    static String thermalValue(Context c) {
        // default = host default (thermal cap on); off is a user opt-out
        return thermalOff(c) ? (ru(c) ? "Выкл. (риск)" : "Off (risk)") : onOff(c, true);
    }

    static String adpfThermalValue(Context c) {
        return onOff(c, adpfThermalKeep(c));
    }

    static void chooseAdpf(final Gamepad g) {
        toggleRow(g, PREF_ADPF, adpfOff(g.getContext()),
                ru(g.getContext()) ? "Подсказки производительности (ADPF)"
                                   : "ADPF performance hints",
                ru(g.getContext())
                        ? "Включены по умолчанию: хост объявляет кадру дедлайн через ADPF (Snapdragon). Выключить, только если видишь артефакты."
                        : "On by default: the host reports each frame's deadline via ADPF (Snapdragon). Turn off only if you see artifacts.");
    }

    static void chooseThermal(final Gamepad g) {
        toggleRow(g, PREF_THERMAL_OFF, thermalOff(g.getContext()),
                ru(g.getContext()) ? "Тепловая защита" : "Thermal guard",
                ru(g.getContext())
                        ? "По умолчанию включена: при перегреве шаг кадра ограничивается. Выключение снимает защиту — следи за температурой (Adreno 710 на планшете)."
                        : "On by default: the frame step is capped when the device overheats. Turning it off removes that protection — watch temperatures (Adreno 710 tablet).");
    }

    static void chooseAdpfThermal(final Gamepad g) {
        toggleRow(g, PREF_ADPF_THERMAL_KEEP, adpfThermalKeep(g.getContext()),
                ru(g.getContext()) ? "ADPF-boost при перегреве" : "ADPF boost during thermal",
                ru(g.getContext())
                        ? "По умолчанию при перегреве сессия подсказок ADPF закрывается. Включение держит boost активным и в thermal-состоянии — может усилить троттлинг."
                        : "By default the ADPF hint session closes during thermal states. Enabling keeps the boost active then too — may worsen throttling.");
    }

    private static void toggleRow(final Gamepad g, final String key, final boolean cur,
                                  String title, String msg) {
        final Context c = g.getContext();
        final boolean ru = ru(c);
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setMessage(msg + "\n\n" + (ru ? "Сейчас: " : "Current: ") + (cur ? (ru ? "выкл." : "off") : (ru ? "вкл." : "on"))
                        + (ru ? ". Применяется при следующем полном запуске игры." : ". Applies at the next full game start."))
                .setPositiveButton(cur ? (ru ? "Включить" : "Turn on") : (ru ? "Выключить" : "Turn off"),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                d.dismiss();
                                prefs(c).edit().putBoolean(key, !cur).apply();
                                toast(g, ru ? "Готово. Полный перезапуск игры, чтобы применить."
                                             : "Applied at the next full game restart.");
                                g.invalidate();
                            }
                        })
                .setNegativeButton(ru ? "Отмена" : "Cancel", null)
                .show();
    }

    /* ---------------- overlay label ---------------- */

    static String fpsLabel(Context c, double fps) {
        try {
            return String.format(Locale.ROOT, "%.0f fps \u00b7 %dp", fps, renderHeight(c));
        } catch (Throwable t) {
            return String.format(Locale.ROOT, "%.0f fps", fps);
        }
    }

    /* ---------------- menus ---------------- */

    static void chooseRenderQuality(final Gamepad g) {
        final Context c = g.getContext();
        final String cur = renderQuality(c);
        String[] labels = new String[QUALITY_LABELS_EN.length];
        for (int i = 0; i < labels.length; i++) labels[i] = ru(c) ? QUALITY_LABELS_RU[i] : QUALITY_LABELS_EN[i];
        int sel = 0;
        for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i].equals(cur)) sel = i;
        new AlertDialog.Builder(c)
                .setTitle(ru(c) ? "Качество рендера" : "Render quality")
                .setSingleChoiceItems(labels, sel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i) {
                        d.dismiss();
                        if (QUALITIES[i].equals(renderQuality(c))) return;
                        GameStart.setRenderQuality(c, QUALITIES[i]);
                        toast(g, ru(c) ? "Перезапусти игру, чтобы применить качество графики."
                                : "Restart the game to apply render quality.");
                        g.invalidate();
                    }
                })
                .setNegativeButton(ru(c) ? "Отмена" : "Cancel", null)
                .show();
    }

    static void chooseFrameRate(final Gamepad g) {
        final Context c = g.getContext();
        final String cur = frameRate(c);
        String[] labels = new String[FPS_LABELS_EN.length];
        for (int i = 0; i < labels.length; i++) labels[i] = ru(c) ? FPS_LABELS_RU[i] : FPS_LABELS_EN[i];
        int sel = 0;
        for (int i = 0; i < FPS_VALUES.length; i++) if (FPS_VALUES[i].equals(cur)) sel = i;
        new AlertDialog.Builder(c)
                .setTitle(ru(c) ? "Частота кадров" : "Frame rate")
                .setSingleChoiceItems(labels, sel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i) {
                        d.dismiss();
                        prefs(c).edit().putString(PREF_FRAME_RATE, FPS_VALUES[i]).apply();
                        if ("40exp".equals(FPS_VALUES[i]) || "uncapped".equals(FPS_VALUES[i])) {
                            toast(g, ru(c)
                                    ? (FPS_VALUES[i].equals("40exp")
                                        ? "Экспериментально: шейдерный кэш нового размера может пересобраться."
                                        : "Профилирование: предупреждение хоста остаётся в силе.")
                                    : (FPS_VALUES[i].equals("40exp")
                                        ? "Experimental: 40 Hz pacing — verify on your device."
                                        : "Profiling mode: the host pacing warning applies."));
                        }
                        toast(g, ru(c) ? "Перезапусти игру, чтобы применить." : "Restart the game to apply.");
                        g.invalidate();
                    }
                })
                .setNegativeButton(ru(c) ? "Отмена" : "Cancel", null)
                .show();
    }

    /** Performance profile presets (render quality + frame rate + driver hint). */
    static void chooseProfile(final Gamepad g) {
        final Context c = g.getContext();
        final String[] names = ru(c) ? new String[]{
                "Sustained 40 \u00b7 540p (Adreno 710)", "Balanced 60 \u00b7 540p", "Performance 60 \u00b7 720p",
                "Battery 30 \u00b7 480p", "Sharpness 60 \u00b7 1080p (docked)"}
                : new String[]{
                "Sustained 40 \u00b7 540p (Adreno 710)", "Balanced 60 \u00b7 540p", "Performance 60 \u00b7 720p",
                "Battery 30 \u00b7 480p", "Sharpness 60 \u00b7 1080p (docked)"};
        final String[][] kv = {{"540", "40exp"}, {"540", "60"}, {"720", "60"}, {"480", "30"}, {"1080", "60"}};
        new AlertDialog.Builder(c)
                .setTitle(ru(c) ? "Профиль производительности" : "Performance profile")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i) {
                        d.dismiss();
                        GameStart.setRenderQuality(c, kv[i][0]);
                        prefs(c).edit().putString(PREF_FRAME_RATE, kv[i][1]).apply();
                        if (i == 0 && !usingBundledTurnip(c) && !GameStart.turnipFile(c).isFile()) {
                            confirmInstallTurnip(g, c);
                        } else {
                            toast(g, ru(c) ? "Перезапусти игру, чтобы применить профиль."
                                    : "Restart the game to apply the profile.");
                        }
                        g.invalidate();
                    }
                })
                .setNegativeButton(ru(c) ? "Отмена" : "Cancel", null)
                .show();
    }

    static void confirmInstallTurnip(final Gamepad g, final Context c) {
        new AlertDialog.Builder(c)
                .setTitle(ru(c) ? "Turnip для Adreno 710?" : "Turnip for Adreno 710?")
                .setMessage(ru(c)
                        ? "Установить встроенный Turnip (Mesa, HAL)? Драйвер не изменяется; сток-путь и защита от сбоев сохраняются."
                        : "Install the bundled Turnip (Mesa, HAL format)? The driver is not modified; the stock path and crash fallback stay.")
                .setPositiveButton(ru(c) ? "Установить" : "Install", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dd, int w) {
                        dd.dismiss();
                        boolean ok = installBundledTurnip(c);
                        toast(g, ok
                                ? (ru(c) ? "Turnip установлен. Полный перезапуск игры." : "Turnip installed. Fully restart the game.")
                                : (ru(c) ? "Установка не удалась — см. лог." : "Install failed — see the log."));
                    }
                })
                .setNegativeButton(ru(c) ? "Отмена" : "Cancel", null)
                .show();
    }

    static void toast(Gamepad g, String s) {
        try {
            Toast.makeText(g.getContext(), s, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
