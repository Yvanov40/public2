package app.clavier;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Modèle de phrases : probabilité d'un mot d'après les trois précédents, apprise sur des dialogues de films.
 * Tout est sur le téléphone, lu directement dans l'appli sans occuper la mémoire. Java pur.
 */
public final class Langue {

    /** Poids de la phrase, et part de la fréquence du mot déjà comptée par le geste. */
    public double poids = 1.0, dejaCompte = 0.4;
    /** Poids de la grammaire : faible si la suite de mots a déjà été vue, fort sinon. */
    public double accord = 0.4, accordNeuf = 2;
    private boolean vu;

    private final ByteBuffer b;
    private final HashMap<String, Integer> ids = new HashMap<>();
    private final int uni, repli;
    private final int[] debut = new int[5], cases = new int[5];
    private final HashMap<String, int[]> decoupe = new HashMap<>();

    public Langue(ByteBuffer b) {
        this.b = b;
        if (b.getInt(0) != 0x4C414E31) throw new IllegalArgumentException("modèle inconnu");
        int n = b.getInt(4), taille = b.getInt(8);
        byte[] v = new byte[taille];
        ByteBuffer c = b.duplicate();
        c.position(16);
        c.get(v);
        int i = 2;
        for (String m : new String(v, StandardCharsets.UTF_8).split("\n")) if (i < n + 2) ids.put(m, i++);
        uni = 16 + taille;
        repli = uni + 2 * 65536;
        int at = repli + 65536;
        for (int k = 2; k <= 4; k++) {
            cases[k] = b.getInt(at);
            debut[k] = at + 8;
            at += 8 + b.getInt(at + 4) * (k < 4 ? 4 : 3);
        }
    }

    /** Case d'une suite de k mots, -1 si elle n'est pas connue. */
    private int chercher(int k, long cle) {
        long h = cle * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        int e = Math.max(1, (int) (h & 0xffff)), pas = k < 4 ? 4 : 3;
        int p = debut[k] + pas * (int) ((h >>> 32) * cases[k] >>> 32);
        for (; ; p += pas) {
            int f = b.getShort(p) & 0xffff;
            if (f == e) return p;
            if (f == 0) return -1;
        }
    }

    private double seul(int w) { return b.getShort(uni + 2 * w) / 1000.0; }

    /** -log10 P(w | les mots de l'état, le dernier en bas). etat : trois mots de 16 bits ; n : combien comptent. */
    private double cout(long etat, int n, int w) {
        double r = 0;
        for (; n > 0; n--) {
            long c = etat & (1L << (16 * n)) - 1;
            int p = chercher(n + 1, c << 16 | w);
            if (p >= 0) { vu = true; return r + (b.get(p + 2) & 0xff) / 32.0; }
            if (n == 1) r -= b.get(repli + (int) c) / 32.0;
            else {
                int q = chercher(n, c);
                if (q >= 0) r -= b.get(q + 3) / 32.0;
            }
        }
        vu = false;
        return r + seul(w);
    }

    /** Les mots d'un texte ; « l'avion » en fait deux. 1 : mot inconnu. */
    private int[] mots(String s) {
        int[] t = decoupe.get(s);
        if (t != null) return t;
        String x = s.toLowerCase(Locale.ROOT).replace('’', '\'');
        ArrayList<Integer> l = new ArrayList<>();
        for (int i = 0; i < x.length(); ) {
            if (!Character.isLetterOrDigit(x.charAt(i))) { i++; continue; }
            int j = i;
            while (j < x.length() && (Character.isLetterOrDigit(x.charAt(j)) || x.charAt(j) == '-' && j + 1 < x.length() && Character.isLetter(x.charAt(j + 1)))) j++;
            if (j < x.length() && x.charAt(j) == '\'') j++;
            Integer id = ids.get(x.substring(i, j));
            l.add(id == null ? 1 : id);
            i = j;
        }
        t = new int[l.size()];
        for (int i = 0; i < t.length; i++) t[i] = l.get(i);
        if (s.length() < 30) {
            if (decoupe.size() > 4000) decoupe.clear();
            decoupe.put(s, t);
        }
        return t;
    }

    /** Ce qu'il faut retenir du texte écrit devant : les trois derniers mots de la phrase en cours, et leur nombre. */
    public synchronized long[] etat(CharSequence avant) {
        int i = avant.length();
        while (i > 0 && ".!?…:;()[]\"«»\n".indexOf(avant.charAt(i - 1)) < 0) i--;
        boolean entier = i > 0 || avant.length() < 40;
        String s = avant.subSequence(i, avant.length()).toString();
        long e = 0;
        int n = entier ? 1 : 0, saute = entier ? 0 : 1; // texte coupé : le premier mot l'est peut-être aussi
        int[] m = mots(s);
        for (int k = saute; k < m.length; k++) { e = (e << 16 | m[k]) & 0xffffffffffffL; n = Math.min(3, n + 1); }
        return new long[]{e, n};
    }

    /** Ce que la phrase ajoute au coût d'un mot (moins : le mot tombe bien). rarete : coût du mot seul dans le dictionnaire. */
    public double cout(long[] etat, String mot, double rarete) { return cout(etat, mot, rarete, 0); }

    /** gram : 1 si la grammaire attend ce mot. */
    public synchronized double cout(long[] etat, String mot, double rarete, double gram) {
        long e = etat[0];
        int n = (int) etat[1];
        double c = 0, u = 0, g = 0;
        for (int w : mots(mot)) {
            if (w == 1) return (poids - dejaCompte) * rarete - accord * gram;
            c += cout(e, n, w);
            if (gram != 0) { g = gram * (vu ? accord : accordNeuf); gram = 0; }
            u += seul(w);
            e = (e << 16 | w) & 0xffffffffffffL;
            n = Math.min(3, n + 1);
        }
        return poids * c - dejaCompte * u - g;
    }

    /** -log10 de la probabilité d'écrire ce mot ici (NaN s'il n'est pas connu du modèle), aidée par la grammaire. */
    synchronized double brut(long[] etat, String mot, double gram) {
        long e = etat[0];
        int n = (int) etat[1];
        double c = 0;
        for (int w : mots(mot)) {
            if (w == 1) return Double.NaN;
            c += cout(e, n, w);
            if (gram != 0) { c -= gram * (vu ? accord : accordNeuf); gram = 0; }
            e = (e << 16 | w) & 0xffffffffffffL;
            n = Math.min(3, n + 1);
        }
        return c;
    }

    /** Range des candidats (coût sans contexte) selon la phrase. */
    public List<Dico.Cand> ranger(Dico d, List<Dico.Cand> l, CharSequence avant) {
        long[] e = etat(avant);
        int ctx = d.context(avant.toString());
        ArrayList<Dico.Cand> r = new ArrayList<>();
        for (Dico.Cand c : l) r.add(new Dico.Cand(c.w, c.idx, c.cost + cout(e, c.w, d.cost(c.idx) / 100.0, d.accord(c.idx, ctx)), c.kind));
        r.sort((x, y) -> Double.compare(x.cost, y.cost));
        return r;
    }
}
