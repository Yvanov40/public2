package fr.minilauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Habillage des icônes d'applis : pack d'icônes, forme commune, noir et blanc ou teinte.
 * Tout est facultatif ; sans réglage, l'icône d'origine est rendue telle quelle. En cas de
 * souci avec une icône, on garde l'originale.
 */
final class Icons {

    static final String[] SHAPES = {"D'origine", "Rond", "Carré arrondi", "Carré très arrondi", "Goutte"};
    static final String[] COLORS = {"D'origine", "Noir et blanc", "Teintées (couleur d'accent)"};

    private static final int SIZE = 144;

    private static String loadedPack;
    private static Map<String, String> packMap = new HashMap<>();
    private static Resources packRes;

    private Icons() {
    }

    /** Résumé des réglages : s'il change, les icônes gardées en mémoire ne valent plus rien. */
    static String signature(Context c) {
        Store s = Store.get(c);
        String pack = s.iconPack();
        return s.iconShape() + ":" + s.iconColors() + ":" + (pack == null ? "" : pack)
                + ":" + (s.iconColors() == 2 ? s.accent() : 0);
    }

    /** L'icône habillée selon les réglages (appelé hors du fil principal). */
    static Drawable style(Context c, ComponentName cn, Drawable raw) {
        if (raw == null) return null;
        try {
            Store s = Store.get(c);
            int shape = s.iconShape(), colors = s.iconColors();
            Drawable packed = fromPack(c, s.iconPack(), cn);
            Drawable src = packed != null ? packed : raw;
            if (shape == 0 && colors == 0) return src;

            Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(b);
            boolean adaptive = src instanceof AdaptiveIconDrawable;
            Drawable mono = null;
            if (colors == 2 && adaptive && android.os.Build.VERSION.SDK_INT >= 33) {
                mono = ((AdaptiveIconDrawable) src).getMonochrome();
            }
            int accent = s.accent();
            if (mono != null) {
                // Icône « à thème » fournie par l'appli : son dessin en couleur d'accent sur fond sombre.
                canvas.drawColor(0xFF20232C);
                mono = mono.mutate();
                mono.setTint(accent);
                layer(mono, canvas);
            } else if (adaptive && shape != 0) {
                AdaptiveIconDrawable a = (AdaptiveIconDrawable) src;
                if (a.getBackground() != null) layer(a.getBackground(), canvas);
                else canvas.drawColor(0xFFF2F3F5);
                if (a.getForeground() != null) layer(a.getForeground(), canvas);
            } else if (shape != 0) {
                // Ancienne icône : posée, un peu réduite, sur une plaque claire de la forme voulue.
                canvas.drawColor(0xFFF2F3F5);
                int m = (int) (SIZE * 0.14f);
                src.setBounds(m, m, SIZE - m, SIZE - m);
                src.draw(canvas);
            } else {
                src.setBounds(0, 0, SIZE, SIZE);
                src.draw(canvas);
            }

            if (shape != 0 || mono != null) {
                Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
                cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                Bitmap mask = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ALPHA_8);
                Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
                solid.setColor(Color.BLACK);
                new Canvas(mask).drawPath(path(shape == 0 ? 2 : shape), solid);
                canvas.drawBitmap(mask, 0, 0, cut);
            }

            if (colors != 0 && mono == null) {
                // Noir et blanc, ou gris ramenés vers la couleur d'accent.
                ColorMatrix m = new ColorMatrix();
                m.setSaturation(0f);
                if (colors == 2) {
                    ColorMatrix tint = new ColorMatrix();
                    tint.setScale(0.25f + 0.75f * Color.red(accent) / 255f, 0.25f + 0.75f * Color.green(accent) / 255f,
                            0.25f + 0.75f * Color.blue(accent) / 255f, 1f);
                    m.postConcat(tint);
                }
                Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
                Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
                p.setColorFilter(new ColorMatrixColorFilter(m));
                new Canvas(out).drawBitmap(b, 0, 0, p);
                b = out;
            }
            return new BitmapDrawable(c.getResources(), b);
        } catch (RuntimeException | OutOfMemoryError e) {
            return raw;
        }
    }

    /** Une couche d'icône adaptative déborde d'un quart de chaque côté. */
    private static void layer(Drawable d, Canvas canvas) {
        int o = SIZE / 4;
        d.setBounds(-o, -o, SIZE + o, SIZE + o);
        d.draw(canvas);
    }

    private static Path path(int shape) {
        Path p = new Path();
        float s = SIZE;
        switch (shape) {
            case 1:
                p.addCircle(s / 2f, s / 2f, s / 2f, Path.Direction.CW);
                break;
            case 3:
                p.addRoundRect(new RectF(0, 0, s, s), s * 0.36f, s * 0.36f, Path.Direction.CW);
                break;
            case 4: { // goutte : trois coins ronds, un coin presque droit en bas à droite
                float r = s / 2f, k = s * 0.12f;
                p.addRoundRect(new RectF(0, 0, s, s), new float[]{r, r, r, r, k, k, r, r}, Path.Direction.CW);
                break;
            }
            default:
                p.addRoundRect(new RectF(0, 0, s, s), s * 0.24f, s * 0.24f, Path.Direction.CW);
                break;
        }
        return p;
    }

    // ------------------------------------------------------------ packs d'icônes

    /** Packs installés : {paquet, nom}. */
    static List<String[]> packs(Context c) {
        List<String[]> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        String[] actions = {"org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme"};
        for (String action : actions) {
            try {
                for (ResolveInfo r : pm.queryIntentActivities(new Intent(action), 0)) {
                    String pkg = r.activityInfo.packageName;
                    boolean known = false;
                    for (String[] o : out) if (o[0].equals(pkg)) known = true;
                    if (known) continue;
                    CharSequence label = r.activityInfo.applicationInfo.loadLabel(pm);
                    out.add(new String[]{pkg, label == null ? pkg : label.toString()});
                }
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    private static synchronized Drawable fromPack(Context c, String pack, ComponentName cn) {
        if (pack == null || pack.isEmpty()) return null;
        try {
            if (!pack.equals(loadedPack)) load(c, pack);
            if (packRes == null) return null;
            String name = packMap.get(cn.getPackageName() + "/" + cn.getClassName());
            if (name == null) return null;
            int id = packRes.getIdentifier(name, "drawable", pack);
            if (id == 0) id = packRes.getIdentifier(name, "mipmap", pack);
            return id == 0 ? null : packRes.getDrawable(id, null);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** Lit la table « appli → dessin » du pack (appfilter.xml, dans res/xml ou assets). */
    private static void load(Context c, String pack) {
        loadedPack = pack;
        packMap = new HashMap<>();
        packRes = null;
        try {
            Resources res = c.getPackageManager().getResourcesForApplication(pack);
            XmlPullParser xml = null;
            int id = res.getIdentifier("appfilter", "xml", pack);
            java.io.InputStream in = null;
            if (id != 0) {
                xml = res.getXml(id);
            } else {
                in = res.getAssets().open("appfilter.xml");
                xml = android.util.Xml.newPullParser();
                xml.setInput(in, "UTF-8");
            }
            for (int ev = xml.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = xml.next()) {
                if (ev != XmlPullParser.START_TAG || !"item".equals(xml.getName())) continue;
                String comp = xml.getAttributeValue(null, "component");
                String drawable = xml.getAttributeValue(null, "drawable");
                if (comp == null || drawable == null) continue;
                int a = comp.indexOf('{'), z = comp.indexOf('}');
                if (a < 0 || z <= a) continue;
                packMap.put(comp.substring(a + 1, z), drawable);
            }
            if (in != null) in.close();
            packRes = res;
        } catch (Exception ignored) {
        }
    }
}
