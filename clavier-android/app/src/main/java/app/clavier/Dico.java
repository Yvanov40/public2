package app.clavier;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dictionnaire : mots, fréquences (en centibels, plus petit = plus fréquent),
 * index pour la complétion, la correction, le swipe et le T9, et mots appris.
 * Java pur (aucune dépendance Android) pour pouvoir être testé hors du téléphone.
 */
public final class Dico {

    /** Une proposition. */
    public static final class Cand {
        public final String w;
        public final int idx;
        public double cost;
        public int kind; // 0 exact, 1 accents, 2 complétion, 3 correction
        Cand(String w, int idx, double cost, int kind) { this.w = w; this.idx = idx; this.cost = cost; this.kind = kind; }
        @Override public String toString() { return w + String.format(Locale.ROOT, "(%.2f,%d)", cost, kind); }
    }

    // Tableaux parallèles (les mots appris ajoutés à la fin, au-delà de nMain)
    String[] words = new String[0];
    String[] norms = new String[0];
    short[] cb = new short[0];
    short[] role = new short[0];      // rôles grammaticaux (voir contexte()) et PRENOM_POSSIBLE
    int[] usage = new int[0];
    int n, nMain;

    final HashMap<String, Integer> exact = new HashMap<>();
    final HashMap<String, Integer> bestByNorm = new HashMap<>(); // forme normalisée -> mot le plus fréquent
    byte[] lcp;              // lettres communes avec le mot précédent dans byNorm
    final float[][] big = new float[27][27]; // rareté de chaque enchaînement de lettres (-log10)
    int[] byNorm;            // indices triés par forme normalisée
    int[][] buckets;         // [première*26+dernière] -> indices
    int[] byT9;              // indices triés par code T9
    String[] t9;             // code T9 par indice

    /** Mots tapés mais pas encore connus : appris à la 2e fois. */
    final HashMap<String, Integer> pending = new HashMap<>();
    private boolean dirty;

    public int size() { return n; }
    public String word(int i) { return words[i]; }

    // ---------------------------------------------------------------- chargement

    /** Charge un ou plusieurs fichiers « mot\tcentibels[\trôles] ». penalty s'ajoute aux fréquences du fichier. */
    public void load(InputStream[] files, int[] penalty) throws Exception {
        HashMap<String, Integer> pos = new HashMap<>(160000);
        ArrayList<String> ws = new ArrayList<>(130000);
        ArrayList<Short> cs = new ArrayList<>(130000);
        ArrayList<Short> ms = new ArrayList<>(130000);
        for (int f = 0; f < files.length; f++) {
            BufferedReader r = new BufferedReader(new InputStreamReader(files[f], StandardCharsets.UTF_8), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                int t = line.indexOf('\t');
                if (t <= 0) continue;
                String w = line.substring(0, t);
                int t2 = line.indexOf('\t', t + 1);
                int c = Integer.parseInt(line.substring(t + 1, t2 < 0 ? line.length() : t2).trim()) + penalty[f];
                String low = w.toLowerCase(Locale.ROOT);
                Integer p = pos.get(low);
                if (p != null) {
                    if (c < cs.get(p)) cs.set(p, (short) c);
                } else {
                    pos.put(low, ws.size());
                    ws.add(w);
                    cs.add((short) c);
                    ms.add(t2 < 0 ? 0 : Short.parseShort(line.substring(t2 + 1).trim()));
                }
            }
            r.close();
        }
        n = nMain = ws.size();
        int cap = n + 512;
        words = new String[cap];
        norms = new String[cap];
        cb = new short[cap];
        role = new short[cap];
        usage = new int[cap];
        for (int i = 0; i < n; i++) {
            words[i] = ws.get(i);
            norms[i] = norm(words[i]);
            cb[i] = cs.get(i);
            role[i] = ms.get(i);
            exact.put(words[i].toLowerCase(Locale.ROOT), i);
            Integer b = bestByNorm.get(norms[i]);
            if (b == null || cb[b] > cb[i]) bestByNorm.put(norms[i], i);
        }
        buildIndexes();
    }

    private void buildIndexes() {
        Integer[] tmp = new Integer[nMain];
        for (int i = 0; i < nMain; i++) tmp[i] = i;
        Arrays.sort(tmp, (a, b) -> norms[a].compareTo(norms[b]));
        byNorm = new int[nMain];
        for (int i = 0; i < nMain; i++) byNorm[i] = tmp[i];
        lcp = new byte[nMain];
        for (int i = 1; i < nMain; i++) {
            String x = norms[byNorm[i - 1]], y = norms[byNorm[i]];
            int k = 0, m = Math.min(Math.min(x.length(), y.length()), 120);
            while (k < m && x.charAt(k) == y.charAt(k)) k++;
            lcp[i] = (byte) k;
        }
        for (float[] r : big) Arrays.fill(r, 0.5f);
        for (int i = 0; i < nMain; i++) {
            if (cb[i] > 620) continue;
            int prev = 26;
            for (int k = 0; k <= norms[i].length(); k++) {
                int c = k < norms[i].length() ? norms[i].charAt(k) - 'a' : 26;
                if (c < 0 || c > 26) continue;
                big[prev][c]++;
                prev = c;
            }
        }
        for (float[] r : big) {
            float t = 0;
            for (float x : r) t += x;
            for (int k = 0; k < 27; k++) r[k] = (float) -Math.log10(r[k] / t);
        }

        int[] cnt = new int[26 * 26];
        for (int i = 0; i < nMain; i++) {
            int k = bucket(norms[i]);
            if (k >= 0) cnt[k]++;
        }
        buckets = new int[26 * 26][];
        for (int k = 0; k < cnt.length; k++) buckets[k] = new int[cnt[k]];
        Arrays.fill(cnt, 0);
        for (int i = 0; i < nMain; i++) {
            int k = bucket(norms[i]);
            if (k >= 0) buckets[k][cnt[k]++] = i;
        }

        t9 = new String[words.length];
        for (int i = 0; i < nMain; i++) t9[i] = t9code(norms[i]);
        for (int i = 0; i < nMain; i++) tmp[i] = i;
        Arrays.sort(tmp, (a, b) -> t9[a].compareTo(t9[b]));
        byT9 = new int[nMain];
        for (int i = 0; i < nMain; i++) byT9[i] = tmp[i];
    }

    static int bucket(String nm) {
        if (nm.isEmpty()) return -1;
        int a = nm.charAt(0) - 'a', b = nm.charAt(nm.length() - 1) - 'a';
        if (a < 0 || a >= 26 || b < 0 || b >= 26) return -1;
        return a * 26 + b;
    }

    // ---------------------------------------------------------------- normalisation

    /** Minuscules sans accents, lettres a-z seulement (œ→oe, æ→ae, apostrophes et tirets retirés). */
    public static String norm(String w) {
        StringBuilder s = new StringBuilder(w.length() + 2);
        for (int i = 0; i < w.length(); i++) {
            char c = Character.toLowerCase(w.charAt(i));
            switch (c) {
                case 'à': case 'â': case 'ä': case 'á': case 'ã': case 'å': s.append('a'); break;
                case 'ç': s.append('c'); break;
                case 'é': case 'è': case 'ê': case 'ë': s.append('e'); break;
                case 'î': case 'ï': case 'í': case 'ì': s.append('i'); break;
                case 'ô': case 'ö': case 'ó': case 'ò': case 'õ': s.append('o'); break;
                case 'ù': case 'û': case 'ü': case 'ú': s.append('u'); break;
                case 'ÿ': case 'ý': s.append('y'); break;
                case 'ñ': s.append('n'); break;
                case 'œ': s.append("oe"); break;
                case 'æ': s.append("ae"); break;
                default:
                    if (c >= 'a' && c <= 'z') s.append(c);
                    else if (c >= '0' && c <= '9') s.append(c);
            }
        }
        return s.toString();
    }

    static final String T9 = "22233344455566677778889999";

    public static String t9code(String nm) {
        StringBuilder s = new StringBuilder(nm.length());
        for (int i = 0; i < nm.length(); i++) {
            char c = nm.charAt(i);
            if (c >= 'a' && c <= 'z') s.append(T9.charAt(c - 'a'));
            else s.append(c);
        }
        return s.toString();
    }

    // ---------------------------------------------------------------- fréquences et apprentissage

    /** Fréquence ajustée par l'usage (centibels, plus petit = mieux). */
    public double cost(int i) {
        int u = usage[i];
        double c = cb[i];
        // l'habitude compte surtout pour les mots rares : « ou » ou « de » n'ont pas besoin d'aide
        if (u > 0) c -= Math.min(220, 45 * (Math.log(1 + u) / Math.log(2))) * Math.max(0, Math.min(1, (cb[i] - 200) / 250.0));
        return c;
    }

    /** Mot ordinaire, qui ne prend pas de majuscule. */
    boolean commun(String w) {
        int i = indexOf(w);
        return i >= 0 && !Character.isUpperCase(words[i].charAt(0));
    }

    public boolean known(String w) {
        return w != null && exact.containsKey(w.toLowerCase(Locale.ROOT));
    }

    public int indexOf(String w) {
        Integer i = exact.get(w.toLowerCase(Locale.ROOT));
        return i == null ? -1 : i;
    }

    /** Le mot vient d'être écrit. force : ajouté tout de suite s'il est inconnu. */
    public synchronized void used(String w, boolean force) {
        if (w == null) return;
        w = w.toLowerCase(Locale.ROOT);
        if (w.startsWith("'")) return;
        if (w.length() < 1 || w.length() > 30 || norm(w).isEmpty()) return;
        Integer i = exact.get(w);
        if (i != null) {
            usage[i]++;
            dirty = true;
            return;
        }
        if (!isWordLike(w)) return;
        int c = pending.containsKey(w) ? pending.get(w) + 1 : 1;
        if (force || c >= 2) {
            pending.remove(w);
            int k = addExtra(w, 430);
            usage[k] = c;
        } else {
            pending.put(w, c);
        }
        dirty = true;
    }

    /** Mot glissé, choisi par le clavier : un mot rare est peut-être une erreur, il ne compte que si on le choisit soi-même. */
    public synchronized void usedAuto(String w) {
        int i = indexOf(w);
        if (i >= 0 && i < nMain && cb[i] <= RARE) used(w, false);
    }

    private static final int RARE = 430;

    /** Le clavier avait mal choisi : ce mot n'a pas été voulu. */
    public synchronized void unused(String w) {
        int i = indexOf(w);
        if (i >= 0 && usage[i] > 0) { usage[i]--; dirty = true; }
    }

    static boolean isWordLike(String w) {
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) && c != '\'' && c != '-') return false;
        }
        return true;
    }

    private int addExtra(String w, int c) {
        if (n == words.length) {
            int cap = words.length * 2;
            words = Arrays.copyOf(words, cap);
            norms = Arrays.copyOf(norms, cap);
            cb = Arrays.copyOf(cb, cap);
            usage = Arrays.copyOf(usage, cap);
            t9 = Arrays.copyOf(t9, cap);
            role = Arrays.copyOf(role, cap);
        }
        words[n] = w;
        norms[n] = norm(w);
        cb[n] = (short) c;
        t9[n] = t9code(norms[n]);
        exact.put(w, n);
        return n++;
    }

    /** Oublie un mot appris (ou remet sa fréquence d'usage à zéro). */
    public synchronized void forget(String w) {
        Integer i = exact.get(w.toLowerCase(Locale.ROOT));
        if (i == null) return;
        usage[i] = 0;
        if (i >= nMain) cb[i] = 2000; // hors jeu
        dirty = true;
    }

    public synchronized int learnedCount() {
        int c = 0;
        for (int i = nMain; i < n; i++) if (cb[i] < 2000) c++;
        return c;
    }

    public synchronized List<String> learnedWords() {
        ArrayList<String> l = new ArrayList<>();
        for (int i = nMain; i < n; i++) if (cb[i] < 2000) l.add(words[i]);
        return l;
    }

    public synchronized void clearLearning() {
        for (int i = 0; i < n; i++) usage[i] = 0;
        for (int i = nMain; i < n; i++) { exact.remove(words[i]); }
        n = nMain;
        pending.clear();
        dirty = true;
    }

    public synchronized void loadUser(File f) {
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            boolean sain = false;
            while ((line = r.readLine()) != null) {
                if (line.equals("#2")) { sain = true; continue; }
                String[] p = line.split("\t");
                if (p.length < 2) continue;
                int c = Integer.parseInt(p[1]);
                Integer i = exact.get(p[0].toLowerCase(Locale.ROOT));
                if (p.length >= 3 && p[2].equals("p")) { pending.put(p[0], c); continue; }
                if (i == null) {
                    // « jai », « etait » appris par une ancienne version : ce sont des fautes, on les oublie
                    Integer m = bestByNorm.get(norm(p[0]));
                    if (m != null && p[0].equals(norm(p[0])) && cb[m] < 430) { dirty = true; continue; }
                    i = addExtra(p[0], 430);
                }
                // avant, les mots rares mal devinés en glissant étaient appris : on repart de zéro pour eux
                if (!sain) { dirty = true; if (i < nMain && cb[i] > RARE) continue; }
                usage[i] = c;
            }
        } catch (Exception ignored) {
        }
    }

    public synchronized void saveUser(File f) {
        if (!dirty) return;
        // fichier provisoire puis renommage : jamais de fichier à moitié écrit si l'appli est coupée
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write("#2\n");
            for (int i = 0; i < n; i++) {
                if (i >= nMain && cb[i] >= 2000) continue;
                if (usage[i] > 0 || i >= nMain) w.write(words[i] + "\t" + usage[i] + "\n");
            }
            for (Map.Entry<String, Integer> e : pending.entrySet()) w.write(e.getKey() + "\t" + e.getValue() + "\tp\n");
        } catch (Exception e) {
            return;
        }
        if (tmp.renameTo(f)) dirty = false;
    }

    // ---------------------------------------------------------------- frappe : complétion et correction

    /**
     * Propositions pour le mot tapé.
     * taps : position de chaque lettre en unités de touche (x, y) ou null ;
     * centers : centre de chaque lettre a-z en unités de touche (NaN si absente).
     */
    public List<Cand> suggest(String typed, float[][] taps, float[][] centers, double freqW, int max) {
        return suggest(typed, taps, centers, freqW, max, 0);
    }

    public List<Cand> suggest(String typed, float[][] taps, float[][] centers, double freqW, int max, int ctx) {
        String low = typed.toLowerCase(Locale.ROOT);
        String tn = norm(low);
        ArrayList<Cand> out = new ArrayList<>();
        if (tn.isEmpty()) return out;
        HashMap<String, Cand> seen = new HashMap<>();


        // 1. même forme sans accents (accents retrouvés) et complétions
        int lo = lowerBound(tn), scanned = 0;
        for (int k = lo; k < byNorm.length && scanned < 60000; k++, scanned++) {
            int i = byNorm[k];
            if (!norms[i].startsWith(tn)) break;
            consider(i, tn, low, freqW, ctx, seen);
        }
        for (int i = nMain; i < n; i++) if (cb[i] < 2000 && norms[i].startsWith(tn)) consider(i, tn, low, freqW, ctx, seen);

        // 2. fautes de frappe : touches voisines, lettres en trop, oubliées ou inversées
        if (tn.length() >= 2) {
            char[] t = raw(typed);
            double budget = exact.containsKey(low) ? 1.9 : Math.min(maxEdit(tn), novel(tn) - 1.0);
            for (Cand c : fuzzy(t, places(typed, taps, centers), centers, budget, 6, ctx))
                if (c.kind == 3) put(seen, c);
        }
        out.addAll(seen.values());
        out.sort((a, b) -> Double.compare(a.cost, b.cost));
        if (out.size() > max) return new ArrayList<>(out.subList(0, max));
        return out;
    }

    private void consider(int i, String tn, String low, double freqW, int ctx, HashMap<String, Cand> seen) {
        String nm = norms[i];
        double c = freqW * cost(i) / 100.0 - bonus(i, ctx);
        int kind;
        if (nm.length() == tn.length()) {
            if (words[i].equalsIgnoreCase(low)) { kind = 0; c -= 0.4; }
            else { kind = 1; c += 0.15; }
        } else {
            kind = 2;
            c += 0.9 + 0.12 * (nm.length() - tn.length());
        }
        put(seen, new Cand(words[i], i, c, kind));
    }

    // ---------------------------------------------------------------- fautes de frappe

    /** Le mot peut aussi être un prénom ou une ville (« pierre », « tours »). */
    public static final int PRENOM_POSSIBLE = 4096;

    // ctx : 14 bits de grammaire, puis (numéro du mot précédent + 1)
    private static final int PREV = 14, STRICT = 4096;

    /** Poids des paires de mots (0 = ignorées). */
    public double pairW = 1.0;

    /** Ce que le contexte retire au coût d'un mot (peut être négatif : mot improbable ici). */
    /** Mots grossiers : jamais proposés à la place d'un autre s'il y a un doute (mais libres d'être écrits). */
    double crude(int i) { return (role[i] & 8192) != 0 ? 1.0 : 0; }

    double elisionW = 1;
    private static final java.util.HashSet<String> ELIDENT = new java.util.HashSet<>(java.util.Arrays.asList("je", "le", "la", "de", "ne", "me", "te", "se", "que", "jusque", "lorsque", "puisque"));

    /** « qu' faire », « d' le » : impossible ; « je ai », « le avion » : presque toujours une erreur. */
    private double liaison(int prev, int i) {
        if (norms[i].isEmpty()) return 0;
        String p = words[prev];
        char c = norms[i].charAt(0);
        boolean voyelle = "aeiou".indexOf(c) >= 0;
        if (p.endsWith("'")) return voyelle || c == 'h' || c == 'y' ? 0 : 4;
        return voyelle && ELIDENT.contains(p) && (prev >= nMain || i >= nMain || find(prev, i) < 0) ? 1.2 : 0;
    }

    /** La grammaire seule (« ça » appelle « corrige »), en complément du modèle de phrases. */
    double accord(int i, int ctx) { return (role[i] & ctx & 4095) != 0 ? 1 : 0; }

    double bonus(int i, int ctx) {
        if (ctx == 0) return 0;
        double b = (role[i] & ctx & 4095) != 0 ? 0.8 : 0;
        int prev = (ctx >>> PREV) - 1;
        if (prev >= 0) {
            double g = pairW * pair(prev, i);
            b -= elisionW * liaison(prev, i);
            b = b > 0 && g > 0 ? Math.max(b, g) + 0.2 : b + g;
        }
        if (suite != null) for (int x : suite) if (x == i) b += 3;
        return b;
    }

    // ---------------------------------------------------------------- paires de mots

    private int[] pairStart = new int[0], pairNext = new int[0];
    private byte[] pairGain = new byte[0], pairCount = new byte[0];
    private int[] suite;      // fin attendue d'une expression figée (« à peu » → « près »)
    private static final String[][] FIGEES = {
            {"a peu", "près"}, {"tout de", "suite", "même"}, {"s'il vous", "plaît"}, {"s'il te", "plaît"}, {"tout a", "l'heure", "fait"},
            {"en train", "de", "d'"}, {"de temps", "en"}, {"il y", "a", "avait", "aura", "aurait"}, {"petit a", "petit"}, {"au fur", "et"},
            {"n'importe", "quoi", "qui", "quel", "quelle", "où", "comment"}, {"en ce", "moment"}, {"de toute", "façon"}, {"de toutes", "façons"},
            {"tout le", "monde"}, {"bien", "sûr"}, {"quand", "même"}, {"a cause", "de", "du", "des"}, {"grâce", "à", "au", "aux"}, {"parce", "que", "qu'il", "qu'elle", "qu'on"},
            {"il faudrait", "que", "qu'on"}, {"il faut", "que", "qu'on"}, {"bonne", "nuit", "année", "journée", "soirée"}, {"a côte", "de", "du"}, {"en même", "temps"}, {"du tout", "le"}};
    private final HashMap<String, int[]> figees = new HashMap<>();

    /** Paires de mots françaises : pour chaque mot, les suivants et leur affinité (log10, en vingtièmes). */
    public void loadPairs(InputStream in) throws Exception {
        java.io.DataInputStream r = new java.io.DataInputStream(new java.io.BufferedInputStream(in, 1 << 16));
        int nw = r.readInt(), np = r.readInt(), at = 0, last = -1;
        int[] st = new int[nMain + 1], nx = new int[np];
        byte[] g = new byte[np], ct = new byte[nMain + 1];
        for (int k = 0; k < nw; k++) {
            int w = last + 1 + var(r);
            for (int x = last + 1; x <= w; x++) st[x] = at;
            last = w;
            ct[w] = r.readByte();
            int m = var(r), v = -1;
            for (int j = 0; j < m; j++) { v += 1 + var(r); nx[at] = v; g[at++] = r.readByte(); }
        }
        for (int x = last + 1; x <= nMain; x++) st[x] = at;
        r.close();
        pairNext = nx;
        pairGain = g;
        pairCount = ct;
        pairStart = st;
        for (String[] f : FIGEES) {
            int[] l = new int[f.length - 1];
            for (int k = 1; k < f.length; k++) l[k - 1] = indexOf(f[k]);
            figees.put(norms2(f[0]), l);
        }
    }

    private static int var(java.io.DataInputStream r) throws Exception {
        int v = 0, sh = 0, b;
        do { b = r.readUnsignedByte(); v |= (b & 127) << sh; sh += 7; } while (b > 127);
        return v;
    }

    private static String norms2(String s) {
        int k = s.indexOf(' ');
        return k < 0 ? norm(s) : norm(s.substring(0, k)) + " " + norm(s.substring(k + 1));
    }

    private boolean hasPairs(int i) { return i >= 0 && i + 1 < pairStart.length && pairStart[i + 1] > pairStart[i]; }

    /** Affinité de b juste après a : > 0 si la suite est courante, < 0 si elle est étonnante, 0 si on ne sait pas. */
    double pair(int a, int b) {
        if (!hasPairs(a) || b >= nMain) return 0;
        int f = find(a, b);
        if (f >= 0) return pairGain[f] / 20.0;
        String w = words[b];
        int ap = w.indexOf('\'');
        if (ap > 0 && ap < w.length() - 1) { // « l'eau » : ce qui compte est « l' »
            Integer pre = exact.get(w.substring(0, ap + 1).toLowerCase(Locale.ROOT));
            if (pre != null && (f = find(a, pre)) >= 0) return Math.min(0.5, pairGain[f] / 20.0);
            return 0;
        }
        // jamais vue : étonnant seulement si les deux mots sont assez courants pour qu'on ait dû la voir
        double expected = pairCount[a] / 10.0 - cb[b] / 100.0;
        return -0.8 * Math.max(0, Math.min(1.6, expected - 2.3));
    }

    private int find(int a, int b) {
        int lo = pairStart[a], hi = pairStart[a + 1] - 1;
        while (lo <= hi) {
            int m = (lo + hi) >>> 1;
            if (pairNext[m] < b) lo = m + 1; else if (pairNext[m] > b) hi = m - 1; else return m;
        }
        return -1;
    }

    public boolean alsoName(int i) { return i >= 0 && i < n && (role[i] & PRENOM_POSSIBLE) != 0; }

    static final int APRES_VERBE = 8192;

    /** contexte() plus : le mot précédent est-il un verbe conjugué (et rien d'autre) ? */
    public int context(String before) {
        int c = contexte(before);
        int e = before.length();
        while (e > 0 && before.charAt(e - 1) == ' ') e--;
        int b = e;
        while (b > 0 && Character.isLetter(before.charAt(b - 1))) b--;
        int i = b < e ? indexOf(before.substring(b, e)) : -1;
        if (i >= 0 && (role[i] & 63) != 0 && (role[i] & 960) == 0) c |= APRES_VERBE;
        // le mot précédent entier (« j'ai », « peut-être »), sinon sans son élision
        while (b > 0 && (Character.isLetter(before.charAt(b - 1)) || before.charAt(b - 1) == '\'' || before.charAt(b - 1) == '-')) b--;
        String w = before.substring(b, e);
        if (e > 0 && before.charAt(e - 1) == '\'') { w = wordBack(before, e); b = e - w.length(); }
        int pi = w.isEmpty() ? -1 : indexOf(w);
        if (!hasPairs(pi) && w.indexOf('\'') > 0 && !w.endsWith("'")) pi = indexOf(w.substring(w.lastIndexOf('\'') + 1));
        if (hasPairs(pi) && pi + 1 < 1 << (31 - PREV)) c |= (pi + 1) << PREV;
        String two = null;
        int e2 = b;
        while (e2 > 0 && before.charAt(e2 - 1) == ' ') e2--;
        if (e2 < b) { String w0 = wordBack(before, e2); if (!w0.isEmpty()) two = norm(w0) + " " + norm(w); }
        suite = two == null ? null : figees.get(two);
        if (suite == null) suite = figees.get(norm(w));
        return c;
    }

    private static String wordBack(String s, int e) {
        int b = e;
        while (b > 0 && (Character.isLetter(s.charAt(b - 1)) || s.charAt(b - 1) == '\'')) b--;
        return s.substring(b, e);
    }

    /**
     * Ce qu'attend la grammaire après ce texte : personne du verbe après un pronom,
     * genre et nombre après un article, infinitif ou participe après certains verbes.
     */
    public static int contexte(String before) {
        String b = before.toLowerCase(Locale.ROOT).replace('’', '\'');
        int end = b.length();
        for (int tour = 0; tour < 3; tour++) {
            while (end > 0 && b.charAt(end - 1) == ' ') end--;
            int st = end;
            if (st > 0 && b.charAt(st - 1) == '\'') st--;
            while (st > 0 && (Character.isLetter(b.charAt(st - 1)) || b.charAt(st - 1) == '-')) st--;
            if (st == end) return 0;
            switch (b.substring(st, end)) {
                case "ne": case "n'": case "me": case "m'": case "te": case "t'": case "se": case "s'": case "y": case "en":
                    end = st;
                    continue; // on regarde plus loin : « tu ne me … »
                case "je": case "j'": return 1 | STRICT;
                case "tu": return 2 | STRICT;
                case "il": case "on": case "ça": return 4 | STRICT;
                case "elle": case "qui": case "c'": case "cela": return 4;
                case "nous": return 8;
                case "vous": return 16;
                case "ils": return 32 | STRICT;
                case "elles": return 32;
                case "le": case "un": case "ce": case "cet": case "du": case "au": case "mon": case "ton": case "son": return 64;
                case "la": case "une": case "cette": case "ma": case "ta": case "sa": return 128;
                case "l'": case "notre": case "votre": case "chaque": case "leur": return 64 | 128;
                case "les": case "des": case "ces": case "mes": case "tes": case "ses": case "aux": case "nos": case "vos":
                case "leurs": case "plusieurs": case "quelques": case "deux": case "trois": return 256 | 512;
                case "pour": case "sans": case "peux": case "peut": case "veux": case "veut": case "vais": case "vas": case "va":
                case "faut": case "dois": case "doit": case "allons": case "allez": case "vont": case "pouvez": case "voulez":
                case "pourrais": case "voudrais": case "aller": case "faire": return 1024;
                case "ai": case "as": case "a": case "avons": case "avez": case "ont": case "avait": case "avais": case "été": return 2048;
                default: return 0;
            }
        }
        return 0;
    }

    /** Lettres tapées, sans accents ; l'apostrophe et l'espace restent (ce sont peut-être des touches voisines). */
    static char[] raw(String typed) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == '\'' || c == '’') s.append('\'');
            else if (c == ' ') s.append(' ');
            else s.append(norm(String.valueOf(c)));
        }
        return s.toString().toCharArray();
    }

    /** Position du doigt pour chaque caractère de raw(typed) ; null si inconnue. */
    /** Ce que ce mot a coûté en fautes de frappe, sans sa fréquence ni le contexte donné à fuzzy(). */
    double fautes(Cand c, int ctx) { return Math.max(0, c.cost - cost(c.idx) / 100.0 + bonus(c.idx, ctx) - (c.kind == 3 ? crude(c.idx) : 0)); }

    static float[][] places(String typed, float[][] taps, float[][] centers) {
        ArrayList<float[]> l = new ArrayList<>();
        boolean ok = taps != null && taps.length == typed.length();
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            int k = c == '\'' || c == '’' || c == ' ' ? 1 : norm(String.valueOf(c)).length();
            for (int j = 0; j < k; j++) l.add(ok ? taps[i] : null);
        }
        return l.toArray(new float[0][]);
    }

    /** Coût (-log10) d'un mot inconnu, d'après ses enchaînements de lettres : « pzjw » coûte bien plus cher que « zorglub ». */
    double novel(String nm) {
        double c = 2.6;
        int prev = 26;
        for (int k = 0; k <= nm.length(); k++) {
            int x = k < nm.length() ? nm.charAt(k) - 'a' : 26;
            if (x < 0 || x > 26) { prev = 26; continue; }
            c += big[prev][x];
            prev = x;
        }
        return c;
    }

    private static final double EXTRA = 2.3, MISSING = 2.1, SWAP = 1.4, FAR = 3.0;

    /** Coût de la touche visée c quand le doigt a fait t au point p. */
    private static double sub(char t, float[] p, int c, float[][] centers) {
        if (t - 'a' == c) return 0;
        if (t == ' ') {
            if (p == null || centers == null || Float.isNaN(centers[c][0])) return "cvbnx".indexOf('a' + c) >= 0 ? 1.7 : FAR;
            // barre d'espace, point ou virgule : juste sous la dernière rangée
            float dx = p[0] - centers[c][0], dy = p[1] - centers[c][1], bas = p[1] - centers['n' - 'a'][1] - 1;
            double d2 = dx * dx + dy * dy;
            return d2 > 2.6 ? FAR : Math.min(FAR, 0.5 + 1.1 * Math.max(0, d2 - bas * bas));
        }
        int ti = t - 'a';
        boolean own = ti >= 0 && ti < 26 && centers != null && !Float.isNaN(centers[ti][0]);
        if (p == null) {
            if (!own) return FAR;
            p = centers[ti];
        }
        if (centers == null || Float.isNaN(centers[c][0])) return FAR;
        float dx = p[0] - centers[c][0], dy = p[1] - centers[c][1];
        double d2 = dx * dx + dy * dy, d0 = 0;
        if (own) {
            float ex = p[0] - centers[ti][0], ey = p[1] - centers[ti][1];
            d0 = ex * ex + ey * ey;
        }
        if (d2 > 2.6) return FAR;
        return Math.min(FAR, 0.5 + 1.1 * Math.max(0, d2 - d0));
    }

    /** Mots les plus probables pour cette suite de touches ; coût total = fréquence + fautes. */
    List<Cand> fuzzy(char[] t, float[][] pos, float[][] centers, double budget, int max, int ctx) {
        ArrayList<Cand> best = new ArrayList<>();
        int L = t.length;
        if (L == 0 || L > 40 || budget <= 0) return best;
        double[][] sc = new double[L][26];
        double[] ex = new double[L];
        for (int j = 0; j < L; j++) {
            for (int c = 0; c < 26; c++) sc[j][c] = sub(t[j], pos == null ? null : pos[j], c, centers) + (j == 0 && t[0] != '\'' && t[0] - 'a' != c ? 0.2 : 0);
            ex[j] = t[j] == '\'' ? (j == 0 ? 2.0 : 0.9) : t[j] == ' ' ? 1.7 : j > 0 && t[j] == t[j - 1] ? 0.9 : j > 1 && t[j - 1] == ' ' && t[j] == t[j - 2] ? 0.9 : EXTRA;
        }
        int maxD = L + 4;
        double[][] D = new double[maxD + 2][L + 1];
        for (int j = 1; j <= L; j++) D[0][j] = D[0][j - 1] + ex[j - 1];
        double worst = 1e9; // coût total du dernier retenu
        int valid = 0;      // lignes de D calculées et utilisables
        int dead = Integer.MAX_VALUE; // au-delà de ce préfixe, tout dépasse le budget
        for (int k = 0; k < byNorm.length; k++) {
            int com = lcp[k];
            if (com >= dead) continue;
            dead = Integer.MAX_VALUE;
            int i = byNorm[k];
            String nm = norms[i];
            int W = nm.length();
            int from = Math.min(com, valid);
            valid = from;
            int stop = Math.min(W, maxD);
            boolean cut = false;
            for (int d = from + 1; d <= stop; d++) {
                if (row(D, d, nm, t, sc, ex, L) > budget) { dead = d; cut = true; valid = d; break; }
                valid = d;
            }
            if (cut || W > maxD || W == 0) continue;
            worst = keep(best, i, D[W][L], budget, max, worst, ctx, nm, t);
        }
        for (int i = nMain; i < n; i++) {
            if (cb[i] >= 2000 || norms[i].length() > maxD || norms[i].isEmpty()) continue;
            boolean cut = false;
            for (int d = 1; d <= norms[i].length() && !cut; d++) cut = row(D, d, norms[i], t, sc, ex, L) > budget;
            if (!cut) worst = keep(best, i, D[norms[i].length()][L], budget, max, worst, ctx, norms[i], t);
        }
        return best;
    }

    private static double row(double[][] D, int d, String nm, char[] t, double[][] sc, double[] ex, int L) {
        int c = nm.charAt(d - 1) - 'a';
        if (c < 0 || c >= 26) return 1e9;
        double miss = d > 1 && nm.charAt(d - 2) == nm.charAt(d - 1) ? 0.9 : MISSING;
        double[] A = D[d - 1], R = D[d];
        R[0] = A[0] + miss + (d == 1 ? 0.3 : 0);
        double min = R[0];
        for (int j = 1; j <= L; j++) {
            double v = Math.min(A[j - 1] + sc[j - 1][c], Math.min(A[j] + miss, R[j - 1] + ex[j - 1]));
            if (d > 1 && j > 1 && t[j - 1] == nm.charAt(d - 2) && t[j - 2] == nm.charAt(d - 1) && t[j - 1] != t[j - 2])
                v = Math.min(v, D[d - 2][j - 2] + SWAP);
            R[j] = v;
            if (v < min) min = v;
        }
        return min;
    }

    private double keep(ArrayList<Cand> best, int i, double edit, double budget, int max, double worst, int ctx, String nm, char[] t) {
        if (edit > budget) return worst;
        double c = cost(i) / 100.0 + edit - bonus(i, ctx) + (edit > 0.01 ? crude(i) : 0);
        if (c >= worst) return worst;
        int kind = edit > 0.01 ? 3 : 1;
        int p = best.size();
        while (p > 0 && best.get(p - 1).cost > c) p--;
        best.add(p, new Cand(words[i], i, c, kind));
        if (best.size() > max) best.remove(best.size() - 1);
        return best.size() == max ? best.get(max - 1).cost : 1e9;
    }

    /** Résultat d'une correction. merge : le mot précédent est repris aussi (« met fre » → « mettre »). */
    public static final class Fix {
        public final String out;
        public final boolean merge;
        int repris; // caractères déjà écrits à remplacer aussi
        Fix(String out, boolean merge) { this.out = out; this.merge = merge; }
        Fix(String out, int repris) { this(out, repris > 0); this.repris = repris; }
        @Override public String toString() { return out + (merge ? " (recollé)" : ""); }
    }

    /** Plus le mot est long, plus on peut accepter de fautes. */
    private static double maxEdit(String nm) { return Math.max(5.2, Math.min(8, 0.72 * nm.length())); }

    static String core(String low) {
        int a = 0, b = low.length();
        while (a < b && low.charAt(a) == '\'') a++;
        while (b > a && low.charAt(b - 1) == '\'') b--;
        return low.substring(a, b);
    }

    /** Coût d'avoir vraiment voulu écrire ce qui est tapé. */
    private double literal(String low, int ctx) {
        String c = core(low);
        double q = (low.startsWith("'") ? 2.0 : 0) + (low.length() > 1 && low.endsWith("'") ? 1.0 : 0);
        Integer i = exact.get(c);
        return q + (i != null ? cost(i) / 100.0 - bonus(i, ctx) : novel(norm(c)));
    }

    private Cand one(String low, float[][] pos, float[][] centers, double budget, int ctx) {
        List<Cand> l = fuzzy(raw(low), pos, centers, budget, 1, ctx);
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * Correction automatique de typed, ou null s'il faut le laisser.
     * prev : mot tapé juste avant (une seule espace entre les deux) ou null ;
     * level 1 = douce, 2 = forte ; manualCap : la majuscule a été demandée (sans doute un nom propre).
     */
    public Fix correct(String typed, float[][] taps, float[][] centers, int ctx, String prev, int level, boolean manualCap) {
        if (level <= 0 || typed.isEmpty()) return null;
        String low = typed.toLowerCase(Locale.ROOT).replace('’', '\'');
        String nm = norm(low), core = core(low);
        if (nm.isEmpty() || low.length() > 40) return null;
        for (int i = 0; i < low.length(); i++) if (!Character.isLetter(low.charAt(i)) && low.charAt(i) != '\'' && low.charAt(i) != '-') return null;
        double easy = level >= 2 ? 0.5 : 0;
        int ti = indexOf(low);
        boolean known = ti >= 0;
        double lit = literal(low, ctx);

        // accents et apostrophes oubliés
        Integer same = bestByNorm.get(nm);
        if (same != null && !low.startsWith("'") && !low.endsWith("'")) {
            if (!known) return new Fix(words[same], false);
            if (same != ti) {
                boolean apos = words[same].indexOf('\'') >= 0 && low.indexOf('\'') < 0;
                if (cost(ti) - cost(same) > (apos ? 120 : 70) && low.equals(nm) && bonus(same, ctx) >= bonus(ti, ctx) - 0.5) return new Fix(words[same], false);
            }
        }

        // mot recollé avec le précédent
        if (prev != null && prev.length() >= 2 && nm.length() <= 5 && !low.contains("'")) {
            String pl = prev.toLowerCase(Locale.ROOT);
            int pi = indexOf(pl);
            boolean odd = !known && !exact.containsKey(core) || cost(Math.max(ti, 0)) > 480 || pi < 0;
            if (odd && prev.length() + low.length() <= 24) {
                String j = pl + " " + low;
                float[][] pos = new float[raw(j).length][];
                float[][] cur = places(typed, taps, centers);
                System.arraycopy(cur, 0, pos, pos.length - cur.length, cur.length);
                Cand c = one(j, pos, centers, 6.0, 0);
                if (c != null) {
                    double sep = literal(pl, 0);
                    if (pi < 0) { Cand a = one(pl, null, centers, 5.0, 0); if (a != null) sep = Math.min(sep, a.cost); }
                    Cand b = one(low, cur, centers, 5.0, ctx);
                    sep += b == null ? lit : Math.min(lit, b.cost);
                    if (c.cost + 1.1 - easy < sep) return new Fix(c.w, true);
                }
            }
        }

        if (known) {
            String w = words[ti];
            // homophones que la grammaire tranche : « je suis a » → « à », « il ma dit » → « m'a »
            if (low.equals("a") && (ctx & APRES_VERBE) != 0) return new Fix("à", false);
            if ((ctx & (32 | STRICT)) == (32 | STRICT) && (low.equals("on") || low.equals("son"))) return new Fix(low.equals("on") ? "ont" : "sont", false);
            if ((ctx & 4) != 0 && (low.equals("ma") || low.equals("ta"))) return new Fix(low.charAt(0) + "'a", false);
            // « ou » / « où », « la » / « là », « mange » / « mangé » : le mot d'avant tranche
            if (low.equals(nm) && ctx != 0) {
                int bi = ti;
                double bb = lit - (low.equals("a") ? 1.4 : 0.8);
                for (int k = lowerBound(nm); k < byNorm.length && norms[byNorm[k]].equals(nm); k++) {
                    int i = byNorm[k];
                    double c = cost(i) / 100.0 - bonus(i, ctx) + (words[i].indexOf('\'') >= 0 ? 0.4 : 0);
                    if (i != ti && c < bb) { bb = c; bi = i; }
                }
                if (bi != ti) return new Fix(words[bi], false);
            }
            // mot connu mais rare, touche voisine d'un mot bien plus courant : « led » → « les »
            // ou forme impossible après le pronom : « ça corrigez » → « ça corrige »
            boolean faux = (role[ti] & 63) != 0 && (role[ti] & ~63 & 4095) == 0 && impossible(ti, ctx);
            if (faux) lit += 3.0;
            if (nm.length() >= 2 && !manualCap && ti < nMain && lit > 3.6) {
                for (Cand c : fuzzy(raw(low), places(typed, taps, centers), centers, Math.min(faux ? 3.4 : 2.4, lit - 1.5), faux ? 12 : 4, ctx)) {
                    if (norms[c.idx].equals(nm) || !faux && norms[c.idx].length() != nm.length()) continue;
                    if (faux && (role[c.idx] & ctx & 63) == 0) continue;
                    if (c.cost + (faux ? 0.8 : 1.3) - easy < lit) return new Fix(c.w, false);
                    break;
                }
            }
            return !w.equals(w.toLowerCase(Locale.ROOT)) ? new Fix(w, false) : null; // majuscule d'un nom propre
        }

        double budget = manualCap ? 1.9 : Math.min(maxEdit(nm), lit - 1.0);
        float[][] pos = places(typed, taps, centers);
        Cand c = one(low, pos, centers, budget, ctx);
        double bc = c == null ? 1e9 : c.cost;
        String out = c == null ? null : c.w;

        // espace oubliée, ou remplacée par la touche d'à côté (« correctio'automatique »)
        if (nm.length() >= 4 && !manualCap && bc > 5.2) {
            for (int k = 1; k < low.length(); k++) {
                char ch = low.charAt(k);
                for (int eat = 0; eat <= 1; eat++) {
                    if (eat == 1 && (ch == '-' || "cvbn'".indexOf(ch) < 0 || k + 1 >= low.length())) continue;
                    if (ch == '-' || low.charAt(k - 1) == '-') continue;
                    String a = low.substring(0, k), b = low.substring(k + eat);
                    Integer ia = piece(a), ib = piece(b);
                    if (ia == null && ib == null) continue;
                    double cost = eat == 1 ? 1.7 : ia != null && ib != null ? 1.2 : 2.1;
                    String wa, wb;
                    double lim = Math.min(bc, lit - 1.0 + easy) - 0.1 - cost;
                    if (ia != null) { wa = words[ia]; cost += cost(ia) / 100.0; }
                    else {
                        if (a.length() < 4 || pos.length != low.length()) continue;
                        double rest = lim - cost(ib) / 100.0;
                        Cand x = one(a, Arrays.copyOfRange(pos, 0, k), centers, Math.min(5, rest - 1.5), ctx);
                        if (x == null) continue;
                        wa = x.w; cost += x.cost;
                    }
                    if (ib != null) { wb = words[ib]; cost += cost(ib) / 100.0; }
                    else {
                        if (b.length() < 4 || pos.length != low.length()) continue;
                        double rest = lim - cost(ia) / 100.0;
                        Cand x = one(b, Arrays.copyOfRange(pos, k + eat, pos.length), centers, Math.min(5, rest - 1.5), 0);
                        if (x == null) continue;
                        wb = x.w; cost += x.cost;
                    }
                    if (cost + 0.1 < bc && cost + 1.0 - easy < lit) { bc = cost; out = wa + (wa.endsWith("'") ? "" : " ") + wb; }
                }
            }
        }
        if (out == null || out.equals(typed)) return null;
        double margin = manualCap ? 1.0 : low.startsWith("'") ? 0.4 : 0.5;
        return bc + margin - easy < lit ? new Fix(out, false) : null;
    }

    /** Un mot déjà écrit, gardé pour être revu quand on connaît le suivant. */
    public static final class Past {
        public final String raw, out;
        final float[][] taps;
        final int ctx;
        final List<Cand> swiped;
        public Past(String raw, String out, float[][] taps, int ctx, List<Cand> swiped) {
            this.raw = raw; this.out = out; this.taps = taps; this.ctx = ctx; this.swiped = swiped;
        }
    }

    /** Après « tu », « ils »… : verbe à une autre personne, ou « on » pour « ont ». */
    private boolean impossible(int i, int ctx) {
        if ((ctx & STRICT) == 0) return false;
        if ((ctx & 32) != 0 && (words[i].equals("on") || words[i].equals("son"))) return true;
        return (role[i] & 63) != 0 && (role[i] & ctx & 63) == 0 && (role[i] & 1024) == 0;
    }

    /** Le mot suivant (next) rend-il un autre choix bien meilleur pour a ? Renvoie ce mot, ou null. */
    public String revise(Past a, String next, float[][] centers, int level) {
        int ni = indexOf(next);
        if (level <= 0 || ni < 0 || a.out.indexOf(' ') >= 0) return null;
        String cur = a.out.toLowerCase(Locale.ROOT);
        double w = a.swiped != null ? 0.8 : 1, best = 1e9, now = 1e9;
        int bi = -1;
        boolean sure = a.swiped == null && known(a.raw) && cost(indexOf(a.raw)) < 400;
        List<Cand> l;
        if (a.swiped != null) l = a.swiped;
        else {
            String low = a.raw.toLowerCase(Locale.ROOT), nm = norm(low);
            if (nm.isEmpty() || low.indexOf('\'') == 0) return null;
            l = new ArrayList<>(fuzzy(raw(low), places(a.raw, a.taps, centers), centers, 3.0, 12, a.ctx));
            for (Cand c : l) if (c.kind == 1 && !c.w.equalsIgnoreCase(low)) c.cost += low.equals(nm) ? 0.3 : 2;
        }
        for (Cand c : l) {
            double g = pair(c.idx, ni), v = c.cost - w * pairW * g;
            if (sure && !norms[c.idx].equals(norm(a.raw))) v += 1.5; // tapé juste et courant : il faut une très bonne raison
            // « a changé », « à changer »
            if (c.w.equals("a") && (role[ni] & 2048) != 0 && (role[ni] & 1024) == 0) v -= 1.2;
            if (c.w.equals("à") && (role[ni] & 1024) != 0) v -= 1.2;
            if (impossible(c.idx, a.ctx)) v += 3; // « tu a », « ils on »
            if (c.w.equalsIgnoreCase(cur)) now = Math.min(now, v);
            else if (g > (c.w.equals("où") ? 0.1 : 0.3) && v < best) { best = v; bi = c.idx; }
        }
        if (bi < 0) return null;
        if (now > 1e8) {
            int ci = indexOf(cur);
            if (ci < 0 || a.swiped != null) return null;
            now = cost(ci) / 100.0 - bonus(ci, a.ctx) - pairW * pair(ci, ni) + (impossible(ci, a.ctx) ? 3 : 0);
        }
        boolean accent = norms[bi].equals(norm(cur));
        return best + (a.swiped != null ? 0.7 : accent ? (words[bi].equals("où") ? 0.2 : 0.6) : 1.2) < now ? words[bi] : null;
    }

    private static final String[][] EXPRESSIONS = {
            {"a peu près", "à peu près"}, {"tout a fait", "tout à fait"}, {"a demain", "à demain"}, {"a bientôt", "à bientôt"}, {"a plus", "à plus"},
            {"a côté", "à côté"}, {"petit a petit", "petit à petit"}, {"a cause", "à cause"}, {"a partir", "à partir"}, {"a midi", "à midi"},
            {"sa va", "ça va"}, {"sa marche", "ça marche"}, {"sa fait", "ça fait"}, {"sa sera", "ça sera"}, {"sa serait", "ça serait"}, {"sa vient", "ça vient"},
            {"la bas", "là-bas"}, {"peut être que", "peut-être que"}, {"quant même", "quand même"}, {"comme même", "quand même"}};

    /** Expressions qui se voient à leur dernier mot : {ce qu'il faut remplacer, par quoi}, ou null. text finit par ce mot. */
    public static String[] expression(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        for (String[] e : EXPRESSIONS)
            if (low.endsWith(e[0]) && !e[0].equals(e[1])) {
                int at = low.length() - e[0].length();
                if (at > 0 && !Character.isWhitespace(low.charAt(at - 1))) continue;
                if (e[0].equals("a plus") || e[0].startsWith("a c") || e[0].equals("a partir")) { // « il a plus », « elle a causé »
                    int c = contexte(low.substring(0, at));
                    if (c != 0) continue;
                    if (at > 0 && e[0].equals("a plus")) continue;
                }
                String was = text.substring(at), now = e[1];
                if (Character.isUpperCase(was.charAt(0))) now = now.substring(0, 1).toUpperCase(Locale.FRENCH) + now.substring(1);
                return new String[]{was, now};
            }
        return null;
    }

    /** Morceau crédible d'un mot à couper en deux. */
    Integer piece(String s) {
        if (s.length() == 1 && !s.equals("a") && !s.equals("à") && !s.equals("y")) return null;
        Integer i = exact.get(s);
        if (i == null) i = bestByNorm.get(s);
        if (i == null || cost(i) > (s.length() <= 2 ? 330 : s.length() == 3 ? 420 : 560)) return null;
        return i;
    }

    private static void put(HashMap<String, Cand> seen, Cand c) {
        Cand o = seen.get(c.w);
        if (o == null || c.cost < o.cost) seen.put(c.w, c);
    }

    private int lowerBound(String key) {
        int lo = 0, hi = byNorm.length;
        while (lo < hi) {
            int m = (lo + hi) >>> 1;
            if (norms[byNorm[m]].compareTo(key) < 0) lo = m + 1; else hi = m;
        }
        return lo;
    }

    // ---------------------------------------------------------------- T9

    public List<String> t9(String code, int max) { return t9(code, max, 0); }

    public List<String> t9(String code, int max, int ctx) { return noms(t9Cands(code, ctx), max); }

    static List<String> noms(List<Cand> c, int max) {
        ArrayList<String> out = new ArrayList<>();
        for (Cand x : c) {
            if (!out.contains(x.w)) out.add(x.w);
            if (out.size() >= max) break;
        }
        return out;
    }

    /** Les mots possibles pour ces touches, sans tenir compte de la phrase. */
    public List<Cand> t9c(String code, int max) {
        List<Cand> c = t9Cands(code, 0);
        return c.size() > max ? c.subList(0, max) : c;
    }

    private List<Cand> t9Cands(String code, int ctx) {
        int lo = 0, hi = byT9.length;
        while (lo < hi) {
            int m = (lo + hi) >>> 1;
            if (t9[byT9[m]].compareTo(code) < 0) lo = m + 1; else hi = m;
        }
        ArrayList<Cand> c = new ArrayList<>();
        for (int k = lo, s = 0; k < byT9.length && s < 60000; k++, s++) {
            int i = byT9[k];
            if (!t9[i].startsWith(code)) break;
            addT9(c, i, code, ctx);
        }
        for (int i = nMain; i < n; i++) if (cb[i] < 2000 && t9[i].startsWith(code)) addT9(c, i, code, ctx);
        c.sort((a, b) -> Double.compare(a.cost, b.cost));
        return c;
    }

    /** Ajoute les mots qui font exactement ce code, avec un surcoût. */
    void t9Exact(String code, double plus, List<Cand> r) {
        int lo = 0, hi = byT9.length;
        while (lo < hi) {
            int m = (lo + hi) >>> 1;
            if (t9[byT9[m]].compareTo(code) < 0) lo = m + 1; else hi = m;
        }
        for (int k = lo; k < byT9.length && t9[byT9[k]].equals(code); k++) r.add(new Cand(words[byT9[k]], byT9[k], cost(byT9[k]) / 100.0 + plus + crude(byT9[k]), 3));
        for (int i = nMain; i < n; i++) if (cb[i] < 2000 && t9[i].equals(code)) r.add(new Cand(words[i], i, cost(i) / 100.0 + plus, 3));
    }

    private void addT9(ArrayList<Cand> c, int i, String code, int ctx) {
        int extra = t9[i].length() - code.length();
        double cost = cost(i) / 100.0 - bonus(i, ctx) + (extra == 0 ? 0 : 1.2 + 0.25 * extra);
        c.add(new Cand(words[i], i, cost, extra == 0 ? 0 : 2));
    }
}
