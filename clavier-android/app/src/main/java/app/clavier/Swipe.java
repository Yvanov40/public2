package app.clavier;

import java.util.ArrayList;
import java.util.List;

/**
 * Décodage du swipe : compare le tracé du doigt au tracé idéal de chaque mot
 * (centres des touches reliés), en unités de touche, et mélange avec la fréquence.
 * Java pur.
 */
public final class Swipe {

    private float[] vx = new float[0], vy = new float[0];
    static final int N = 40;        // points pour la comparaison des formes
    static final int M = 80;        // points pour vérifier le passage près des lettres

    /** Réglages modifiables depuis l'appli. */
    public double freqW = 0.8;     // poids de la fréquence
    public double shapeW = 5.0;     // poids de la forme
    public double tolerance = 1.2;  // rayon autour des touches (unités de touche)
    public int ctx;                 // ce qu'attend la grammaire (Dico.context)
    public double ctxW = 1.0;       // poids du contexte
    public double cut = 0.12;       // virages coupés par un doigt rapide (unités de touche)
    public double hitW = 1.6;       // poids du passage précis sur chaque lettre

    /**
     * pts : tracé en unités de touche (x, y alternés) ; centers : centres a-z (NaN si absente).
     * Renvoie les meilleurs mots, du plus probable au moins probable.
     */
    public List<Dico.Cand> decode(Dico d, float[] pts, int count, float[][] centers, int max) {
        ArrayList<Dico.Cand> res = new ArrayList<>();
        if (count < 2) return res;
        float[] pm = resample(pts, count, M);
        float[] pn = resample(pts, count, N);
        double plen = length(pts, count);

        double rs = 1.05 * tolerance + 0.1, rc = 0.95 * tolerance;
        boolean[] start = new boolean[26], end = new boolean[26];
        float sx = pm[0], sy = pm[1], ex = pm[2 * M - 2], ey = pm[2 * M - 1];
        for (int c = 0; c < 26; c++) {
            if (Float.isNaN(centers[c][0])) continue;
            start[c] = dist(centers[c][0], centers[c][1], sx, sy) < rs;
            end[c] = dist(centers[c][0], centers[c][1], ex, ey) < rs;
        }
        // file des meilleurs (tri par insertion, petite taille)
        Dico.Cand[] top = new Dico.Cand[max];
        int nt = 0;
        int[] seq = new int[64];
        float[] ideal = new float[2 * N];
        if (vx.length < seq.length) { vx = new float[seq.length]; vy = new float[seq.length]; }

        for (int a = 0; a < 26; a++) {
            if (!start[a]) continue;
            for (int b = 0; b < 26; b++) {
                if (!end[b]) continue;
                int[] bucket = d.buckets[a * 26 + b];
                for (int i : bucket) {
                    Dico.Cand c = score(d, i, pm, pn, plen, centers, rc, seq, ideal);
                    if (c != null) nt = insert(top, nt, c);
                }
            }
        }
        for (int i = d.nMain; i < d.n; i++) {
            if (d.cb[i] >= 2000) continue;
            int k = Dico.bucket(d.norms[i]);
            if (k < 0 || !start[k / 26] || !end[k % 26]) continue;
            Dico.Cand c = score(d, i, pm, pn, plen, centers, rc, seq, ideal);
            if (c != null) nt = insert(top, nt, c);
        }
        for (int i = 0; i < nt; i++) res.add(top[i]);
        return res;
    }

    private Dico.Cand score(Dico d, int i, float[] pm, float[] pn, double plen, float[][] centers, double rc, int[] seq, float[] ideal) {
        String nm = d.norms[i];
        int L = 0;
        int prev = -1;
        for (int k = 0; k < nm.length() && L < seq.length; k++) {
            int c = nm.charAt(k) - 'a';
            if (c < 0 || c >= 26) return null;
            if (c != prev) seq[L++] = c;
            prev = c;
        }
        if (L < 2) return null;
        // longueur du tracé idéal
        double ilen = 0;
        for (int k = 1; k < L; k++) {
            float[] p = centers[seq[k - 1]], q = centers[seq[k]];
            if (Float.isNaN(q[0])) return null;
            ilen += dist(p[0], p[1], q[0], q[1]);
        }
        if (plen < 0.45 * ilen - 0.3 || plen > 2.2 * ilen + 1.2) return null;
        // sommets attendus : un doigt rapide passe à l'intérieur des virages
        for (int k = 0; k < L; k++) {
            float x = centers[seq[k]][0], y = centers[seq[k]][1];
            if (k > 0 && k < L - 1) {
                float[] a = centers[seq[k - 1]], b = centers[seq[k + 1]];
                double da = dist(a[0], a[1], x, y), db = dist(b[0], b[1], x, y);
                double m = Math.min(cut, 0.3 * Math.min(da, db));
                x += m * ((a[0] - x) / da + (b[0] - x) / db);
                y += m * ((a[1] - y) / da + (b[1] - y) / db);
            }
            vx[k] = x;
            vy[k] = y;
        }
        // chaque lettre doit être frôlée, dans l'ordre
        int j = 0;
        double r2 = rc * rc, hit = 0;
        for (int k = 1; k < L - 1; k++) {
            float cx = vx[k], cy = vy[k];
            boolean ok = false;
            for (; j < M; j++) {
                float dx = pm[2 * j] - cx, dy = pm[2 * j + 1] - cy;
                if (dx * dx + dy * dy < r2) { ok = true; break; }
            }
            if (!ok) return null;
            // descendre jusqu'au point le plus proche de la lettre
            double best = 1e9;
            int jb = j;
            for (int q = j; q < M; q++) {
                float dx = pm[2 * q] - cx, dy = pm[2 * q + 1] - cy;
                double dd = dx * dx + dy * dy;
                if (dd < best) { best = dd; jb = q; } else if (dd > best + 0.3) break;
            }
            hit += best;
            j = jb + 1;
            if (j >= M && k < L - 2) return null;
        }
        if (L > 2) hit /= (L - 2);
        // forme : distance moyenne point à point
        idealPath(vx, vy, L, ideal);
        double sum = 0;
        for (int k = 0; k < N; k++) {
            sum += dist(pn[2 * k], pn[2 * k + 1], ideal[2 * k], ideal[2 * k + 1]);
        }
        double loc = sum / N;
        double cost = shapeW * loc * loc + hitW * hit + freqW * d.cost(i) / 100.0 - ctxW * d.bonus(i, ctx) + d.crude(i);
        return new Dico.Cand(d.words[i], i, cost, 4);
    }

    private static int insert(Dico.Cand[] top, int nt, Dico.Cand c) {
        // même mot sous deux formes (accents) : garder le meilleur
        int max = top.length;
        if (nt == max && c.cost >= top[nt - 1].cost) return nt;
        int p = nt < max ? nt : max - 1;
        while (p > 0 && top[p - 1].cost > c.cost) {
            if (p < max) top[p] = top[p - 1];
            p--;
        }
        top[p] = c;
        return Math.min(max, nt + 1);
    }

    static void idealPath(float[] vx, float[] vy, int L, float[] out) {
        float[] tmp = new float[2 * L];
        for (int k = 0; k < L; k++) {
            tmp[2 * k] = vx[k];
            tmp[2 * k + 1] = vy[k];
        }
        float[] r = resample(tmp, L, N);
        System.arraycopy(r, 0, out, 0, 2 * N);
    }

    static double length(float[] p, int count) {
        double s = 0;
        for (int i = 1; i < count; i++) s += dist(p[2 * i - 2], p[2 * i - 1], p[2 * i], p[2 * i + 1]);
        return s;
    }

    /** Ré-échantillonne un tracé en n points régulièrement espacés. */
    static float[] resample(float[] p, int count, int n) {
        float[] out = new float[2 * n];
        double total = length(p, count);
        if (total < 1e-6) {
            for (int i = 0; i < n; i++) { out[2 * i] = p[0]; out[2 * i + 1] = p[1]; }
            return out;
        }
        double step = total / (n - 1);
        out[0] = p[0];
        out[1] = p[1];
        int o = 1;
        double acc = 0;
        float px = p[0], py = p[1];
        int i = 1;
        while (i < count && o < n) {
            float qx = p[2 * i], qy = p[2 * i + 1];
            double seg = dist(px, py, qx, qy);
            if (acc + seg >= step && seg > 0) {
                double t = (step - acc) / seg;
                px = (float) (px + t * (qx - px));
                py = (float) (py + t * (qy - py));
                out[2 * o] = px;
                out[2 * o + 1] = py;
                o++;
                acc = 0;
            } else {
                acc += seg;
                px = qx;
                py = qy;
                i++;
            }
        }
        while (o < n) {
            out[2 * o] = p[2 * count - 2];
            out[2 * o + 1] = p[2 * count - 1];
            o++;
        }
        return out;
    }

    static double dist(float ax, float ay, float bx, float by) {
        float dx = ax - bx, dy = ay - by;
        return Math.sqrt(dx * dx + dy * dy);
    }
}
