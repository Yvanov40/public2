package app.clavier;

import java.util.Locale;

/**
 * Où tombent vraiment les doigts par rapport au centre des touches visées, à gauche et à droite du clavier.
 * Sert à décaler les zones de touche, qui ne se voient pas. En unités de touche. Java pur.
 */
final class Doigt {

    static final float MAX = 0.3f;
    private final double[] dx = new double[2], dy = new double[2];
    private final int[] n = new int[2];

    private static double part(double x, double milieu) { return Math.max(0, Math.min(1, (x - milieu) / 4 + 0.5)); } // 0 : côté gauche, 1 : côté droit

    private double lire(double[] v, double x, double milieu) {
        double t = part(x, milieu), g = v[0] * Math.min(1, n[0] / 120.0), d = v[1] * Math.min(1, n[1] / 120.0);
        return Math.max(-MAX, Math.min(MAX, g + t * (d - g)));
    }

    float x(double x, double milieu) { return (float) lire(dx, x, milieu); }
    float y(double x, double milieu) { return (float) lire(dy, x, milieu); }

    /** Le doigt est tombé en (px, py) pour une touche centrée en (cx, cy). */
    void apprendre(double px, double py, double cx, double cy, double milieu) {
        double ex = px - cx, ey = py - cy;
        if (Math.abs(ex) > 0.9 || Math.abs(ey) > 0.9) return; // faute de frappe, pas une habitude
        int k = cx < milieu ? 0 : 1;
        n[k] = Math.min(100000, n[k] + 1);
        double p = Math.max(0.006, 1.0 / n[k]);
        dx[k] += p * (ex - dx[k]);
        dy[k] += p * (ey - dy[k]);
    }

    String ecrire() { return String.format(Locale.ROOT, "%.4f %.4f %d %.4f %.4f %d", dx[0], dy[0], n[0], dx[1], dy[1], n[1]); }

    static Doigt lire(String s) {
        Doigt d = new Doigt();
        String[] v = s == null ? new String[0] : s.split(" ");
        if (v.length == 6) try {
            for (int k = 0; k < 2; k++) { d.dx[k] = Double.parseDouble(v[3 * k]); d.dy[k] = Double.parseDouble(v[3 * k + 1]); d.n[k] = Integer.parseInt(v[3 * k + 2]); }
        } catch (NumberFormatException e) { return new Doigt(); }
        return d;
    }
}
