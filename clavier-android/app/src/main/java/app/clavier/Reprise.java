package app.clavier;

import java.util.Locale;

/** Quand on touche le clavier pendant la dictée, le texte déjà écrit est figé : on retrouve ici où il s'arrête dans la suite. Java pur. */
final class Reprise {

    private Reprise() { }

    static String[] mots(String t) {
        t = t.trim();
        return t.isEmpty() ? new String[0] : t.split("\\s+");
    }

    /** Le mot sans ponctuation autour. */
    static String nu(String m) { return m.replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", ""); }

    /** Le moteur a pu couper le dernier mot (« vou ») puis le finir (« voudrais »). */
    static boolean debut(String a, String b) {
        a = nu(a).toLowerCase(Locale.FRENCH);
        b = nu(b).toLowerCase(Locale.FRENCH);
        return !a.isEmpty() && b.length() > a.length() && b.startsWith(a);
    }

    /** Nombre de mots de b déjà couverts par a, même si le moteur a retouché quelques mots. */
    static int coupe(String[] a, String[] b) {
        double[] p = new double[b.length + 1];
        for (int j = 0; j <= b.length; j++) p[j] = j;
        for (int i = 1; i <= a.length; i++) {
            double[] q = new double[b.length + 1];
            q[0] = i;
            for (int j = 1; j <= b.length; j++) {
                double d = nu(a[i - 1]).equalsIgnoreCase(nu(b[j - 1])) ? 0 : debut(a[i - 1], b[j - 1]) ? 0.3 : 1;
                q[j] = Math.min(Math.min(q[j - 1], p[j]) + 1, p[j - 1] + d);
            }
            p = q;
        }
        int m = 0;
        for (int j = 1; j <= b.length; j++)
            if (p[j] < p[m] - 1e-6 || p[j] < p[m] + 1e-6 && Math.abs(j - a.length) < Math.abs(m - a.length)) m = j;
        return m;
    }

    static String joindre(String[] b, int de, int a) {
        StringBuilder s = new StringBuilder();
        for (int i = de; i < a; i++) s.append(i > de ? " " : "").append(b[i]);
        return s.toString();
    }
}
