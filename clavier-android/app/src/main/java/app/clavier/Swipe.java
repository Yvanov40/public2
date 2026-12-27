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
    public double freqW = 1.0;     // poids de la fréquence
    public double shapeW = 5.0;     // poids de la forme
    public double tolerance = 1.2;  // rayon autour des touches (unités de touche)
    public int ctx;                 // ce qu'attend la grammaire (Dico.context)
    public double ctxW = 1.0;       // poids du contexte
    public double cut = 0.12;       // virages coupés par un doigt rapide (unités de touche)
    /** Largeur et hauteur comptées différemment : un doigt pressé se trompe de colonne bien plus que de rangée. */
    public double poidsX = 0.8, poidsY = 1.25;
    /** Début du nom sous lequel le geste est gardé (change quand le calcul change). */
    static final String MEMOIRE = "v19";
    /** Lettres « parfaites » supposées au départ : plus il y en a, plus l'apprentissage est lent. */
    public double prudence = 100;
    /** La fin du geste est moins précise que son début. */
    public double finLarge = 1.3;
    // ce que fait le doigt : position = milieu + b + a × (visée - milieu) ; a < 1 : il ne va pas jusqu'aux bords
    double ax = 1, ay = 1, bx, by;
    /** Mémoire du geste, pour chaque axe : poids, visée, position, visée², visée × position (autour du milieu). */
    private final double[] memoire = new double[10];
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
        int voulu = max;
        if (regard != null) max = Math.max(max, LARGE);
        // geste ramené à ce qu'il visait, puis mesuré : la rangée est plus sûre que la colonne
        float mx = milieu(centers, 0), my = milieu(centers, 1);
        float[] q = new float[2 * count];
        for (int i = 0; i < count; i++) {
            q[2 * i] = (float) (((pts[2 * i] - mx - bx) / ax + mx) * poidsX);
            q[2 * i + 1] = (float) (((pts[2 * i + 1] - my - by) / ay + my) * poidsY);
        }
        pts = q;
        float[][] cc = new float[26][2];
        for (int c = 0; c < 26; c++) { cc[c][0] = (float) (centers[c][0] * poidsX); cc[c][1] = (float) (centers[c][1] * poidsY); }
        centers = cc;
        float[] pm = resample(pts, count, M);
        float[] pn = resample(pts, count, N);
        double plen = length(pts, count);

        double rs = 1.05 * tolerance + 0.1, rc = 0.95 * tolerance;
        boolean[] start = new boolean[26], end = new boolean[26];
        float sx = pm[0], sy = pm[1], ex = pm[2 * M - 2], ey = pm[2 * M - 1];
        for (int c = 0; c < 26; c++) {
            if (Float.isNaN(centers[c][0])) continue;
            start[c] = dist(centers[c][0], centers[c][1], sx, sy) < rs;
            end[c] = dist(centers[c][0], centers[c][1], ex, ey) < rs * finLarge;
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
        if (curieux != null || regard != null) for (int i = 0; i < nt; i++) {
            double[] f = new double[TRAITS];
            traits(d, top[i].idx, pm, pn, plen, centers, ideal, f);
            if (curieux != null) curieux.voir(top[i], f);
            if (regard != null) {
                double b = ctxW * d.bonus(top[i].idx, ctx); // la grammaire reste entière
                top[i].cost = (1 - part) * (top[i].cost + b) + part * force * regard.cout(f, f[19] > 0) - b;
            }
        }
        if (regard != null) java.util.Arrays.sort(top, 0, nt, (x, y) -> Double.compare(x.cost, y.cost));
        nt = Math.min(nt, voulu);
        for (int i = 0; i < nt; i++) res.add(top[i]);
        return res;
    }

    // ---------------------------------------------------------------- second regard

    /** Nombre de mesures prises pour chaque mot du second regard. */
    static final int TRAITS = 20;
    private final double[][] al = new double[64][M];
    private final int[][] ou = new int[64][M];
    private final int[] suite = new int[64];

    /**
     * Mesures fines d'un mot face au tracé (déjà ramené à ce qu'il visait et mis à l'échelle) :
     * forme, passage sur chaque lettre, début, fin, longueur, virages sans lettre…
     */
    void traits(Dico d, int i, float[] pm, float[] pn, double plen, float[][] centers, float[] ideal, double[] f) {
        java.util.Arrays.fill(f, 0);
        String nm = d.norms[i];
        int L = 0, prev = -1;
        for (int k = 0; k < nm.length() && L < suite.length; k++) {
            int c = nm.charAt(k) - 'a';
            if (prev < 0 || centers[c][0] != centers[prev][0] || centers[c][1] != centers[prev][1]) suite[L++] = c;
            prev = c;
        }
        double ilen = 0;
        for (int k = 0; k < L; k++) {
            float x = centers[suite[k]][0], y = centers[suite[k]][1];
            if (k > 0) ilen += dist(centers[suite[k - 1]][0], centers[suite[k - 1]][1], x, y);
            if (k > 0 && k < L - 1) {
                float[] a = centers[suite[k - 1]], b = centers[suite[k + 1]];
                double da = dist(a[0], a[1], x, y), db = dist(b[0], b[1], x, y), m = Math.min(cut, 0.3 * Math.min(da, db));
                x += m * ((a[0] - x) / da + (b[0] - x) / db);
                y += m * ((a[1] - y) / da + (b[1] - y) / db);
            }
            vx[k] = x;
            vy[k] = y;
        }
        idealPath(vx, vy, L, ideal);
        double loc = 0, mx = 0, my = 0;
        for (int k = 0; k < N; k++) {
            mx += pn[2 * k] - ideal[2 * k];
            my += pn[2 * k + 1] - ideal[2 * k + 1];
            loc += dist(pn[2 * k], pn[2 * k + 1], ideal[2 * k], ideal[2 * k + 1]);
        }
        loc /= N;
        mx /= N;
        my /= N;
        double off = mx * mx + my * my;
        f[0] = loc * loc;
        f[1] = souple(pn, ideal, 0, 0);
        float dr = (float) Math.min(1, 0.5 / Math.max(1e-6, Math.sqrt(off))) * 0.5f;
        f[2] = souple(pn, ideal, (float) mx * dr, (float) my * dr);
        f[3] = Math.min(1, off);
        // chaque lettre prend un point du tracé, dans l'ordre
        for (int k = 0; k < L; k++) {
            double best = 1e9;
            int b = 0;
            for (int j = 0; j < M; j++) {
                if (k > 0 && j > 0 && al[k - 1][j - 1] < best) { best = al[k - 1][j - 1]; b = j - 1; }
                float x = pm[2 * j] - vx[k], y = pm[2 * j + 1] - vy[k];
                double e = x * x + y * y;
                al[k][j] = k == 0 ? (j == 0 ? e : 1e9) : best + e;
                ou[k][j] = b;
            }
        }
        double pire = 0, reste = 0, creux = 0, tour = 0;
        for (int k = L - 1, j = M - 1; k >= 0; k--) {
            float x = pm[2 * j] - vx[k], y = pm[2 * j + 1] - vy[k];
            double e = x * x + y * y;
            if (k == L - 1) { f[5] = e; f[18] = x * x; }
            else if (k == 0) f[4] = e;
            else { f[6] += e; pire = Math.max(pire, e); }
            if (k > 0) {
                // entre deux lettres, le doigt va droit : ce qui s'en écarte est un virage inexpliqué
                int o = ou[k][j];
                double ux = pm[2 * j] - pm[2 * o], uy = pm[2 * j + 1] - pm[2 * o + 1], n2 = ux * ux + uy * uy, max = 0;
                for (int q = o + 1; q < j; q++) {
                    double wx = pm[2 * q] - pm[2 * o], wy = pm[2 * q + 1] - pm[2 * o + 1], t = n2 < 1e-9 ? 0 : Math.max(0, Math.min(1, (wx * ux + wy * uy) / n2));
                    double h = (wx - t * ux) * (wx - t * ux) + (wy - t * uy) * (wy - t * uy);
                    reste += h;
                    max = Math.max(max, h);
                }
                creux = Math.max(creux, max);
                tour += max;
                j = o;
            }
        }
        f[7] = pire;
        f[8] = reste / M;
        f[9] = creux;
        f[10] = tour;
        double lr = Math.log((plen + 0.3) / (ilen + 0.3));
        f[11] = lr;
        f[12] = lr * lr;
        f[13] = L;
        f[14] = plen;
        f[15] = d.cost(i) / 100.0;
        f[16] = Math.max(0, d.cost(i) / 100.0 - 5);
        f[17] = d.crude(i);
        f[19] = centers['a' - 'a'][0] == centers['b' - 'a'][0] ? 1 : 0; // T9 : a et b sur la même touche
    }

    /** Poids appris ; sans eux, le premier regard suffit. Suppose que la phrase est pesée ensuite par Langue. */
    public Regard regard;
    /** Part du second regard dans la note, et son échelle. */
    public double part = 0.3, force = 1;
    /** Mots examinés de près. */
    static int LARGE = 60;

    /** Pour l'apprentissage des poids : reçoit chaque candidat du second regard. */
    interface Curieux { void voir(Dico.Cand c, double[] traits); }
    Curieux curieux;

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

    private static float milieu(float[][] c, int axe) {
        float a = 1e9f, b = -1e9f;
        for (float[] x : c) if (!Float.isNaN(x[axe])) { a = Math.min(a, x[axe]); b = Math.max(b, x[axe]); }
        return (a + b) / 2;
    }

    /**
     * Un mot gardé apprend où va vraiment le doigt pour chaque lettre visée.
     * Renvoie faux si le tracé ne ressemble pas au mot (rien n'est appris).
     */
    public boolean apprendre(String word, float[] pts, int count, float[][] centers) {
        return aligner(word, pts, count, centers, true) <= 0.8;
    }

    /** À quel point le tracé s'éloigne du mot (0 : parfait, plus de 0,8 : ce n'est pas lui). */
    public double ecart(String word, float[] pts, int count, float[][] centers) { return aligner(word, pts, count, centers, false); }

    private double aligner(String word, float[] pts, int count, float[][] centers, boolean garder) {
        String nm = Dico.norm(word);
        int[] l = new int[nm.length()];
        int L = 0;
        for (char ch : nm.toCharArray()) {
            int c = ch - 'a';
            if (c < 0 || c > 25 || Float.isNaN(centers[c][0])) return 99;
            if (L == 0 || centers[c][0] != centers[l[L - 1]][0] || centers[c][1] != centers[l[L - 1]][1]) l[L++] = c;
        }
        if (L < 2 || count < 3) return 99;
        float mx = milieu(centers, 0), my = milieu(centers, 1);
        float[] p = resample(pts, count, M);
        // chaque lettre prend un point du tracé, dans l'ordre ; la première et la dernière en tiennent les bouts
        double[][] d = new double[L][M];
        int[][] de = new int[L][M];
        for (int k = 0; k < L; k++) {
            double best = 1e9;
            int b = 0;
            for (int j = 0; j < M; j++) {
                if (k > 0 && j > 0 && d[k - 1][j - 1] < best) { best = d[k - 1][j - 1]; b = j - 1; }
                double x = p[2 * j] - (mx + bx + ax * (centers[l[k]][0] - mx)), y = p[2 * j + 1] - (my + by + ay * (centers[l[k]][1] - my));
                double e = 0.65 * x * x + 1.5 * y * y;
                d[k][j] = k == 0 ? (j == 0 ? e : 1e9) : best + e;
                de[k][j] = b;
            }
        }
        double ecart = d[L - 1][M - 1] / L;
        if (!garder || ecart > 0.8) return ecart;
        for (int k = L - 1, j = M - 1; k >= 0; k--) {
            noter(0, centers[l[k]][0] - mx, p[2 * j] - mx);
            noter(5, centers[l[k]][1] - my, p[2 * j + 1] - my);
            j = de[k][j];
        }
        regler();
        return ecart;
    }

    private void noter(int o, double vise, double fait) {
        for (int i = 0; i < 5; i++) memoire[o + i] *= 0.997; // les gestes récents comptent plus
        memoire[o]++;
        memoire[o + 1] += vise;
        memoire[o + 2] += fait;
        memoire[o + 3] += vise * vise;
        memoire[o + 4] += vise * fait;
    }

    private void regler() {
        for (int o = 0; o < 10; o += 5) {
            // au départ, on suppose un geste parfait (vaut une trentaine de lettres)
            double w0 = prudence, n = memoire[o] + w0, var = o == 0 ? 8 : 0.7;
            double x = memoire[o + 1] / n, y = memoire[o + 2] / n;
            double xx = (memoire[o + 3] + w0 * var) / n - x * x, xy = (memoire[o + 4] + w0 * var) / n - x * y;
            double a = Math.max(0.75, Math.min(1.12, xy / xx)), b = Math.max(-0.7, Math.min(0.7, y - a * x));
            if (o == 0) { ax = a; bx = b; } else { ay = a; by = b; }
        }
    }

    public void oublier() { java.util.Arrays.fill(memoire, 0); regler(); }

    /** Mémoire du geste en texte, pour la garder. */
    public String geste() {
        StringBuilder s = new StringBuilder();
        for (double v : memoire) s.append((float) v).append(' ');
        return s.toString().trim();
    }

    public void geste(String s) {
        java.util.Arrays.fill(memoire, 0);
        String[] v = s == null ? new String[0] : s.split(" ");
        try {
            if (v.length == 10) for (int i = 0; i < 10; i++) memoire[i] = Double.parseDouble(v[i]);
        } catch (NumberFormatException e) {
            java.util.Arrays.fill(memoire, 0);
        }
        regler();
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
