package app.clavier;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

/**
 * Second regard sur les mots glissés : pèse les mesures du tracé (Swipe.traits) avec des poids appris
 * sur des dizaines de milliers de gestes. Un petit réseau pour le clavier complet, un pour le T9. Java pur.
 */
public final class Regard {

    private static final int[] RACINES = {0, 1, 3, 4, 5, 6, 7, 8, 9, 10};
    static final int ENTREES = 33;

    private static final class Reseau {
        float[] moyenne, ecart, direct, seuil, sortie;
        float[][] poids; // [neurone][entrée]
    }

    private final Reseau[] r = new Reseau[2];

    public Regard(InputStream in) throws IOException {
        try (BufferedReader b = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            for (int k = 0; k < 2; k++) {
                Reseau n = r[k] = new Reseau();
                n.moyenne = ligne(b);
                n.ecart = ligne(b);
                n.direct = ligne(b);
                n.seuil = ligne(b);
                n.sortie = ligne(b);
                n.poids = new float[n.seuil.length][];
                for (int h = 0; h < n.seuil.length; h++) n.poids[h] = ligne(b);
                if (n.moyenne.length != ENTREES || n.direct.length != ENTREES) throw new IOException("poids inconnus");
            }
        }
    }

    private static float[] ligne(BufferedReader b) throws IOException {
        String l = b.readLine();
        if (l == null) throw new IOException("poids incomplets");
        String[] s = l.trim().split(" ");
        float[] f = new float[s.length];
        try {
            for (int i = 0; i < f.length; i++) f[i] = Float.parseFloat(s[i]);
        } catch (NumberFormatException e) {
            throw new IOException("poids illisibles");
        }
        return f;
    }

    /** Coût du mot d'après son tracé (moins : plus probable). */
    double cout(double[] f, boolean t9) {
        Reseau n = r[t9 ? 1 : 0];
        float[] x = new float[ENTREES];
        int k = 0;
        for (int i = 0; i < 19; i++) x[k++] = (float) f[i];
        for (int i : RACINES) x[k++] = (float) Math.sqrt(Math.max(0, f[i]));
        double l = Math.max(2, f[13]);
        x[k++] = (float) (f[6] / l);
        x[k++] = (float) (f[8] * l);
        x[k++] = (float) (f[2] * l);
        x[k] = (float) (1 / l);
        double c = 0;
        for (int i = 0; i < ENTREES; i++) {
            x[i] = Math.max(-5, Math.min(5, (x[i] - n.moyenne[i]) / n.ecart[i]));
            c += x[i] * n.direct[i];
        }
        for (int h = 0; h < n.seuil.length; h++) {
            float s = n.seuil[h];
            float[] w = n.poids[h];
            for (int i = 0; i < ENTREES; i++) s += w[i] * x[i];
            c += Math.tanh(s) * n.sortie[h];
        }
        return c;
    }
}
