package org.nxnative.android;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * Premium rendering for the port's in-game overlay menu.
 *
 * Gamepad.menuDraw's body is replaced (smali patch) by a single call to
 * {@link #draw}. All geometry — panel (menuBox), rows (menuRow), close button
 * (menuCx/menuCy) — is taken from Gamepad's own helpers, so touch handling
 * (menuRowAt/menuTouch) stays pixel-aligned with what is drawn. menuBox
 * already scales its height with menuN, so adding rows needs no layout change.
 */
public final class MenuUI {

    private static final int GOLD = 0xFFD8B45A;
    private static final int INK = 0xFFF2F5F9;
    private static final int DIM = 0xA6000000;

    private MenuUI() {
    }

    static void draw(Gamepad g, Canvas c) {
        float u = g.menuUnit();
        RectF box = g.menuBox();

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // dim the game behind the menu
        c.drawColor(DIM);

        float r = 18f * u;

        // drop shadow
        p.setColor(0x66000000);
        p.setStyle(Paint.Style.FILL);
        c.drawRoundRect(new RectF(box.left + 4f * u, box.top + 8f * u,
                box.right + 4f * u, box.bottom + 8f * u), r, r, p);

        // panel: dark steel gradient
        p.setShader(new LinearGradient(box.left, box.top, box.left, box.bottom,
                0xFF131B26, 0xFF223041, Shader.TileMode.CLAMP));
        c.drawRoundRect(box, r, r, p);
        p.setShader(null);

        // gold border
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f * u);
        p.setColor(0xB3D8B45A);
        c.drawRoundRect(box, r, r, p);
        p.setStyle(Paint.Style.FILL);

        // ---- header (top 48u strip of the panel) ----
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTextAlign(Paint.Align.CENTER);
        float cx = box.centerX();

        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setColor(GOLD);
        t.setTextSize(11f * u);
        Paint.FontMetrics fmCap = t.getFontMetrics();
        float capBase = box.top + 9f * u - (fmCap.ascent + fmCap.descent) / 2f;
        c.drawText(g.tr("AC4 BLACK FLAG \u00b7 PORT MENU", "AC4 BLACK FLAG \u00b7 \u041c\u0415\u041d\u042e \u041f\u041e\u0420\u0422\u0410"),
                cx, capBase, t);

        t.setColor(INK);
        t.setTextSize(16f * u);
        Paint.FontMetrics fmTitle = t.getFontMetrics();
        float titleBase = box.top + 30f * u - (fmTitle.ascent + fmTitle.descent) / 2f;
        c.drawText(g.tr("Paused", "\u041f\u0430\u0443\u0437\u0430"), cx, titleBase, t);

        // accent line under the header
        p.setColor(0xCCD8B45A);
        c.drawRect(cx - 40f * u, box.top + 44f * u, cx + 40f * u, box.top + 46f * u, p);

        // ---- rows ----
        int n = g.menuN();
        t.setTypeface(Typeface.DEFAULT);
        t.setTextSize(17f * u);
        Paint.FontMetrics fm = t.getFontMetrics();

        Paint selFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint selBar = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint hair = new Paint(Paint.ANTI_ALIAS_FLAG);
        hair.setColor(0x1FFFFFFF);
        hair.setStrokeWidth(1f);

        for (int i = 0; i < n; i++) {
            RectF row = g.menuRow(i);
            if (i == g.menuSel) {
                selFill.setColor(0x2ED8B45A);
                c.drawRoundRect(row, 10f * u, 10f * u, selFill);
                selBar.setColor(GOLD);
                c.drawRect(row.left, row.top + 8f * u, row.left + 3f * u, row.bottom - 8f * u, selBar);
            }
            float base = row.centerY() - (fm.ascent + fm.descent) / 2f;

            t.setColor(INK);
            t.setTextAlign(Paint.Align.LEFT);
            c.drawText(g.menuLabel(i), row.left + 14f * u, base, t);

            String v = g.menuValue(i);
            if (v != null && v.length() > 0) {
                t.setColor(GOLD);
                t.setTextAlign(Paint.Align.RIGHT);
                c.drawText(v, row.right - 14f * u, base, t);
            }

            if (i + 1 < n) {
                RectF nx = g.menuRow(i + 1);
                c.drawLine(row.left + 14f * u, nx.top - 1f, row.right - 14f * u, nx.top - 1f, hair);
            }
        }

        // ---- close button (same anchor as the stock menu: menuCx/menuCy) ----
        float bx = g.menuCx();
        float by = g.menuCy();
        float br = 18f * g.u();
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xE6131B26);
        c.drawCircle(bx, by, br, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f * u);
        p.setColor(GOLD);
        c.drawCircle(bx, by, br, p);
        p.setStyle(Paint.Style.FILL);
        g.label(c, "\u2261", bx, by, 18f * g.u(), true);
    }
}
