package app.clavier;

import android.content.Context;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Tracés de swipe gardés sur le téléphone, si l'option est activée : mot écrit, premier choix, points. */
final class Traces {
    private static final int MAX = 300;

    private static File f(Context c) { return new File(c.getFilesDir(), "traces.txt"); }

    /** Le T9 et la place de ses touches (coin et écarts, en unités de touche) : sans elles, un tracé ne se relit pas. */
    static String t9(float[][] c) {
        float x = c['g' - 'a'][0], y = c['a' - 'a'][1];
        return String.format(java.util.Locale.ROOT, "t9:%.2f,%.2f,%.2f,%.2f", x, y, c['j' - 'a'][0] - x, c['g' - 'a'][1] - y);
    }

    /** pts : positions en unités de touche. */
    static void ajouter(Context c, String layout, String mot, String premier, float[] pts, int n) {
        StringBuilder s = new StringBuilder(layout).append('\t').append(mot).append('\t').append(premier).append('\t');
        int pas = Math.max(1, n / 60);
        for (int i = 0; i < n; i += pas) point(s, pts, i);
        if ((n - 1) % pas != 0) point(s, pts, n - 1);
        try {
            List<String> l = f(c).exists() ? Files.readAllLines(f(c).toPath(), StandardCharsets.UTF_8) : new java.util.ArrayList<>();
            l.add(s.toString());
            if (l.size() > MAX) l = l.subList(l.size() - MAX, l.size());
            Files.write(f(c).toPath(), l, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    /** Un tracé compact, compté depuis le centre de la première rangée : mot, puis points en centièmes de touche. */
    static String ligne(String mot, float[] pts, int n, float[][] centers) {
        float haut = centers['a' - 'a'][1];
        for (float[] c : centers) if (c[1] < haut) haut = c[1];
        float gauche = 99;
        for (float[] c : centers) if (c[0] < gauche) gauche = c[0];
        float[] q = pts.clone();
        for (int i = 0; i < n; i++) { q[2 * i] += 0.5f - gauche; q[2 * i + 1] += 0.5f - haut; }
        StringBuilder s = new StringBuilder(mot).append('\t').append(n).append('\t');
        int pas = Math.max(1, n / 40);
        for (int i = 0; i < n; i += pas) point(s, q, i);
        if ((n - 1) % pas != 0) point(s, q, n - 1);
        return s.toString();
    }

    private static void point(StringBuilder s, float[] p, int i) {
        s.append(Math.round(p[2 * i] * 100)).append(',').append(Math.round(p[2 * i + 1] * 100)).append(' ');
    }

    static String lire(Context c) {
        try {
            return f(c).exists() ? new String(Files.readAllBytes(f(c).toPath()), StandardCharsets.UTF_8) : "";
        } catch (Exception e) {
            return "";
        }
    }

    static void effacer(Context c) { f(c).delete(); }
}
