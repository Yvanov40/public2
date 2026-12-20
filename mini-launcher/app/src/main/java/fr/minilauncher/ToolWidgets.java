package fr.minilauncher;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.widget.RemoteViews;

/**
 * Widgets de l'écran d'accueil : la lampe torche (toucher : allumer / éteindre, la tuile s'éclaire
 * et rayonne quand elle est allumée) et la veilleuse (toucher : la lancer). Tuiles de verre
 * dessinées à la main, dans le style du launcher.
 */
final class ToolWidgets {

    static final String ACTION_TORCH = "fr.minilauncher.widget.TORCH";
    private static final int S = 360; // taille du dessin (px), mis à l'échelle par le widget

    private ToolWidgets() {
    }

    /** Lampe torche. */
    public static final class TorchWidget extends AppWidgetProvider {
        @Override
        public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
            for (int id : ids) m.updateAppWidget(id, torchViews(c));
        }

        @Override
        public void onReceive(Context c, Intent i) {
            super.onReceive(c, i);
            if (ACTION_TORCH.equals(i.getAction())) Torch.widgetToggle(c.getApplicationContext());
        }
    }

    /** Veilleuse. */
    public static final class NightWidget extends AppWidgetProvider {
        @Override
        public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
            for (int id : ids) m.updateAppWidget(id, nightViews(c));
        }
    }

    /** La lampe a changé d'état : les widgets lampe se redessinent. */
    static void refreshTorch(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, TorchWidget.class));
            if (ids.length == 0) return;
            RemoteViews v = torchViews(c);
            for (int id : ids) m.updateAppWidget(id, v);
        } catch (RuntimeException ignored) {
        }
    }

    /** La couleur de la veilleuse a changé : les widgets veilleuse se redessinent. */
    static void refreshNight(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, NightWidget.class));
            if (ids.length == 0) return;
            RemoteViews v = nightViews(c);
            for (int id : ids) m.updateAppWidget(id, v);
        } catch (RuntimeException ignored) {
        }
    }

    private static RemoteViews torchViews(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_tool);
        v.setImageViewBitmap(R.id.widget_img, drawTorch(c, Torch.isOn()));
        Intent i = new Intent(c, TorchWidget.class).setAction(ACTION_TORCH);
        v.setOnClickPendingIntent(R.id.widget_img, PendingIntent.getBroadcast(c, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }

    private static RemoteViews nightViews(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_tool);
        v.setImageViewBitmap(R.id.widget_img, drawNight(c));
        Intent i = new Intent(c, NightLight.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.widget_img, PendingIntent.getActivity(c, 2, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }

    // ------------------------------------------------------------ dessin

    /** Tuile de verre : ombre, verre sombre (ou teinté), reflet en haut, liseré. */
    private static void tile(Canvas c, Paint p, int top, int bottom, int stroke) {
        RectF r = new RectF(S * 0.06f, S * 0.06f, S * 0.94f, S * 0.94f);
        float rad = S * 0.26f;
        p.setShader(null);
        p.setColor(0x40000000);
        c.drawRoundRect(r.left, r.top + S * 0.02f, r.right, r.bottom + S * 0.02f, rad, rad, p);
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, top, bottom, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(new LinearGradient(0, r.top, 0, r.centerY(), 0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(r.left + S * 0.04f, r.top + S * 0.03f, r.right - S * 0.04f, r.centerY(), rad * 0.8f, rad * 0.8f, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(S * 0.008f);
        p.setColor(stroke);
        c.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.FILL);
    }

    private static void label(Canvas c, String text, String sub, boolean dark) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTextAlign(Paint.Align.CENTER);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextSize(S * 0.085f);
        t.setColor(dark ? 0xFF3A2A10 : Color.WHITE);
        c.drawText(text, S / 2f, S * 0.80f, t);
        if (sub != null) {
            t.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            t.setTextSize(S * 0.062f);
            t.setColor(dark ? 0xAA3A2A10 : 0x99FFFFFF);
            c.drawText(sub, S / 2f, S * 0.875f, t);
        }
    }

    private static Bitmap drawTorch(Context ctx, boolean on) {
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (on) tile(c, p, 0xF2FFE6B0, 0xF2FFC768, 0x99FFFFFF);
        else tile(c, p, 0xD92A2E39, 0xD9141619, 0x40FFFFFF);
        float cx = S / 2f, cy = S * 0.40f;
        if (on) {
            // Rayons qui partent de la tête de la lampe.
            for (int i = -2; i <= 2; i++) {
                double a = Math.toRadians(-90 + i * 16);
                Path beam = new Path();
                float bx = cx, by = cy - S * 0.12f;
                float ex = bx + (float) Math.cos(a) * S * 0.24f, ey = by + (float) Math.sin(a) * S * 0.24f;
                float nx = (float) -Math.sin(a) * S * 0.035f, ny = (float) Math.cos(a) * S * 0.035f;
                beam.moveTo(bx, by);
                beam.lineTo(ex - nx, ey - ny);
                beam.lineTo(ex + nx, ey + ny);
                beam.close();
                p.setShader(new LinearGradient(bx, by, ex, ey, 0xCCFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                c.drawPath(beam, p);
            }
            p.setShader(new RadialGradient(cx, cy - S * 0.1f, S * 0.3f, 0x88FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy - S * 0.1f, S * 0.3f, p);
            p.setShader(null);
        }
        // La lampe : tête évasée, corps, bouton.
        int ink = on ? 0xFF3A2A10 : 0xEEFFFFFF;
        p.setColor(ink);
        Path head = new Path();
        head.moveTo(cx - S * 0.10f, cy - S * 0.11f);
        head.lineTo(cx + S * 0.10f, cy - S * 0.11f);
        head.lineTo(cx + S * 0.06f, cy - S * 0.02f);
        head.lineTo(cx - S * 0.06f, cy - S * 0.02f);
        head.close();
        c.drawPath(head, p);
        c.drawRoundRect(cx - S * 0.055f, cy - S * 0.01f, cx + S * 0.055f, cy + S * 0.17f, S * 0.025f, S * 0.025f, p);
        p.setColor(on ? 0xFFFFE6B0 : 0xFF2A2E39);
        c.drawCircle(cx, cy + S * 0.06f, S * 0.018f, p);
        String sub = on ? (Torch.adjustable(ctx) ? Math.max(1, Store.get(ctx).num("torchLevel", 60)) + " %" : "Allumée") : "Éteinte";
        label(c, "Lampe", sub, on);
        return b;
    }

    private static Bitmap drawNight(Context ctx) {
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        tile(c, p, 0xE61A1F3D, 0xE60A0D1C, 0x40FFFFFF);
        int col = NightLight.COLORS[Math.max(0, Math.min(NightLight.COLORS.length - 1, Store.get(ctx).num("nightColor", 0)))];
        float cx = S / 2f, cy = S * 0.40f, r = S * 0.15f;
        // Halo de la couleur choisie pour la veilleuse.
        p.setShader(new RadialGradient(cx, cy, r * 2.4f, Tools.withAlpha(col, 140), Tools.withAlpha(col, 0), Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 2.4f, p);
        p.setShader(null);
        // Croissant de lune.
        Path moon = new Path();
        moon.addCircle(cx, cy, r, Path.Direction.CW);
        Path cut = new Path();
        cut.addCircle(cx + r * 0.55f, cy - r * 0.3f, r * 0.85f, Path.Direction.CW);
        moon.op(cut, Path.Op.DIFFERENCE);
        p.setColor(Tools.blend(col, Color.WHITE, 0.45f));
        c.drawPath(moon, p);
        // Étoiles.
        p.setColor(0xDDFFFFFF);
        float[][] stars = {{0.70f, 0.24f, 0.016f}, {0.78f, 0.40f, 0.010f}, {0.30f, 0.22f, 0.011f}, {0.64f, 0.50f, 0.008f}};
        for (float[] s : stars) star(c, p, S * s[0], S * s[1], S * s[2]);
        label(c, "Veilleuse", NightLight.COLOR_NAMES[Math.max(0, Math.min(NightLight.COLOR_NAMES.length - 1,
                Store.get(ctx).num("nightColor", 0)))], false);
        return b;
    }

    /** Petite étoile à quatre branches. */
    private static void star(Canvas c, Paint p, float x, float y, float r) {
        Path s = new Path();
        s.moveTo(x, y - r * 2.4f);
        s.quadTo(x, y, x + r * 2.4f, y);
        s.quadTo(x, y, x, y + r * 2.4f);
        s.quadTo(x, y, x - r * 2.4f, y);
        s.quadTo(x, y, x, y - r * 2.4f);
        s.close();
        c.drawPath(s, p);
    }
}
