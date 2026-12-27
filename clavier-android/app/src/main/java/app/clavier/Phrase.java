package app.clavier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Choisit les mots glissés ensemble plutôt qu'un par un : plusieurs débuts de phrase
 * sont suivis en parallèle, et chaque nouveau mot peut en faire préférer un autre.
 * Java pur.
 */
public final class Phrase {

    /** Nombre de débuts de phrase suivis, et nombre de mots encore modifiables. */
    public int largeur = 24, memoire = 4;
    /** Poids du contexte et avance demandée pour changer un mot déjà affiché. */
    public double ctxW = 1.0, marge = 0.5;

    /** Modèle de phrases ; sans lui, seul le mot d'avant compte. */
    public Langue langue;

    private static final class Piste {
        final String[] mots;   // les derniers mots
        final double cout;
        Piste(String[] m, double c) { mots = m; cout = c; }
    }

    private List<Piste> pistes = new ArrayList<>();
    private String avant = "";     // texte figé devant les mots modifiables
    private String[] affiche = new String[0];

    public void vider() {
        pistes = new ArrayList<>();
        affiche = new String[0];
        avant = "";
    }

    /** Les mots modifiables tels qu'ils sont à l'écran. */
    public String[] affiche() { return affiche; }

    /** Repart d'un texte déjà écrit. */
    public void commencer(String texte) {
        vider();
        avant = texte;
        pistes.add(new Piste(new String[0], 0));
    }

    public boolean active() { return !pistes.isEmpty(); }

    /**
     * Ajoute un mot : cands avec leur coût hors contexte. Renvoie les derniers mots de la phrase retenue
     * (le nouveau compris), à comparer à ceux de l'écran.
     */
    public String[] ajouter(Dico d, List<Dico.Cand> cands) {
        ArrayList<Piste> n = new ArrayList<>();
        for (Piste p : pistes) {
            StringBuilder t = new StringBuilder(avant);
            t.append(coller(p.mots, p.mots.length));
            int ctx = d.context(t.toString());
            long[] etat = langue == null ? null : langue.etat(t);
            for (Dico.Cand c : cands) {
                double v = p.cout + c.cost + (langue == null ? -ctxW * d.bonus(c.idx, ctx) : langue.cout(etat, c.w, d.cost(c.idx) / 100.0, d.accord(c.idx, ctx)));
                if (n.size() >= largeur && v >= n.get(n.size() - 1).cout) continue;
                String[] m = java.util.Arrays.copyOf(p.mots, p.mots.length + 1);
                m[p.mots.length] = c.w;
                int at = n.size();
                while (at > 0 && n.get(at - 1).cout > v) at--;
                n.add(at, new Piste(m, v));
                if (n.size() > largeur) n.remove(n.size() - 1);
            }
        }
        pistes = n;
        if (n.isEmpty()) return new String[0];
        // la meilleure phrase, sauf si celle qui garde l'écran tel quel est presque aussi bonne
        Piste choix = n.get(0);
        for (Piste p : n) if (debut(p.mots, affiche)) { if (p.cout < choix.cout + marge) choix = p; break; }
        fixer(choix.mots);
        return choix.mots;
    }

    /** L'écran montre maintenant ces mots ; les plus anciens ne bougeront plus. */
    private void fixer(String[] mots) {
        int trop = mots.length - memoire;
        if (trop > 0) {
            ArrayList<Piste> g = new ArrayList<>();
            for (Piste p : pistes) {
                boolean ok = true;
                for (int i = 0; i < trop && ok; i++) ok = p.mots[i].equalsIgnoreCase(mots[i]);
                if (ok) g.add(new Piste(java.util.Arrays.copyOfRange(p.mots, trop, p.mots.length), p.cout));
            }
            StringBuilder t = new StringBuilder(avant);
            t.append(coller(mots, trop));
            avant = t.length() > 80 ? t.substring(t.length() - 80) : t.toString();
            pistes = g;
            mots = java.util.Arrays.copyOfRange(mots, trop, mots.length);
        }
        double base = pistes.isEmpty() ? 0 : pistes.get(0).cout;
        for (int i = 0; i < pistes.size(); i++) pistes.set(i, new Piste(pistes.get(i).mots, pistes.get(i).cout - base));
        affiche = mots;
    }

    /** Le dernier mot a été choisi à la main ou tapé : les pistes qui en ont un autre tombent. */
    public void imposer(String mot) {
        if (affiche.length == 0) return;
        int k = affiche.length - 1;
        ArrayList<Piste> g = new ArrayList<>();
        for (Piste p : pistes) if (p.mots[k].equalsIgnoreCase(mot)) g.add(p);
        String[] a = affiche.clone();
        a[k] = mot;
        if (g.isEmpty()) g.add(new Piste(a, 0));
        pistes = g;
        affiche = a;
    }

    /** Les n premiers mots avec leurs espaces, comme à l'écran (« l' » se colle au suivant). */
    static String coller(String[] mots, int n) {
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < n; i++) {
            t.append(mots[i]);
            if (!mots[i].endsWith("'")) t.append(' ');
        }
        return t.toString();
    }

    private static boolean debut(String[] mots, String[] d) {
        for (int i = 0; i < d.length; i++) if (!mots[i].toLowerCase(Locale.ROOT).equals(d[i].toLowerCase(Locale.ROOT))) return false;
        return true;
    }
}
