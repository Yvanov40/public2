package app.clavier;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Coller une image : l'image copiée est recopiée ici, puis donnée à l'appli qui reçoit le texte.
 * Rien n'est lisible sans l'autorisation accordée au moment du collage.
 */
public final class Images extends ContentProvider {

    private static final long MAX = 40L << 20;
    private static final int GARDEES = 5;

    /** L'image du presse-papiers et son type, ou null. */
    static final class Copie {
        final Uri uri; final String type;
        Copie(Uri u, String t) { uri = u; type = t; }
    }

    static Copie copiee(Context c) {
        try {
            ClipData d = c.getSystemService(ClipboardManager.class).getPrimaryClip();
            if (d == null) return null;
            for (int i = 0; i < d.getItemCount(); i++) {
                Uri u = d.getItemAt(i).getUri();
                if (u == null || !"content".equals(u.getScheme())) continue;
                String t = c.getContentResolver().getType(u);
                if (t == null || !t.startsWith("image/") || t.contains("*")) {
                    t = null;
                    ClipDescription e = d.getDescription();
                    for (int k = 0; k < e.getMimeTypeCount(); k++) if (e.getMimeType(k).startsWith("image/")) t = e.getMimeType(k).contains("*") ? "image/png" : e.getMimeType(k);
                }
                if (t != null) return new Copie(u, t);
            }
        } catch (RuntimeException e) {
            // presse-papiers illisible
        }
        return null;
    }

    /** Le type sous lequel donner l'image à cette appli, ou null si elle n'en veut pas. */
    static String accepte(String type, String[] veut) {
        if (veut == null) return null;
        for (String t : new String[]{type, "image/png", "image/jpeg"})
            for (String v : veut) if (v != null && ClipDescription.compareMimeTypes(t, v)) return t;
        return null;
    }

    /** Prépare une copie de l'image dans le type voulu (hors du fil principal). */
    static Uri preparer(Context c, Copie src, String type) throws IOException {
        File d = new File(c.getCacheDir(), "images");
        menage(d);
        File f = copier(c, src, d);
        if (!type.equals(src.type)) {
            File g = new File(d, f.getName().substring(0, f.getName().lastIndexOf('.') + 1) + extension(type));
            try {
                if (!f.equals(g) && !f.renameTo(g)) throw new IOException("stockage plein");
                convertir(g, type);
            } catch (IOException | RuntimeException e) {
                f.delete();
                g.delete();
                throw e instanceof IOException ? (IOException) e : new IOException("format non reconnu");
            }
            f = g;
        }
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".images").appendPath(f.getName()).build();
    }

    private static String extension(String type) {
        String e = type.substring(6).replaceAll("[^a-z0-9]", "");
        return e.isEmpty() ? "png" : e;
    }

    /** Recopie l'image telle quelle dans ce dossier. */
    static File copier(Context c, Copie src, File d) throws IOException {
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("stockage plein");
        long t = System.currentTimeMillis();
        File f;
        do f = new File(d, "image-" + t++ + "." + extension(src.type)); while (f.exists());
        try (InputStream in = c.getContentResolver().openInputStream(src.uri); OutputStream out = new FileOutputStream(f)) {
            if (in == null) throw new IOException("image introuvable");
            byte[] b = new byte[32768];
            long total = 0;
            for (int n; (n = in.read(b)) > 0; ) {
                if ((total += n) > MAX) throw new IOException("image trop lourde");
                out.write(b, 0, n);
            }
            if (total == 0) throw new IOException("image vide");
        } catch (IOException | RuntimeException e) {
            f.delete();
            throw e instanceof IOException ? (IOException) e : new IOException("image protégée");
        }
        return f;
    }

    private static void convertir(File f, String type) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while ((long) o.outWidth * o.outHeight / ((long) o.inSampleSize * o.inSampleSize) > 16_000_000L) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) throw new IOException("format non reconnu");
        try (OutputStream out = new FileOutputStream(f)) {
            b.compress(type.equals("image/png") ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 92, out);
        }
        b.recycle();
    }

    private static void menage(File d) {
        File[] l = d.listFiles();
        if (l == null || l.length < GARDEES) return;
        java.util.Arrays.sort(l, (a, b) -> b.getName().compareTo(a.getName()));
        for (int i = GARDEES - 1; i < l.length; i++) l[i].delete();
    }

    // ---------------------------------------------------------------- lecture par l'appli qui reçoit

    private File fichier(Uri u) throws FileNotFoundException {
        String n = u.getLastPathSegment();
        if (n == null || u.getPathSegments().size() != 1 || !n.matches("image-\\d+\\.[a-z0-9]+") || getContext() == null) throw new FileNotFoundException();
        File f = new File(new File(getContext().getCacheDir(), "images"), n);
        if (!f.isFile()) throw new FileNotFoundException();
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("lecture seule");
        return ParcelFileDescriptor.open(fichier(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri u) {
        String n = u.getLastPathSegment();
        return n == null || n.indexOf('.') < 0 ? null : "image/" + n.substring(n.lastIndexOf('.') + 1);
    }

    @Override
    public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        try {
            File f = fichier(u);
            String[] col = p == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : p;
            MatrixCursor c = new MatrixCursor(col);
            Object[] v = new Object[col.length];
            for (int i = 0; i < col.length; i++) v[i] = OpenableColumns.DISPLAY_NAME.equals(col[i]) ? f.getName() : OpenableColumns.SIZE.equals(col[i]) ? (Object) f.length() : null;
            c.addRow(v);
            return c;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
