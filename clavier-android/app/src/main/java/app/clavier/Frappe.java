package app.clavier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Correction d'un mot tapé à peu près : pèse ensemble l'endroit où les doigts sont tombés, les mots et la phrase.
 * Sait aussi que l'espace, le point ou la virgule d'avant n'étaient peut-être pas voulus. Java pur.
 */
final class Frappe {

    private Frappe() { }

    /** Le mot tapé juste avant, et ce qui le sépare de celui-ci. */
    static final class Avant {
        final String raw, out;    // tapé, écrit
        final float[][] taps;
        final String debut;       // texte devant lui
        final char sep;           // ' ', '.' ou ','
        final float[] pos;        // où le doigt a touché pour ce signe
        private List<Dico.Cand> choix; // autres lectures, calculées une fois
        Avant(String raw, String out, float[][] taps, String debut, char sep, float[] pos) {
            this.raw = raw; this.out = out; this.taps = taps; this.debut = debut; this.sep = sep; this.pos = pos;
        }
    }

    // part de la fréquence du mot et de la phrase dans le coût ; le reste : prudences, en puissances de 10
    static double partMot = 0.2, partPhrase = 0.85, inconnu = 0.7, neuf = 0.0;
    static double accent = 0.15, juste = 1.3, memeLettres = 0.4, base = 0.5, revoir = 0.7, reviserLettres = 0.3;
    static double colle = 1.0, pointVoulu = 2.6, pointRate = 0.7, oubliEspace = 1.4;
    static double court = 0.35, parLettre = 0.75, bizarre = 0.5, normal = 6, personne = 2.5, sur = 2.4, tapeJuste = 0.8;

    /** Un calcul : le dictionnaire, la phrase, et l'état de la phrase devant le mot. */
    private static final class Ici {
        final Dico d; final Langue lm; final int ctx; final long[] etat;
        Ici(Dico d, Langue lm, String avant) { this.d = d; this.lm = lm; ctx = d.context(avant); etat = lm.etat(avant); }
        double mot(int i) {
            double c = d.cost(i) / 100.0 + (d.impossible(i, ctx) ? personne : 0), q = lm.brut(etat, d.words[i], d.accord(i, ctx));
            if (Double.isNaN(q)) return (partMot + partPhrase) * c + inconnu;
            return (d.impossible(i, ctx) ? personne : 0) + partMot * d.cost(i) / 100.0 + partPhrase * q + (1 - partMot) * (d.cost(i) - d.cb[i]) / 100.0;
        }
    }

    /** Une lecture possible du mot : idx dans le dictionnaire (-1 : tel quel), fautes. */
    private static final class Lu {
        final int i; final double f;
        Lu(int i, double f) { this.i = i; this.f = f; }
    }

    private static double inconnu(Dico d, String low) { return (partMot + partPhrase) * d.novel(Dico.norm(Dico.core(low))) + neuf; }

    private static List<Lu> lectures(Dico d, String low, float[][] pos, float[][] centers, double budget, int max, int ctx) {
        List<Lu> r = new ArrayList<>();
        String nm = Dico.norm(low);
        boolean nu = low.equals(nm), connu = d.known(low) && !d.impossible(d.indexOf(low), ctx);
        boolean courant = connu && d.cost(d.indexOf(low)) < 480;
        double etrange = d.novel(nm);
        for (Dico.Cand c : d.fuzzy(Dico.raw(low), pos, centers, budget, max, ctx)) {
            if (c.w.endsWith("'") && !low.endsWith("'")) continue; // « l' » n'est pas un mot entier
            double f = d.fautes(c, ctx) + (c.kind == 3 ? d.crude(c.idx) : 0);
            boolean memes = d.norms[c.idx].equals(nm);
            if (memes && !low.startsWith("'")) f = c.w.equalsIgnoreCase(low) ? 0 : nu || low.indexOf('\'') >= 0 && Dico.norm(low).equals(low.replace("'", "")) ? accent : 1.6;
            // « lol » n'est pas « il » : trop de fautes pour si peu de lettres, sauf si la suite de lettres est très étrange (« pzjw ») ou juste incomplète
            if (f > court + parLettre * nm.length() + bizarre * Math.max(0, etrange - normal) && !(f < 3 && dans(nm, d.norms[c.idx]))) continue;
            if (connu && !memes && (f > sur || courant && d.norms[c.idx].length() != nm.length())) continue; // un mot juste ne change que pour une touche voisine
            r.add(new Lu(c.idx, f));
        }
        return r;
    }

    /** Un vrai mot, courant et possible ici : « fre » ou « ça corrigez » n'en sont pas. */
    private static boolean sur(Dico d, int i, int ctx) { return i >= 0 && d.cost(i) < 480 && !d.impossible(i, ctx); }

    /** Les lettres de a sont-elles toutes dans b, dans l'ordre ? */
    private static boolean dans(String a, String b) {
        int i = 0;
        for (int j = 0; j < b.length() && i < a.length(); j++) if (a.charAt(i) == b.charAt(j)) i++;
        return i == a.length();
    }

    private static boolean lettres(String low) {
        for (int i = 0; i < low.length(); i++) if (!Character.isLetter(low.charAt(i)) && low.charAt(i) != '\'' && low.charAt(i) != '-') return false;
        return true;
    }

    private static final java.util.HashSet<String> SITES = new java.util.HashSet<>(Arrays.asList(
            "fr", "com", "org", "net", "eu", "be", "ch", "ca", "io", "app", "gouv", "info", "uk", "de", "html", "pdf", "jpg", "png", "txt", "zip", "apk", "me", "tv"));

    /** Signe collé au mot suivant : a-t-on le droit de le mettre en doute ? Pas dans un site, une abréviation, un nombre… */
    private static boolean douteux(Avant av, String low) {
        if (av.sep == ' ') return true;
        if (av.raw.length() < 2 && !"aày".contains(av.raw.toLowerCase(Locale.ROOT)) || SITES.contains(low) || av.raw.equalsIgnoreCase("www")) return false;
        return av.debut.isEmpty() || Character.isWhitespace(av.debut.charAt(av.debut.length() - 1)) || av.debut.endsWith("'");
    }

    /** texte : ce qui est écrit devant le mot. av : le mot d'avant s'il a été tapé aussi, sinon null. level : 1 douce, 2 forte. */
    static Dico.Fix corriger(Dico d, Langue lm, String typed, float[][] taps, float[][] centers, String texte, Avant av, int level, boolean majuscule) {
        if (level <= 0 || typed.isEmpty() || typed.length() > 40) return null;
        String low = typed.toLowerCase(Locale.ROOT).replace('’', '\''), nm = Dico.norm(low);
        if (nm.isEmpty() || !lettres(low)) return null;
        if (low.length() > 2 && low.startsWith("'") && low.endsWith("'") && d.known(Dico.core(low))) return null; // mot entre apostrophes
        double doux = level >= 2 ? 0 : 0.2;
        if (av != null && !texte.equals(av.debut + av.out + av.sep)) av = null;
        if (av != null && !lettres(av.raw.toLowerCase(Locale.ROOT))) av = null;
        float[][] pos = Dico.places(typed, taps, centers);
        Ici ici = new Ici(d, lm, texte);
        int ti = d.indexOf(low);
        boolean connu = sur(d, ti, ici.ctx), mot = ti >= 0 ? !d.impossible(ti, ici.ctx) : d.bestByNorm.containsKey(nm); // juste, ou juste sans ses accents
        double budget = majuscule ? 1.9 : Math.max(5.2, Math.min(8, 0.72 * nm.length()));
        double tel = ti >= 0 ? ici.mot(ti) : inconnu(d, low); // écrit tel quel
        if (low.startsWith("'")) tel += 2;
        if (low.length() > 1 && low.endsWith("'")) tel += 1;
        if (majuscule) tel -= 2.5;
        List<Lu> lus = lectures(d, low, pos, centers, budget, 40, ici.ctx);

        // le mot seul
        double best = tel, seul = 1e9;
        String out = null;
        double fautesSeul = 9;
        for (Lu l : lus) {
            if (l.i == ti) continue;
            double v = l.f + ici.mot(l.i) + doux + (d.norms[l.i].equals(nm) ? ti < 0 ? 0 : memeLettres : mot ? juste : base);
            if (v < seul) { seul = v; fautesSeul = l.f; }
            if (v < best) { best = v; out = d.words[l.i]; }
        }
        int repris = 0;

        // espace oubliée, ou touche d'à côté à la place
        if (!connu && nm.length() >= 4 && !majuscule && fautesSeul > 0.4 && pos.length == low.length()) {
            for (int k = 1; k < low.length(); k++) {
                char ch = low.charAt(k);
                if (ch == '-' || low.charAt(k - 1) == '-') continue;
                for (int mange = 0; mange <= 1; mange++) {
                    if (mange == 1 && ("xcvbn'".indexOf(ch) < 0 || k + 1 >= low.length())) continue;
                    double cout = oubliEspace + doux;
                    if (mange == 1) {
                        float y = pos[k] == null ? 0 : pos[k][1] - centers['n' - 'a'][1]; // 0 : milieu de la dernière rangée, 1 : barre d'espace
                        cout = doux + 0.6 + 1.1 * Math.max(0, (1 - y) * (1 - y) - y * y);
                    }
                    if (cout >= best) continue;
                    String a = low.substring(0, k), b = low.substring(k + mange);
                    Integer ia = d.piece(a), ib = d.piece(b);
                    if (ia == null && ib == null) continue;
                    List<Lu> la, lb;
                    if (ia != null) la = java.util.Collections.singletonList(new Lu(ia, 0));
                    else if (a.length() < 4 || fautesSeul < 2.2) continue;
                    else la = lectures(d, a, Arrays.copyOfRange(pos, 0, k), centers, 4, 4, ici.ctx);
                    if (ib != null) lb = java.util.Collections.singletonList(new Lu(ib, 0));
                    else if (b.length() < 4 || fautesSeul < 2.2) continue;
                    else lb = lectures(d, b, Arrays.copyOfRange(pos, k + mange, pos.length), centers, 4, 8, 0);
                    for (Lu x : la) {
                        String wa = d.words[x.i] + (d.words[x.i].endsWith("'") ? "" : " ");
                        double va = cout + x.f + ici.mot(x.i);
                        if (va >= best) continue;
                        Ici la2 = new Ici(d, lm, texte + wa);
                        for (Lu y : lb) {
                            double v = va + y.f + la2.mot(y.i);
                            if (v < best) { best = v; out = wa + d.words[y.i]; }
                        }
                    }
                }
            }
        }

        // « t.appelle » : le point est juste sous l'apostrophe
        if (av != null && av.sep == '.' && "aeiouyh".indexOf(nm.charAt(0)) >= 0 && !SITES.contains(low) && d.known(av.raw + "'")) {
            String wa = av.out + "'";
            Ici la = new Ici(d, lm, av.debut + wa);
            double v = ti >= 0 ? la.mot(ti) : inconnu(d, low);
            String suite = ti >= 0 ? d.words[ti] : low;
            for (Lu l : lus) {
                double x = l.f + la.mot(l.i) + (d.norms[l.i].equals(nm) ? 0 : base);
                if (x < v) { v = x; suite = d.words[l.i]; }
            }
            return new Dico.Fix(wa + suite, av.out.length() + 1);
        }

        // le mot d'avant : à revoir, à recoller, ou séparé par un signe qui devait être une espace
        if (av != null && !majuscule && douteux(av, low)) {
            boolean signe = av.sep != ' ';
            Ici la = new Ici(d, lm, av.debut);
            String al = av.raw.toLowerCase(Locale.ROOT).replace('’', '\''), ao = av.out.toLowerCase(Locale.ROOT), an = Dico.norm(al);
            int ai = d.indexOf(ao);
            boolean simple = ao.indexOf(' ') < 0 && !al.startsWith("'");
            if (av.choix == null) {
                av.choix = new ArrayList<>();
                if (simple && !an.isEmpty()) av.choix = d.fuzzy(Dico.raw(al), Dico.places(av.raw, av.taps, centers), centers, 3.6, 14, la.ctx);
            }
            double fa = 0;
            List<Lu> as = new ArrayList<>();
            for (Dico.Cand c : av.choix) {
                double f = d.norms[c.idx].equals(an) ? c.w.equalsIgnoreCase(al) ? 0 : al.equals(an) ? accent : 1.6 : d.fautes(c, la.ctx) + (d.bestByNorm.containsKey(an) ? tapeJuste : 0);
                if (c.idx == ai) fa = f; else as.add(new Lu(c.idx, f));
            }
            double avant = fa + (ai >= 0 ? la.mot(ai) : simple ? inconnu(d, al) : 8); // coût du mot d'avant tel qu'il est
            double limite = avant + best + (signe ? pointVoulu : 0);

            // recoller
            String joint = an + nm;
            boolean colles = d.bestByNorm.containsKey(joint);
            if (simple && joint.length() <= 24 && (colles || (!connu || ai < 0 || !al.equals(ao) && !an.equals(Dico.norm(ao)) || nm.length() == 1 || an.length() == 1))) {
                char[] ra = Dico.raw(al), rb = Dico.raw(low), t = Arrays.copyOf(ra, ra.length + 1 + rb.length);
                t[ra.length] = ' ';
                System.arraycopy(rb, 0, t, ra.length + 1, rb.length);
                float[][] pa = Dico.places(av.raw, av.taps, centers), pp = new float[t.length][];
                if (pa.length == ra.length && pos.length == rb.length) {
                    System.arraycopy(pa, 0, pp, 0, pa.length);
                    pp[ra.length] = av.pos;
                    System.arraycopy(pos, 0, pp, ra.length + 1, pos.length);
                }
                for (Dico.Cand c : d.fuzzy(t, pp, centers, 6.0, 12, la.ctx)) {
                    double f = d.fautes(c, la.ctx) + d.crude(c.idx) + colle + doux;
                    int tiret = c.w.indexOf('-');
                    if (tiret > 0 && d.norms[c.idx].equals(joint) && Dico.norm(c.w.substring(0, tiret)).equals(an)) f = 0.6; // « peut être » → « peut-être »
                    double v = f + la.mot(c.idx);
                    if (v < limite) { limite = v; out = c.w; repris = av.out.length() + 1; }
                }
            }

            // une autre lecture du mot d'avant, ou l'espace à la place du signe
            if (simple) {
                double passe = 0;
                if (signe) {
                    float ecart = av.pos == null ? 0.5f : Math.max(0, av.sep == '.' ? av.pos[0] - centers['n' - 'a'][0] - 0.5f : centers['n' - 'a'][0] - 3.5f - av.pos[0]);
                    passe = pointRate + doux + ecart * ecart;
                }
                if (signe) as.add(0, new Lu(-1, fa));
                int essais = 0;
                for (Lu x : as) {
                    boolean meme = x.i < 0;
                    double va = meme ? avant : x.f + la.mot(x.i) + doux + (Dico.norm(ao).equals(d.norms[x.i]) ? reviserLettres : revoir);
                    if (va + passe >= limite || essais++ > 6) continue;
                    String wa = meme ? av.out : d.words[x.i];
                    if (wa.endsWith("'")) continue;
                    Ici lb = new Ici(d, lm, av.debut + wa + " ");
                    // tel quel
                    double v = va + passe + (ti >= 0 ? lb.mot(ti) : inconnu(d, low));
                    if (v < limite) { limite = v; out = wa + " " + (ti >= 0 && !d.words[ti].equals(low) ? d.words[ti] : typed); repris = av.out.length() + 1; }
                    for (int k = 0; k < lus.size() && k < 14; k++) {
                        Lu l = lus.get(k);
                        if (l.i == ti) continue;
                        v = va + passe + l.f + lb.mot(l.i) + doux + (d.norms[l.i].equals(nm) ? ti < 0 ? 0 : memeLettres : mot ? juste : base);
                        if (v < limite) { limite = v; out = wa + " " + d.words[l.i]; repris = av.out.length() + 1; }
                    }
                }
            }
        }
        if (out == null) {
            if (ti < 0) return null;
            out = d.words[ti]; // majuscule d'un nom propre
            if (out.equals(out.toLowerCase(Locale.ROOT))) return null;
        }
        return repris == 0 && out.equals(typed) ? null : new Dico.Fix(out, repris);
    }

    // ---------------------------------------------------------------- T9

    static double touche = 2.8, bord = 0.8, pente = 5, plafond = 4, enPlus = 3.2, oublie = 3.2, inverse = 2.6;
    private static final String[] VOISINES = {"", "", "356", "26", "57", "2468", "359", "48", "579", "68"};

    /** Mots possibles pour ces touches, même s'il y en a une de fausse, en trop, oubliée ou inversée. Coût hors phrase. */
    static List<Dico.Cand> t9(Dico d, String code, float[][] taps, float[][] centers, int max) {
        List<Dico.Cand> l = d.t9c(code, max);
        int n = code.length();
        if (n < 3) return l;
        java.util.HashMap<String, Double> v = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            String a = code.substring(0, i), b = code.substring(i + 1);
            char c = code.charAt(i);
            String prox = i(c);
            for (int k = 0; k < prox.length(); k++) v.merge(a + prox.charAt(k) + b, voisine(taps == null || i >= taps.length ? null : taps[i], c, prox.charAt(k), centers) + (i == 0 ? 0.2 : 0), Math::min);
            if (n > 3) v.merge(a + b, i > 0 && code.charAt(i - 1) == c ? 1.0 : enPlus, Math::min);
            if (i + 1 < n && code.charAt(i + 1) != c) v.merge(a + code.charAt(i + 1) + c + code.substring(i + 2), inverse, Math::min);
            if (n > 3) for (char x = '2'; x <= '9'; x++) v.merge(a + x + code.substring(i), x == c ? 1.0 : oublie, Math::min);
        }
        v.remove(code);
        ArrayList<Dico.Cand> r = new ArrayList<>(l);
        for (java.util.Map.Entry<String, Double> e : v.entrySet()) d.t9Exact(e.getKey(), e.getValue(), r);
        r.sort((x, y) -> Double.compare(x.cost, y.cost));
        return r.size() > max ? new ArrayList<>(r.subList(0, max)) : r;
    }

    /** Coût d'avoir visé la touche b en touchant a : faible si le doigt est tombé près de leur frontière. */
    private static double voisine(float[] p, char a, char b, float[][] centers) {
        if (p == null || centers == null) return touche;
        float[] x = centers[premiere(a)], y = centers[premiere(b)];
        if (Float.isNaN(x[0]) || Float.isNaN(y[0])) return touche;
        double e = Math.abs(x[0] - y[0]) > 0.5 ? Math.abs(p[0] - (x[0] + y[0]) / 2) : Math.abs(p[1] - (x[1] + y[1]) / 2);
        return Math.min(plafond, bord + pente * e);
    }

    private static int premiere(char touche) { return Dico.T9.indexOf(touche); }

    private static String i(char c) { return c >= '2' && c <= '9' ? VOISINES[c - '0'] : ""; }

    /**
     * T9 : deux morceaux qui n'en faisaient qu'un (« bon » « jour »), séparés par une espace ou un point tapé par erreur.
     * Renvoie le mot entier, ou null.
     */
    static String t9Recolle(Dico d, Langue lm, String debut, String codeA, String motA, char sep, String codeB, String motB) {
        if (codeA.isEmpty() || codeB.isEmpty() || codeA.length() + codeB.length() < 4 || SITES.contains(motB.toLowerCase(Locale.ROOT))) return null;
        if (!debut.isEmpty() && !Character.isWhitespace(debut.charAt(debut.length() - 1)) && !debut.endsWith("'")) return null;
        Ici a = new Ici(d, lm, debut), b = new Ici(d, lm, debut + motA + " ");
        int ia = d.indexOf(motA.toLowerCase(Locale.ROOT)), ib = d.indexOf(motB.toLowerCase(Locale.ROOT));
        double tel = (ia >= 0 ? a.mot(ia) : inconnu(d, motA)) + (ib >= 0 ? b.mot(ib) : inconnu(d, motB)) + (sep == ' ' ? 0 : pointVoulu);
        ArrayList<Dico.Cand> l = new ArrayList<>();
        d.t9Exact(codeA + codeB, 1.7, l);
        for (char x : (sep == ' ' ? "789" : "24").toCharArray()) d.t9Exact(codeA + x + codeB, 1.7, l);
        String out = null;
        double best = tel - colle;
        for (Dico.Cand c : l) {
            double v = c.cost - d.cost(c.idx) / 100.0 + a.mot(c.idx);
            if (v < best) { best = v; out = c.w; }
        }
        return out;
    }

    /** Le dernier mot écrit, pour la suite, quand out en contient plusieurs. */
    static Avant avant(String typed, String out, float[][] taps, String debut) {
        int i = out.lastIndexOf(' ');
        return i < 0 ? new Avant(typed, out, taps, debut, ' ', null) : new Avant(out.substring(i + 1), out.substring(i + 1), null, debut + out.substring(0, i + 1), ' ', null);
    }

    /** Le même, avec le signe qui le suit vraiment. */
    static Avant suivi(Avant a, String debut, char sep, float[] pos) {
        if (a.sep == sep && a.pos == pos && a.debut.equals(debut)) return a;
        return new Avant(a.raw, a.out, a.taps, debut, sep, pos);
    }

    static void regler() {
        for (java.lang.reflect.Field f : Frappe.class.getDeclaredFields())
            if (f.getType() == double.class && System.getProperty(f.getName()) != null)
                try { f.setDouble(null, Double.parseDouble(System.getProperty(f.getName()))); } catch (IllegalAccessException e) { throw new RuntimeException(e); }
    }
}
