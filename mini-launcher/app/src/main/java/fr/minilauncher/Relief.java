package fr.minilauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Random;

/**
 * Fond d'écran en 3D, qui suit l'inclinaison du téléphone. Deux effets, seuls ou ensemble :
 * une photo choisie dont le proche se déplace devant le lointain (voir DepthMap), et des lumières
 * qui flottent à plusieurs distances. Android interdit de lire le fond du téléphone : la photo
 * est donc choisie ici, et copiée dans les fichiers du launcher.
 */
final class Relief extends View {

    static final String[] MOVES = {"Quand j'incline", "Aussi au retour sur l'accueil", "Tout le temps"};
    static final String[] NAMES = {"Désactivé", "Lumières flottantes", "Photo en relief", "Photo et lumières"};
    private static final int NX = 36, NY = 80, DW = 54, DH = 120;

    private final Store store;
    private final float dp;
    private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint orb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private Bitmap photo;
    private float[] depth;
    private final float[] verts = new float[(NX + 1) * (NY + 1) * 2];
    private long loaded = -1;
    private float goalX, goalY, x, y;
    private long shownAt;      // retour sur l'accueil : la caméra bouge un moment toute seule
    private static final long SWAY = 7000;
    private float limit = Float.MAX_VALUE; // au-delà, la photo se replierait sur elle-même
    /** x, y (0..1), distance (0 loin, 1 proche), phase. */
    private final float[][] orbs = new float[34][4];
    private RadialGradient soft, crisp;
    private int gradFor;

    Relief(Context c) {
        super(c);
        store = Store.get(c);
        dp = getResources().getDisplayMetrics().density;
        Random r = new Random(11);
        for (int i = 0; i < orbs.length; i++) { // du plus lointain au plus proche
            orbs[i][0] = r.nextFloat();
            orbs[i][1] = r.nextFloat();
            orbs[i][2] = (float) Math.pow(i / (float) (orbs.length - 1), 1.5);
            orbs[i][3] = r.nextFloat() * 6.28f;
        }
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private static int mode(Context c) {
        return Store.get(c).num("relief", 1);
    }

    static boolean enabled(Context c) {
        return mode(c) != 0;
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "relief.jpg");
    }

    static boolean hasPhoto(Context c) {
        return file(c).exists();
    }

    /** La photo couvre-t-elle le fond du téléphone ? */
    static boolean covers(Context c) {
        return mode(c) >= 2 && hasPhoto(c);
    }

    /** Relit la photo si elle a changé (retour sur l'accueil). */
    void reload() {
        shownAt = SystemClock.uptimeMillis();
        invalidate();
        Context app = getContext().getApplicationContext();
        if (!covers(app)) {
            photo = null;
            loaded = -1;
            return;
        }
        long stamp = file(app).lastModified();
        if (stamp == loaded) return;
        loaded = stamp;
        new Thread(() -> {
            Bitmap b = BitmapFactory.decodeFile(file(app).getPath());
            if (b == null) return;
            float[] d = depthOf(b);
            post(() -> {
                if (loaded != stamp) return;
                photo = b;
                depth = d;
                limit = DepthMap.limit(d, NX, NY, getWidth(), getHeight());
                shownAt = SystemClock.uptimeMillis();
                invalidate();
            });
        }, "relief").start();
    }

    private static float[] depthOf(Bitmap b) {
        int[] px = new int[DW * DH];
        // Réduction par moitiés : chaque pixel reste la moyenne de sa zone.
        Bitmap s = b;
        while (s.getWidth() / 2 > DW && s.getHeight() / 2 > DH) {
            s = Bitmap.createScaledBitmap(s, s.getWidth() / 2, s.getHeight() / 2, true);
        }
        s = Bitmap.createScaledBitmap(s, DW, DH, true);
        s.getPixels(px, 0, DW, 0, 0, DW, DH);
        float[] d = DepthMap.compute(px, DW, DH), out = new float[(NX + 1) * (NY + 1)];
        for (int j = 0; j <= NY; j++) {
            for (int i = 0; i <= NX; i++) {
                out[j * (NX + 1) + i] = DepthMap.at(d, DW, DH, i / (float) NX, j / (float) NY);
            }
        }
        return out;
    }

    void tilt(float tx, float ty) {
        if (!enabled(getContext()) || (Math.abs(tx - goalX) < 0.003f && Math.abs(ty - goalY) < 0.003f)) return;
        goalX = tx;
        goalY = ty;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int mode = mode(getContext());
        if (mode == 0) return;
        boolean still = store.speedFactor() == 0f;
        long now = SystemClock.uptimeMillis();
        int moves = store.num("reliefMove", 1);
        float sway = still || moves == 0 ? 0f : moves == 2 ? 0.75f
                : (float) Math.sin(Math.PI * Math.min(1f, (now - shownAt) / (float) SWAY));
        // L'inclinaison compte davantage ici que pour les icônes : une dizaine de degrés suffit.
        float gx = clamp(goalX * 1.8f + sway * 0.85f * (float) Math.sin(now / 620.0)),
                gy = clamp(goalY * 1.8f + sway * 0.5f * (float) Math.cos(now / 830.0));
        x = still ? 0f : x + (gx - x) * 0.3f;
        y = still ? 0f : y + (gy - y) * 0.3f;
        float force = store.num("reliefForce", 100) / 100f;
        if (mode >= 2 && photo != null) {
            DepthMap.mesh(depth, NX, NY, getWidth(), getHeight(), x, y, Math.min(limit, 27 * dp * force), verts);
            c.drawBitmapMesh(photo, NX, NY, verts, 0, null, 0, photoPaint);
        }
        if (mode != 2) drawOrbs(c, force, still);
        if (Sheet.typing) return;
        boolean chase = Math.abs(gx - x) > 0.002f || Math.abs(gy - y) > 0.002f;
        if (!still && sway > 0.001f) postInvalidateDelayed(16); // lent : 60 images par seconde suffisent
        else if (!still && chase) postInvalidateOnAnimation();
        else if (mode != 2 && !still) postInvalidateDelayed(33);
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }

    /** Lumières : loin, petites et nettes, presque immobiles ; près, grandes, floues et mobiles. */
    private void drawOrbs(Canvas c, float force, boolean still) {
        boolean pale = HomeGrid.darkText; // fond clair : des lumières plus foncées, sinon elles s'y perdent
        int accent = pale ? Tools.blend(store.accent() | 0xFF000000, 0xFF20306E, 0.45f) : store.accent();
        if (soft == null || gradFor != accent) {
            gradFor = accent;
            int hot = pale ? accent : Tools.blend(accent | 0xFF000000, Color.WHITE, 0.6f);
            soft = new RadialGradient(0, 0, 1f, new int[]{Tools.withAlpha(accent, 120), Tools.withAlpha(accent, 90),
                    Tools.withAlpha(accent, 0)}, new float[]{0f, 0.7f, 1f}, Shader.TileMode.CLAMP);
            crisp = new RadialGradient(0, 0, 1f, new int[]{Tools.withAlpha(hot, 255), Tools.withAlpha(accent, 90),
                    Tools.withAlpha(accent, 0)}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
        }
        float w = getWidth(), h = getHeight(), pad = 60 * dp;
        double t = still ? 0 : SystemClock.uptimeMillis() / 1000.0;
        for (float[] o : orbs) {
            float near = o[2], rad = (2.5f + 30 * near * near) * dp;
            // Elles montent lentement, d'autant plus vite qu'elles sont proches.
            double up = o[1] - t * (0.004 + 0.012 * near);
            float oy = (float) (up - Math.floor(up)) * (h + 2 * pad) - pad;
            float ox = o[0] * w + 14 * dp * (float) Math.sin(t * 0.25 + o[3]);
            ox -= x * (6 + 64 * near) * dp * force;
            oy += y * (6 + 64 * near) * dp * force;
            float tw = 0.6f + 0.4f * (float) Math.sin(t * 0.9 + o[3] * 3);
            RadialGradient g = near > 0.35f ? soft : crisp;
            m.setScale(rad, rad);
            m.postTranslate(ox, oy);
            g.setLocalMatrix(m);
            orb.setShader(g);
            orb.setAlpha((int) (255 * tw * (near > 0.35f ? (pale ? 0.95f - 0.3f * near : 0.55f - 0.25f * near) : pale ? 1f : 0.75f)));
            c.drawCircle(ox, oy, rad, orb);
        }
    }

    // ------------------------------------------------------------ photo

    static final int PICK = 92;

    /** Ouvre la galerie ; la réponse arrive dans onActivityResult (PICK), à passer à picked. */
    static void pick(android.app.Activity a) {
        android.content.Intent i = android.os.Build.VERSION.SDK_INT >= 33
                ? new android.content.Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                : new android.content.Intent(android.content.Intent.ACTION_GET_CONTENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            a.startActivityForResult(i, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            android.widget.Toast.makeText(a, "Aucune galerie trouvée", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    static void picked(android.app.Activity a, int result, android.content.Intent data, Runnable after) {
        if (result != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        android.widget.Toast.makeText(a, "Calcul du relief…", android.widget.Toast.LENGTH_SHORT).show();
        Store st = Store.get(a);
        importPhoto(a, data.getData(), ok -> {
            if (ok && mode(a) < 2) st.setNum("relief", 2);
            android.widget.Toast.makeText(a, ok ? "Photo en 3D prête sur l'accueil" : "Cette image n'a pas pu être lue",
                    android.widget.Toast.LENGTH_SHORT).show();
            if (ok && !a.isDestroyed()) after.run();
        });
    }

    interface Done {
        void onDone(boolean ok);
    }

    /** Copie la photo choisie, recadrée à l'écran ; note aussi si elle est claire, et sa teinte. */
    static void importPhoto(Context c, Uri uri, Done done) {
        Context app = c.getApplicationContext();
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        c.getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
        int w = Math.min(dm.widthPixels, dm.heightPixels), h = Math.max(dm.widthPixels, dm.heightPixels);
        new Thread(() -> {
            boolean ok = false;
            File tmp = new File(app.getFilesDir(), "relief.tmp");
            try {
                Bitmap b = crop(decode(app, uri, w, h), w, h);
                try (FileOutputStream o = new FileOutputStream(tmp)) {
                    ok = b.compress(Bitmap.CompressFormat.JPEG, 93, o);
                }
                ok = ok && tmp.renameTo(file(app));
                if (ok) describe(app, b);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                ok = false;
            }
            tmp.delete();
            boolean result = ok;
            new Handler(Looper.getMainLooper()).post(() -> done.onDone(result));
        }, "relief-import").start();
    }

    static Bitmap decode(Context c, Uri uri, int w, int h) throws IOException {
        if (android.os.Build.VERSION.SDK_INT >= 28) { // remet aussi la photo à l'endroit
            return android.graphics.ImageDecoder.decodeBitmap(
                    android.graphics.ImageDecoder.createSource(c.getContentResolver(), uri), (d, info, s) -> {
                        float iw = info.getSize().getWidth(), ih = info.getSize().getHeight();
                        float k = Math.min(1f, Math.max(w / iw, h / ih));
                        d.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                        d.setTargetSize(Math.max(1, Math.round(iw * k)), Math.max(1, Math.round(ih * k)));
                    });
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        o.inJustDecodeBounds = false;
        o.inSampleSize = 1;
        while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= w) o.inSampleSize *= 2;
        int turn = 0;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            int e = new android.media.ExifInterface(in).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            turn = e == 6 ? 90 : e == 3 ? 180 : e == 8 ? 270 : 0;
        }
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            if (b == null) throw new IOException("image illisible");
            if (turn == 0) return b;
            Matrix r = new Matrix();
            r.setRotate(turn);
            return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), r, true);
        }
    }

    private static Bitmap crop(Bitmap b, int w, int h) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        float k = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
        Matrix m = new Matrix();
        m.setScale(k, k);
        m.postTranslate((w - b.getWidth() * k) / 2f, (h - b.getHeight() * k) / 2f);
        Canvas c = new Canvas(out);
        c.drawColor(Color.BLACK);
        c.drawBitmap(b, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /** Clarté du haut (texte foncé ou clair) et teinte, comme Android le fait pour le fond du téléphone. */
    private static void describe(Context c, Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, 96, 200, true), 24, 50, true);
        float lum = 0, r = 0, g = 0, bl = 0, sum = 0;
        float[] hsv = new float[3];
        for (int y = 0; y < 50; y++) {
            for (int x = 0; x < 24; x++) {
                int p = s.getPixel(x, y);
                if (y < 25) lum += (0.3f * Color.red(p) + 0.59f * Color.green(p) + 0.11f * Color.blue(p)) / 255f / 600f;
                Color.colorToHSV(p, hsv);
                float k = 0.02f + hsv[1] * hsv[2];
                r += Color.red(p) * k;
                g += Color.green(p) * k;
                bl += Color.blue(p) * k;
                sum += k;
            }
        }
        Color.colorToHSV(Color.rgb((int) (r / sum), (int) (g / sum), (int) (bl / sum)), hsv);
        hsv[1] = Math.max(0.35f, Math.min(0.6f, hsv[1]));
        hsv[2] = 1f;
        Store st = Store.get(c);
        st.setFlag("reliefLight", lum > 0.62f);
        st.setNum("reliefTone", Color.HSVToColor(hsv));
    }

    /** Met aussi la photo en fond du téléphone : même image pendant les ouvertures d'applis. */
    static void toSystem(Context c, Done done) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            try (InputStream in = new java.io.FileInputStream(file(app))) {
                android.app.WallpaperManager.getInstance(app).setStream(in, null, true,
                        android.app.WallpaperManager.FLAG_SYSTEM);
                ok = true;
            } catch (IOException | RuntimeException ignored) {
            }
            boolean result = ok;
            new Handler(Looper.getMainLooper()).post(() -> done.onDone(result));
        }, "relief-system").start();
    }
}
