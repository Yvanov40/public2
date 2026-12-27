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
    public float ampleur = 1;       // un doigt pressé ne va pas au bout : 0,85 = gestes 15 % plus petits, appris aussi
    public float biasX, biasY;      // décalage habituel du doigt (unités de touche), appris à l'usage
    public double drift = 0.5;      // part pardonnée d'un décalage de tout le tracé
    public double rareW = 0.5;      // méfiance envers les mots très rares
    public double souple = 0.7;       // part de la comparaison souple (0 à 1)
    public double soupleK = 2.4;    // échelle de la comparaison souple
    public double hitW = 1.0;       // poids du passage précis sur chaque lettre

    /**
     * pts : tracé en unités de touche (x, y alternés) ; centers : centres a-z (NaN si absente).
     * Renvoie les meilleurs mots, du plus probable au moins probable.
     */
    public List<Dico.Cand> decode(Dico d, float[] pts, int count, float[][] centers, int max) {
        ArrayList<Dico.Cand> res = new ArrayList<>();
        if (count < 2) return res;
        if (biasX != 0 || biasY != 0 || ampleur != 1) {
            float[] q = new float[2 * count];
            float gx = 0, gy = 0, k = 1 / ampleur;
            float[] g = resample(pts, count, N); // milieu du geste, indépendant de la vitesse
            for (int i = 0; i < N; i++) { gx += g[2 * i] / N; gy += g[2 * i + 1] / N; }
            for (int i = 0; i < count; i++) { q[2 * i] = gx + (pts[2 * i] - gx) * k - biasX; q[2 * i + 1] = gy + (pts[2 * i + 1] - gy) * k - biasY; }
            pts = q;
        }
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

    private final double[] la = new double[N + 1], lb = new double[N + 1];

    /**
     * Écart entre deux tracés quand on laisse l'un avancer plus vite que l'autre par endroits :
     * un virage coupé ou une boucle ne décale plus toute la suite du mot.
     */
    private double souple(float[] p, float[] q, float dx, float dy) {
        final int B = 5;
        double[] a = la, b = lb;
        java.util.Arrays.fill(a, 1e9);
        a[0] = 0;
        for (int i = 1; i <= N; i++) {
            java.util.Arrays.fill(b, 1e9);
            for (int j = Math.max(1, i - B); j <= Math.min(N, i + B); j++) {
                float x = p[2 * i - 2] - dx - q[2 * j - 2], y = p[2 * i - 1] - dy - q[2 * j - 1];
                b[j] = x * x + y * y + Math.min(a[j - 1], Math.min(a[j], b[j - 1]) + 0.004);
            }
            double[] t = a; a = b; b = t;
        }
        return a[N] / N;
    }

    private Dico.Cand score(Dico d, int i, float[] pm, float[] pn, double plen, float[][] centers, double rc, int[] seq, float[] ideal) {
        String nm = d.norms[i];
        int L = 0;
        int prev = -1;
        for (int k = 0; k < nm.length() && L < seq.length; k++) {
            int c = nm.charAt(k) - 'a';
            if (c < 0 || c >= 26) return null;
            // deux lettres de suite sur la même touche (T9, ou lettre double) : un seul passage
            if (prev < 0 || centers[c][0] != centers[prev][0] || centers[c][1] != centers[prev][1]) seq[L++] = c;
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
        double sum = 0, mx = 0, my = 0;
        for (int k = 0; k < N; k++) {
            mx += pn[2 * k] - ideal[2 * k];
            my += pn[2 * k + 1] - ideal[2 * k + 1];
            sum += dist(pn[2 * k], pn[2 * k + 1], ideal[2 * k], ideal[2 * k + 1]);
        }
        double loc = sum / N;
        mx /= N;
        my /= N;
        double off = Math.min(mx * mx + my * my, 0.25), rare = Math.max(0, d.cost(i) / 100.0 - 5);
        double forme = Math.max(0, loc * loc - drift * off);
        if (souple > 0) {
            float k = (float) (Math.sqrt(off) > 1e-6 ? (1 - Math.sqrt(1 - drift)) * Math.min(1, 0.5 / Math.hypot(mx, my)) : 0);
            forme = (1 - souple) * forme + souple * soupleK * souple(pn, ideal, (float) mx * k, (float) my * k);
        }
        double cost = shapeW * forme + hitW * Math.max(0, hit - (L > 2 ? drift * off : 0)) + rareW * rare + hitW * hit + freqW * d.cost(i) / 100.0 - ctxW * d.bonus(i, ctx) + d.crude(i);
        return new Dico.Cand(d.words[i], i, cost, 4);
    }

    /** Décalage moyen du doigt par rapport au mot écrit, décalage déjà connu compris ; null si le tracé ne ressemble pas au mot. */
    public float[] offset(String word, float[] pts, int count, float[][] centers) {
        String nm = Dico.norm(word);
        float[] v = new float[2 * nm.length()];
        int L = 0;
        char prev = 0;
        for (char c : nm.toCharArray()) {
            if (c < 'a' || c > 'z' || Float.isNaN(centers[c - 'a'][0])) return null;
            if (prev == 0 || centers[c - 'a'][0] != centers[prev - 'a'][0] || centers[c - 'a'][1] != centers[prev - 'a'][1]) { v[2 * L] = centers[c - 'a'][0]; v[2 * L + 1] = centers[c - 'a'][1]; L++; }
            prev = c;
        }
        if (L < 3 || count < 3) return null;
        float[] a = resample(pts, count, N), b = resample(v, L, N);
        double mx = 0, my = 0, reste = 0;
        for (int k = 0; k < N; k++) { mx += a[2 * k] - b[2 * k]; my += a[2 * k + 1] - b[2 * k + 1]; }
        mx /= N;
        my /= N;
        for (int k = 0; k < N; k++) reste += Math.hypot(a[2 * k] - b[2 * k] - mx, a[2 * k + 1] - b[2 * k + 1] - my);
        if (reste / N > 0.45 || Math.hypot(mx, my) > 1) return null;
        // ampleur : le geste comparé au mot, chacun autour de son milieu
        double bx = 0, by = 0, ab = 0, bb = 0;
        for (int k = 0; k < N; k++) { bx += b[2 * k] / N; by += b[2 * k + 1] / N; }
        for (int k = 0; k < N; k++) {
            double x = b[2 * k] - bx, y = b[2 * k + 1] - by;
            ab += x * (a[2 * k] - mx - bx) + y * (a[2 * k + 1] - my - by);
            bb += x * x + y * y;
        }
        // un mot très court ne dit rien de l'ampleur
        return new float[]{(float) mx, (float) my, bb / N < 1 ? Float.NaN : (float) (ab / bb)};
    }

    static float borne(float a) { return Math.max(0.75f, Math.min(1.1f, a)); }

    /** Un mot gardé affine le réglage : un doigt qui vise toujours trop à droite finit compensé. */
    public void adapt(float[] o) {
        if (o == null) return;
        if (!Float.isNaN(o[2])) ampleur = borne(ampleur + 0.06f * (o[2] + 0.03f - ampleur));
        biasX = Math.max(-0.5f, Math.min(0.5f, biasX + 0.08f * (o[0] - biasX)));
        biasY = Math.max(-0.5f, Math.min(0.5f, biasY + 0.08f * (o[1] - biasY)));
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
