package org.nxnative.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.SystemClock;
import android.content.SharedPreferences;
import android.text.InputType;

import android.graphics.Typeface;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.EditText;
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
    static native String nativeId(int i);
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
    static final float[] SPEED_PRESETS = {4.0f, 2.0f, 8.0f}; // published default 4.0f

    private Cheats() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cheats", 0);
    }

    static boolean ru(Context c) {
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    /* ---------------- boot arming ---------------- */

    /** Applies persisted toggles once the guest module is mapped and the worker runs. */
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
                        // "armed" is only returned once the guest module is mapped
                        // AND the apply worker thread is running.
                        if (s != null && s.contains("armed")) {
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
        final List<String> ids = new ArrayList<>();
        final boolean[] checked = new boolean[64];
        int n = nativeCount();
        for (int i = 0; i < n && i < 64; i++) {
            String info = nativeInfo(i);
            String[] p = info != null ? info.split("\t", -1) : new String[0];
            String name = p.length > 0 ? p[0] : ("cheat " + i);
            boolean vf = p.length > 1 && "1".equals(p[1]);
            names.add((vf ? "✓ " : "• ") + name);
            String id = nativeId(i);
            ids.add(id != null ? id : ("x" + i));
            checked[i] = prefs(c).getBoolean("c" + i, false);
        }
        String[] items = names.toArray(new String[0]);
        final String[] idsF = ids.toArray(new String[0]);
        final int nF = n;

        final boolean ru = ru(c);
        new AlertDialog.Builder(c)
                .setTitle(ru ? "Читы · AC4 Black Flag" : "Cheats · AC4 Black Flag")
                .setMultiChoiceItems(items, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        toggle(c, which, idsF[which], isChecked);
                    }
                })
                .setPositiveButton(ru ? "Закрыть" : "Close", null)
                .setNeutralButton(ru ? "Значения / статус" : "Values / status", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        valuesMenu(g, idsF, nF);
                    }
                })
                .setNegativeButton(ru ? "Все: вкл/выкл" : "Enable/Disable all", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        all(g, idsF, nF);
                    }
                })
                .show();
    }

    static void toggle(Context c, int i, String id, boolean on) {
        try {
            nativeSet(i, on);
            prefs(c).edit().putBoolean("c" + i, on).apply();
            if (on) {
                long v = prefs(c).getLong("v" + i, Long.MIN_VALUE);
                if (v == Long.MIN_VALUE) v = defaultValue(id);
                if (v != Long.MIN_VALUE) {
                    nativeValue(i, v);
                    prefs(c).edit().putLong("v" + i, v).apply();
                }
            }
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] set failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
    }

    static long defaultValue(String id) {
        if ("money".equals(id)) return 0x3B9AC9FFL;      // 999999999
        if ("speed".equals(id)) return 0x40800000L;      // 4.0f
        return Long.MIN_VALUE;
    }

    static void all(Gamepad g, String[] ids, final int n) {
        final Context c = g.getContext();
        boolean anyOn = false;
        for (int i = 0; i < n; i++) anyOn |= prefs(c).getBoolean("c" + i, false);
        boolean on = !anyOn;
        for (int i = 0; i < n; i++) {
            try {
                nativeSet(i, on);
                prefs(c).edit().putBoolean("c" + i, on).apply();
                if (on) {
                    long v = prefs(c).getLong("v" + i, Long.MIN_VALUE);
                    if (v == Long.MIN_VALUE) v = defaultValue(ids[i]);
                    if (v != Long.MIN_VALUE) {
                        nativeValue(i, v);
                        prefs(c).edit().putLong("v" + i, v).apply();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(c, on ? (ru(c) ? "Все читы включены" : "All cheats on")
                        : (ru(c) ? "Все читы выключены" : "All cheats off"),
                Toast.LENGTH_SHORT).show();
    }

    /* ---------------- configurable values ---------------- */

    /** Lists the configurable (fixed_value) cheats plus status/probe entries. */
    static void valuesMenu(final Gamepad g, final String[] ids, final int n) {
        final Context c = g.getContext();
        final boolean ru = ru(c);
        final List<String> labels = new ArrayList<>();
        final List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String info = nativeInfo(i);
            String[] p = info != null ? info.split("\t", -1) : new String[0];
            boolean fixed = p.length > 2 && "1".equals(p[2]);
            if (!fixed) continue;
            String name = p.length > 0 ? p[0] : ids[i];
            long cur = prefs(c).getLong("v" + i, Long.MIN_VALUE);
            if (cur == Long.MIN_VALUE) cur = defaultValue(ids[i]);
            labels.add(name + "  —  " + formatValue(ids[i], cur));
            idx.add(i);
        }
        labels.add(ru ? "Статус и диагностика" : "Status & diagnostics");
        idx.add(-1);
        labels.add(ru ? "Сырой пробник адресов" : "Raw address probe");
        idx.add(-2);
        new AlertDialog.Builder(c)
                .setTitle(ru ? "Значения читов" : "Cheat values")
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        int i = idx.get(which);
                        if (i == -1) status(g, n);
                        else if (i == -2) probe(g);
                        else chooseValue(g, i, ids[i]);
                    }
                })
                .setNegativeButton(ru ? "Назад" : "Back", null)
                .show();
    }

    static String formatValue(String id, long v) {
        if ("speed".equals(id)) {
            float f = Float.intBitsToFloat((int) v);
            return f + "× (0x" + Integer.toHexString((int) v) + ")";
        }
        return String.valueOf(v);
    }

    /** Preset list + custom entry for a configurable cheat. */
    static void chooseValue(final Gamepad g, final int i, final String id) {
        final Context c = g.getContext();
        final boolean ru = ru(c);
        final boolean isSpeed = "speed".equals(id);
        final long[] presets = isSpeed ? null : MONEY_PRESETS;
        final float[] fpresets = isSpeed ? SPEED_PRESETS : null;
        int count = (isSpeed ? fpresets.length : presets.length) + 1; // + custom
        String[] labels = new String[count];
        final long[] vals = new long[count];
        for (int k = 0; k < count - 1; k++) {
            if (isSpeed) {
                vals[k] = Float.floatToRawIntBits(fpresets[k]) & 0xFFFFFFFFL;
                labels[k] = fpresets[k] + "× (0x" + Integer.toHexString((int) vals[k]) + ")";
            } else {
                vals[k] = presets[k];
                labels[k] = String.valueOf(presets[k]);
            }
        }
        labels[count - 1] = ru ? "Свое значение…" : "Custom…";
        vals[count - 1] = Long.MIN_VALUE;
        long cur = prefs(c).getLong("v" + i, Long.MIN_VALUE);
        if (cur == Long.MIN_VALUE) cur = defaultValue(id);
        int sel = 0;
        for (int k = 0; k < count - 1; k++) if (vals[k] == cur) sel = k;
        new AlertDialog.Builder(c)
                .setTitle((ru ? "Значение: " : "Value: ") + id)
                .setSingleChoiceItems(labels, sel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (vals[which] == Long.MIN_VALUE) {
                            customValue(g, i, id, isSpeed);
                        } else {
                            applyValue(g, c, i, vals[which]);
                        }
                    }
                })
                .setNegativeButton(ru ? "Отмена" : "Cancel", null)
                .show();
    }

    static void customValue(final Gamepad g, final int i, final String id, final boolean isSpeed) {
        final Context c = g.getContext();
        final boolean ru = ru(c);
        final EditText et = new EditText(c);
        et.setInputType(isSpeed ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                               : InputType.TYPE_CLASS_NUMBER);
        long cur = prefs(c).getLong("v" + i, Long.MIN_VALUE);
        if (cur == Long.MIN_VALUE) cur = defaultValue(id);
        et.setText(isSpeed ? String.valueOf(Float.intBitsToFloat((int) cur)) : String.valueOf(cur));
        et.setSelection(et.getText().length());
        int pad = (int) (c.getResources().getDisplayMetrics().density * 20);
        et.setPadding(pad, pad / 2, pad, pad / 2);
        new AlertDialog.Builder(c)
                .setTitle((ru ? "Свое значение — " : "Custom value — ") + id
                        + (isSpeed ? (ru ? " (множитель скорости, напр. 4.0)" : " (speed multiplier, e.g. 4.0)")
                                   : (ru ? " (Риалы, целое)" : " (Reales, integer)")))
                .setView(et)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        try {
                            String s = et.getText().toString().trim();
                            long v = isSpeed
                                    ? (Float.floatToRawIntBits(Float.parseFloat(s)) & 0xFFFFFFFFL)
                                    : Long.parseLong(s);
                            applyValue(g, c, i, v);
                        } catch (Throwable t) {
                            Toast.makeText(c, ru ? "Неверное значение" : "Invalid value",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton(ru ? "Отмена" : "Cancel", null)
                .show();
    }

    static void applyValue(Gamepad g, Context c, int i, long v) {
        try {
            nativeValue(i, v);
            prefs(c).edit().putLong("v" + i, v).apply();
            Diag.log(c, "[Cheats] cheat " + i + " value -> " + v + "\n");
        } catch (Throwable t) {
            try { Diag.log(c, "[Cheats] value failed: " + t + "\n"); } catch (Throwable ignored) { }
        }
        Toast.makeText(c, formatValueSafe(i, v), Toast.LENGTH_SHORT).show();
        g.invalidate();
    }

    static String formatValueSafe(int i, long v) {
        try {
            String id = nativeId(i);
            return formatValue(id != null ? id : "", v);
        } catch (Throwable t) {
            return String.valueOf(v);
        }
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
            sb.append("  ✓ ").append(name)
              .append(ru ? " — применений: " : " — applied: ").append(applied)
              .append(ru ? ", ошибок: " : ", failed: ").append(failed).append('\n');
        }
        sb.append('\n').append(ru
                ? "ОЖИДАЕТ ПРОВЕРКИ НА УСТРОЙСТВЕ (смещения не поставляются — добавь проверенные коды через AC4_CHEATS_FILE):\n"
                : "PENDING ON-DEVICE PROBE (no offsets shipped — add verified codes via AC4_CHEATS_FILE):\n");
        for (String s : PENDING_EN) sb.append("  ○ ").append(s).append('\n');
        sb.append('\n').append(ru
                ? "НЕ ПОДДЕРЖИВАЕТСЯ (требуется код-хук или правка сохранений — не реализовано):\n"
                : "UNSUPPORTED (needs a runtime code hook or save edit — not implemented):\n");
        for (String s : UNSUPPORTED_EN) sb.append("  ✗ ").append(s).append('\n');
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
