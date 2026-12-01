package org.nxnative.android;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * Upgraded Port Menu UI (v1.3.0) — defensive, zero-allocation rendering with
 * automatic fallback to Gamepad.menuDrawStock on any unexpected state.
 *
 * Geometry (menuBox, menuRow, menuCx/menuCy, menuN) comes strictly from
 * Gamepad's own helpers so touch hit-testing stays pixel-aligned.
 */
public final class MenuUI {

    private static final int BACKDROP   = 0xB805090F;
    private static final int PANEL_TOP  = 0xF7111A27;
    private static final int PANEL_BOT  = 0xF71B293B;
    private static final int SHADOW     = 0x7A000000;
    private static final int GOLD       = 0xFFE2BE68;
    private static final int GOLD_SOFT  = 0x99D8B45A;
    private static final int GOLD_PILL  = 0x26E2BE68;
    private static final int GOLD_PILL_B = 0x55E2BE68;
    private static final int SEL_TOP    = 0x38E2BE68;
    private static final int SEL_BOT    = 0x1AE2BE68;
    private static final int INK        = 0xFFF4F7FB;
    private static final int INK_MUTED  = 0x88C8D4E3;
    private static final int HAIRLINE   = 0x1AFFFFFF;
    private static final int INNER_GLOW = 0x16FFFFFF;

    private static final Paint P_FILL    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint P_STROKE  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint P_TEXT    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint P_BADGE   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint P_HAIR    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint.FontMetrics FM = new Paint.FontMetrics();
    private static final RectF TMP_RECT  = new RectF();
    private static final RectF PILL_RECT = new RectF();
    private static final Path DIAMOND    = new Path();

    private static LinearGradient sPanelGrad;
    private static float sGradTop = Float.NaN, sGradBot = Float.NaN;

    static {
        P_FILL.setStyle(Paint.Style.FILL);
        P_STROKE.setStyle(Paint.Style.STROKE);
        P_HAIR.setStyle(Paint.Style.STROKE);
        P_HAIR.setColor(HAIRLINE);
        P_HAIR.setStrokeWidth(1f);
        P_BADGE.setStyle(Paint.Style.FILL);
    }

    private MenuUI() {
    }

    /**
     * Returns true when custom rendering succeeded; returns false on any
     * error so the smali wrapper falls back to Gamepad.menuDrawStock(Canvas).
     */
    static boolean draw(Gamepad g, Canvas c) {
        if (g == null || c == null) return false;
        try {
            drawImpl(g, c);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void drawImpl(Gamepad g, Canvas c) {
        float u = g.menuUnit();
        if (u <= 0f || Float.isNaN(u)) return;
        RectF box = g.menuBox();
        if (box == null || box.width() <= 0f || box.height() <= 0f) return;

        // 1. Dimmed backdrop
        c.drawColor(BACKDROP);

        float r = 20f * u;

        // 2. Soft drop shadow
        P_FILL.setShader(null);
        P_FILL.setColor(SHADOW);
        TMP_RECT.set(box.left + 3f * u, box.top + 9f * u, box.right + 3f * u, box.bottom + 9f * u);
        c.drawRoundRect(TMP_RECT, r, r, P_FILL);

        // 3. Main panel with cached vertical gradient
        if (sPanelGrad == null || sGradTop != box.top || sGradBot != box.bottom) {
            sPanelGrad = new LinearGradient(0f, box.top, 0f, box.bottom,
                    PANEL_TOP, PANEL_BOT, Shader.TileMode.CLAMP);
            sGradTop = box.top;
            sGradBot = box.bottom;
        }
        P_FILL.setShader(sPanelGrad);
        c.drawRoundRect(box, r, r, P_FILL);
        P_FILL.setShader(null);

        // 4. Subtle top inner sheen + brushed gold outer border
        TMP_RECT.set(box.left + 1.5f * u, box.top + 1.5f * u, box.right - 1.5f * u, box.bottom - 1.5f * u);
        P_STROKE.setStrokeWidth(1f * u);
        P_STROKE.setColor(INNER_GLOW);
        c.drawRoundRect(TMP_RECT, Math.max(2f, r - 1.5f * u), Math.max(2f, r - 1.5f * u), P_STROKE);

        P_STROKE.setStrokeWidth(1.6f * u);
        P_STROKE.setColor(GOLD_SOFT);
        c.drawRoundRect(box, r, r, P_STROKE);

        // 5. Header strip (top 48u of panel, matching stock menuRow(0) start)
        float cx = box.centerX();
        P_TEXT.setTextAlign(Paint.Align.CENTER);
        P_TEXT.setTypeface(Typeface.DEFAULT_BOLD);
        P_TEXT.setColor(GOLD);
        P_TEXT.setTextSize(10.5f * u);
        P_TEXT.getFontMetrics(FM);
        float capBase = box.top + 11f * u - (FM.ascent + FM.descent) * 0.5f;
        String cap = safe(g.tr("AC4 BLACK FLAG \u00b7 PORT", "AC4 BLACK FLAG \u00b7 \u041f\u041e\u0420\u0422"));
        c.drawText(cap, cx, capBase, P_TEXT);

        P_TEXT.setColor(INK);
        P_TEXT.setTextSize(16.5f * u);
        P_TEXT.getFontMetrics(FM);
        float titleBase = box.top + 29f * u - (FM.ascent + FM.descent) * 0.5f;
        String title = safe(g.tr("Paused", "\u041f\u0430\u0443\u0437\u0430"));
        c.drawText(title, cx, titleBase, P_TEXT);

        // Ornamental gold rule with center diamond
        float ruleY = box.top + 43.5f * u;
        float halfW = Math.min(72f * u, box.width() * 0.28f);
        P_FILL.setColor(GOLD_SOFT);
        c.drawRect(cx - halfW, ruleY - 0.7f * u, cx - 5f * u, ruleY + 0.7f * u, P_FILL);
        c.drawRect(cx + 5f * u, ruleY - 0.7f * u, cx + halfW, ruleY + 0.7f * u, P_FILL);
        DIAMOND.rewind();
        DIAMOND.moveTo(cx, ruleY - 3f * u);
        DIAMOND.lineTo(cx + 3f * u, ruleY);
        DIAMOND.lineTo(cx, ruleY + 3f * u);
        DIAMOND.lineTo(cx - 3f * u, ruleY);
        DIAMOND.close();
        P_FILL.setColor(GOLD);
        c.drawPath(DIAMOND, P_FILL);

        // 6. Rows
        int n = g.menuN();
        if (n < 0) n = 0;
        if (n > 32) n = 32;

        float labelSize = 16.5f * u;
        float valSize   = 13.5f * u;

        for (int i = 0; i < n; i++) {
            RectF row = g.menuRow(i);
            if (row == null) continue;
            boolean sel = (i == g.menuSel);

            if (sel) {
                TMP_RECT.set(row.left + 6f * u, row.top + 2f * u, row.right - 6f * u, row.bottom - 2f * u);
                P_FILL.setColor(SEL_TOP);
                c.drawRoundRect(TMP_RECT, 10f * u, 10f * u, P_FILL);
                P_STROKE.setStrokeWidth(1f * u);
                P_STROKE.setColor(GOLD_PILL_B);
                c.drawRoundRect(TMP_RECT, 10f * u, 10f * u, P_STROKE);

                // Left gold selection bar
                P_FILL.setColor(GOLD);
                TMP_RECT.set(row.left + 6f * u, row.top + 8f * u, row.left + 9.5f * u, row.bottom - 8f * u);
                c.drawRoundRect(TMP_RECT, 2f * u, 2f * u, P_FILL);
            }

            // Label (left)
            P_TEXT.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            P_TEXT.setTextSize(labelSize);
            P_TEXT.getFontMetrics(FM);
            float base = row.centerY() - (FM.ascent + FM.descent) * 0.5f;
            P_TEXT.setColor(sel ? INK : 0xE6E9EFF7);
            P_TEXT.setTextAlign(Paint.Align.LEFT);
            String lbl = safe(g.menuLabel(i));
            c.drawText(lbl, row.left + 18f * u, base, P_TEXT);

            // Value capsule badge (right)
            String val = g.menuValue(i);
            if (val != null && val.length() > 0) {
                P_TEXT.setTypeface(Typeface.DEFAULT_BOLD);
                P_TEXT.setTextSize(valSize);
                P_TEXT.getFontMetrics(FM);
                float vw = P_TEXT.measureText(val);
                float padX = 9f * u;
                float padY = 4f * u;
                float textH = FM.descent - FM.ascent;
                float rightEdge = row.right - 14f * u;
                float pillH = Math.min(row.height() - 8f * u, textH + padY * 2f);
                float pillTop = row.centerY() - pillH * 0.5f;
                PILL_RECT.set(rightEdge - vw - padX * 2f, pillTop, rightEdge, pillTop + pillH);

                P_BADGE.setColor(sel ? 0x38E2BE68 : GOLD_PILL);
                c.drawRoundRect(PILL_RECT, pillH * 0.5f, pillH * 0.5f, P_BADGE);
                P_STROKE.setStrokeWidth(0.9f * u);
                P_STROKE.setColor(GOLD_PILL_B);
                c.drawRoundRect(PILL_RECT, pillH * 0.5f, pillH * 0.5f, P_STROKE);

                P_TEXT.setColor(GOLD);
                P_TEXT.setTextAlign(Paint.Align.CENTER);
                float vBase = PILL_RECT.centerY() - (FM.ascent + FM.descent) * 0.5f;
                c.drawText(val, PILL_RECT.centerX(), vBase, P_TEXT);
            }

            // Hairline divider between unselected rows
            if (i + 1 < n && !sel && (i + 1) != g.menuSel) {
                RectF nx = g.menuRow(i + 1);
                if (nx != null) {
                    float ly = (row.bottom + nx.top) * 0.5f;
                    c.drawLine(row.left + 18f * u, ly, row.right - 18f * u, ly, P_HAIR);
                }
            }
        }

        // 7. Subtle version tag at bottom-right of panel
        P_TEXT.setTypeface(Typeface.DEFAULT);
        P_TEXT.setTextSize(9f * u);
        P_TEXT.setColor(INK_MUTED);
        P_TEXT.setTextAlign(Paint.Align.RIGHT);
        c.drawText("v1.3.0", box.right - 12f * u, box.bottom - 5f * u, P_TEXT);

        // 8. Close medallion (same anchor as stock menu: menuCx/menuCy)
        float bx = g.menuCx();
        float by = g.menuCy();
        float gu = g.u();
        float br = 18f * gu;
        P_FILL.setColor(0xEB111A27);
        c.drawCircle(bx, by, br, P_FILL);
        P_STROKE.setStrokeWidth(1.6f * u);
        P_STROKE.setColor(GOLD);
        c.drawCircle(bx, by, br, P_STROKE);
        g.label(c, "\u2261", bx, by, 18f * gu, true);
    }

    private static String safe(String s) {
        return s != null ? s : "";
    }
}
