package app.clavier;

/** Le son découpé en images de 10 ms, 80 bandes chacune, comme l'attend le modèle de dictée. Java pur. */
final class Spectre {

    static final int BANDES = 80;
    private static final int PAS = 160, FENETRE = 400, N = 512;

    private final float[] poids = new float[FENETRE];
    private final int[] premier = new int[BANDES];
    private final float[][] filtre = new float[BANDES][];
    private static final float[] cos = new float[N / 2], sin = new float[N / 2];
    static { for (int i = 0; i < N / 2; i++) { cos[i] = (float) Math.cos(2 * Math.PI * i / N); sin[i] = (float) -Math.sin(2 * Math.PI * i / N); } }
    private final float[] re = new float[N], im = new float[N];

    private float[] son = new float[16000];
    private int n;          // échantillons gardés
    private long base;      // position du premier échantillon gardé
    private long image;     // prochaine image à calculer

    Spectre() {
        for (int i = 0; i < FENETRE; i++) poids[i] = (float) Math.pow(0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FENETRE - 1)), 0.85);
        double bas = mel(20), haut = mel(8000 - 400), d = (haut - bas) / (BANDES + 1);
        for (int b = 0; b < BANDES; b++) {
            double g = bas + b * d, m = g + d, r = m + d;
            int de = -1, a = -1;
            float[] f = new float[N / 2];
            for (int i = 0; i < N / 2; i++) {
                double x = mel(i * 16000.0 / N);
                if (x <= g || x >= r) continue;
                if (de < 0) de = i;
                a = i;
                f[i - de] = (float) (x <= m ? (x - g) / d : (r - x) / d);
            }
            premier[b] = Math.max(0, de);
            filtre[b] = de < 0 ? new float[0] : java.util.Arrays.copyOf(f, a - de + 1);
        }
    }

    private static double mel(double f) { return 1127 * Math.log(1 + f / 700); }

    void ajouter(float[] x, int len) {
        // on jette ce qui ne servira plus
        long utile = Math.max(0, debut(image) - 1);
        int jete = (int) Math.min(n, Math.max(0, utile - base - FENETRE));
        if (jete > 8000) {
            System.arraycopy(son, jete, son, 0, n - jete);
            n -= jete;
            base += jete;
        }
        if (n + len > son.length) son = java.util.Arrays.copyOf(son, Math.max(son.length * 2, n + len));
        System.arraycopy(x, 0, son, n, len);
        n += len;
    }

    private static long debut(long image) { return image * PAS + PAS / 2 - FENETRE / 2; }

    /** L'image suivante, ou null s'il manque du son. */
    float[] suivante() {
        long d = debut(image);
        if (d + FENETRE > base + n) return null;
        double moy = 0;
        for (int i = 0; i < FENETRE; i++) {
            long p = d + i;
            if (p < 0) p = -p - 1;
            re[i] = son[(int) (p - base)];
            moy += re[i];
        }
        moy /= FENETRE;
        for (int i = 0; i < FENETRE; i++) re[i] -= (float) moy;
        for (int i = FENETRE - 1; i > 0; i--) re[i] = (re[i] - 0.97f * re[i - 1]) * poids[i];
        re[0] = re[0] * 0.03f * poids[0];
        java.util.Arrays.fill(re, FENETRE, N, 0);
        java.util.Arrays.fill(im, 0);
        fourier(re, im);
        float[] r = new float[BANDES];
        for (int b = 0; b < BANDES; b++) {
            float e = 0;
            for (int k = 0; k < filtre[b].length; k++) {
                int i = premier[b] + k;
                e += filtre[b][k] * (re[i] * re[i] + im[i] * im[i]);
            }
            r[b] = (float) Math.log(Math.max(e, 1.1920929e-7f));
        }
        image++;
        return r;
    }

    /** Transformée de Fourier sur place, 512 points. */
    static void fourier(float[] re, float[] im) {
        for (int i = 1, j = 0; i < N; i++) {
            int bit = N >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { float t = re[i]; re[i] = re[j]; re[j] = t; }
        }
        for (int len = 2; len <= N; len <<= 1) {
            int m = len / 2, saut = N / len;
            for (int i = 0; i < N; i += len) for (int k = 0; k < m; k++) {
                float c = cos[k * saut], s = sin[k * saut];
                int a = i + k, b = a + m;
                float xr = re[b] * c - im[b] * s, xi = re[b] * s + im[b] * c;
                re[b] = re[a] - xr;
                im[b] = im[a] - xi;
                re[a] += xr;
                im[a] += xi;
            }
        }
    }
}
