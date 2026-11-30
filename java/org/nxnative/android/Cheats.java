package org.nxnative.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.SystemClock;
import android.content.SharedPreferences;

import android.graphics.Typeface;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * In-game cheat menu. Bridges to libcheatmenu.so, which applies the verified
 * Atmosphere-format programs inside the running game process.
 *
 * Status discipline (per spec, no fabricated results):
 *  - implemented   : verified programs shipped and applied by the engine
 *  - pending probe : rows exist but no verified offsets are shipped; codes can
 *                    be added at runtime through AC4_CHEATS_FILE once verified
 *  - unsupported   : would require runtime code hooks / save edits — not built
 */
public final class Cheats {

    static boolean libLoaded = false;
    static String libError = "";
    static String lastStatus = "";

    static {
        try {
            System.loadLibrary("cheatmenu");
            libLoaded = true;
        } catch (Throwable t) {
            libError = String.valueOf(t);
        }
    }

    static native String nativeInit();
    static native int nativeCount();
    static native String nativeInfo(int i);
    static native void nativeSet(int i, boolean on);
    static native void nativeValue(int i, long v);
    static native String nativeProbe();
    static native void nativeTerm();

    // Pending verified codes (no shipped offsets): shown for completeness.
    static final String[] PENDING_EN = {
            "Bullets, darts, smoke bombs & consumables",
            "Wood, metal, cloth, sugar, rum (ship resources)",
            "Crew, cannonballs, mortars, heavy shot",
            "Instant reload (player & cannons)"};
    static final String[] UNSUPPORTED_EN = {
            "No fall damage / one-hit kills (code hook)",
            "Invisibility, wanted level, unlimited abilities (code hook)",
            "Unlock all weapons/outfits/upgrades (save-data edit)"};

    static final long[] MONEY_PRESETS = {999999999L, 1000000L, 500000L};
    static final long[] SPEED_PRESETS = {0x40800000L, 0x40000000L, 0x41000000L}; // 4.0f, 2.0f, 8.0f

    private Cheats() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cheats", 0);
    }

    static boolean ru(Context c) {
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    /* ---------------- boot arming ---------------- */

    /** Applies persisted toggles once the guest module is mapped. */
    static void arm(final Context c) {
        if (!libLoaded) {
            try { Diag.log(c, "[Cheats] lib not loaded: " + libError + "\n"); } catch (Throwable ignored) { }
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (int tries = 0; tries < 120; tries++) {
                    try {
                        String s = nativeInit();
                        lastStatus = s;
                        if (s != null && s.contains("ready")) {
                            restore(c);
                            Diag.log(c, "[Cheats] armed: " + s + "\n");
                            return;
                        }
                    } catch (Throwable t) {
                        try { Diag.log(c, "[Cheats] arm error: " + t + "\n"); } catch (Throwable ignored) { }
                        return;
                    }
                    SystemClock.sleep(3000);
                }
                try { Diag.log(c, "[Cheats] guest module never mapped; cheats idle\n"); } catch (Throwable ignored) { }
            }
        }, "ac4-cheat-arm").start();
    }

    static void restore(Context c) {
        try {
            int n = nativeCount();
            for (int i = 0; i < n; i++) {
                boolean on = prefs(c).getBoolean("c" + i, false);
                nativeSet(i, on);
                long v = prefs(c).getLong("v" + i, Long.MIN_VALUE);
                if (v != Long.MIN_VALUE) nativeValue(i, v);
            }
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- menu UI ---------------- */

    static void open(final Gamepad g) {
        final Context c = g.getContext();
        if (!libLoaded) {
            new AlertDialog.Builder(c)
                    .setTitle(ru(c) ? "Читы" : "Cheats")
                    .setMessage((ru(c) ? "Библиотека не загрузилась:\n" : "Library failed to load:\n") + libError)
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        String status = nativeInit();
        lastStatus = status;
        final List<String> names = new ArrayList<>();
        final boolean[] checked = new boolean[64];
        final boolean[] verified = new boolean[64];
        int n = nativeCount();
        int moneyIdx = -1, speedIdx = -1;
        for (int i = 0; i < n && i < 64; i++) {
            String info = nativeInfo(i);
            String[] p = info != null ? info.split("\t", -1) : new String[0];
            String name = p.length > 0 ? p[0] : ("cheat " + i);
            boolean vf = p.length > 1 && "1".equals(p[1]);
            names.add((vf ? "\u2713 " : "\u2022 ") + name);
            verified[i] = vf;
            if ("money".equals(idOf(i))) moneyIdx = i;
            if ("speed".equals(idOf(i))) speedIdx = i;
            checked[i] = prefs(c).getBoolean("c" + i, false);
        }
        final int moneyIdxF = moneyIdx, speedIdxF = speedIdx;
        String[] items = names.toArray(new String[0]);
        final int nF = n;

        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (c.getResources().getDisplayMetrics().density * 16);
        box.setPadding(pad, pad / 2, pad, 0);

        TextView stat = new TextView(c);
        stat.setText(status == null ? "" : status);
        stat.setTextSize(12);
        stat.setTypeface(Typeface.MONOSPACE);
        box.addView(stat);

        final AlertDialog[] dlg = new AlertDialog[1];
        AlertDialog.Builder b = new AlertDialog.Builder(c)
                .setTitle(ru(c) ? "Читы \u00b7 AC4 Black Flag" : "Cheats \u00b7 AC4 Black Flag")
                .setMultiChoiceItems(items, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        toggle(c, which, isChecked);
                    }
                })
                .setPositiveButton(ru(c) ? "Закрыть" : "Close", null)
                .setNeutralButton(ru(c) ? "Статус" : "Status", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        status(g, nF);
                    }
                });
        final boolean ru = ru(c);
        b.setNegativeButton(ru ? "Все: вкл/выкл" : "Enable/Disable all", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int w) {
                d.dismiss();
                all(g, nF);
            }
        });
        dlg[0] = b.create();
        dlg[0].show();
    }

    static String idOf(int i) {
        switch (i) {
            case 0: return "health";
            case 1: return "max_health";
            case 2: return "air";
            case 3: return "ship";
            case 4: return "money";
            case 5: return "speed";
            default: return "x" + i;
        }
    }

    static void toggle(Context c, int i, boolean on) {
        try {
            nativeSet(i, on);
            prefs(c).edit().putBoolean("c" + i, on).apply();
            // value presets for configurable cheats
            if (on) {
                long v = prefs(c).getLong("v" + i, Long.MIN_VALUE);
                if (v == Long.MIN_VALUE) {
                    if ("money".equals(idOf(i))) nativeValue(i, 0x3B9AC9FFL);
                    if ("speed".equals(idOf(i))) nativeValue(i, 0x40800000L);
                }
            }
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] set failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    static void all(Gamepad g, final int n, boolean on) {
        Context c = g.getContext();
        for (int i = 0; i < n; i++) {
            try {
                nativeSet(i, on);
                prefs(c).edit().putBoolean("c" + i, on).apply();
                if (on) {
                    if ("money".equals(idOf(i))) nativeValue(i, 0x3B9AC9FFL);
                    if ("speed".equals(idOf(i))) nativeValue(i, 0x40800000L);
                }
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(c, on ? (ru(c) ? "Все читы включены" : "All cheats on")
                        : (ru(c) ? "Все читы выключены" : "All cheats off"),
                Toast.LENGTH_SHORT).show();
    }

    static void all(Gamepad g, int n) {
        final Gamepad gg = g;
        Context c = g.getContext();
        boolean anyOn = false;
        for (int i = 0; i < n; i++) anyOn |= prefs(c).getBoolean("c" + i, false);
        all(g, n, !anyOn);
    }

    /** Combined status report: implemented (with live stats), pending, unsupported. */
    static void status(Gamepad g, int n) {
        Context c = g.getContext();
        boolean ru = ru(c);
        StringBuilder sb = new StringBuilder();
        sb.append(ru ? "РЕАЛИЗОВАНО (программы проверены по сборке 85F5D5AB):\n"
                     : "IMPLEMENTED (verified programs for build 85F5D5AB):\n");
        for (int i = 0; i < n; i++) {
            String info = nativeInfo(i);
            String[] p = info != null ? info.split("\t", -1) : new String[0];
            String name = p.length > 0 ? p[0] : ("cheat " + i);
            String applied = p.length > 3 ? p[3] : "0";
            String failed = p.length > 4 ? p[4] : "0";
            sb.append("  \u2713 ").append(name)
              .append(ru ? " — применений: " : " — applied: ").append(applied)
              .append(ru ? ", ошибок: " : ", failed: ").append(failed).append('\n');
        }
        sb.append('\n').append(ru
                ? "ОЖИДАЕТ ПРОВЕРКИ НА УСТРОЙСТВЕ (смещения не поставляются — добавь проверенные коды через AC4_CHEATS_FILE):\n"
                : "PENDING ON-DEVICE PROBE (no offsets shipped — add verified codes via AC4_CHEATS_FILE):\n");
        for (String s : PENDING_EN) sb.append("  \u25cb ").append(s).append('\n');
        sb.append('\n').append(ru
                ? "НЕ ПОДЕРЖИВАЕТСЯ (требуется код-хук или правка сохранений — не реализовано):\n"
                : "UNSUPPORTED (needs a runtime code hook or save edit — not implemented):\n");
        for (String s : UNSUPPORTED_EN) sb.append("  \u2717 ").append(s).append('\n');
        String s;
        try {
            s = nativeProbe();
        } catch (Throwable t) {
            s = "probe failed: " + t;
        }
        sb.append("\n").append(s);
        try { Diag.log(c, "[Cheats status]\n" + sb + "\n"); } catch (Throwable ignored) { }
        ScrollView sc = new ScrollView(c);
        TextView tv = new TextView(c);
        tv.setText(sb.toString());
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setPadding(32, 32, 32, 32);
        sc.addView(tv);
        new AlertDialog.Builder(c)
                .setTitle(ru ? "Статус читов" : "Cheat status")
                .setView(sc)
                .setPositiveButton("OK", null)
                .show();
    }

    static void probe(Gamepad g) {
        Context c = g.getContext();
        String s;
        try {
            s = nativeProbe();
        } catch (Throwable t) {
            s = "probe failed: " + t;
        }
        try { Diag.log(c, "[Cheats probe]\n" + s + "\n"); } catch (Throwable ignored) { }
        ScrollView sc = new ScrollView(c);
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setPadding(24, 24, 24, 24);
        sc.addView(tv);
        new AlertDialog.Builder(c)
                .setTitle(ru(c) ? "Диагностика читов" : "Cheat diagnostics")
                .setView(sc)
                .setPositiveButton("OK", null)
                .show();
    }
}
