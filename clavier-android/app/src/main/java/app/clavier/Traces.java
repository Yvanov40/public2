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
