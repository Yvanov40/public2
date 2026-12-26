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
    int[] usage = new int[0];
    int n, nMain;

    final HashMap<String, Integer> exact = new HashMap<>();
    final HashMap<String, Integer> bestByNorm = new HashMap<>(); // forme normalisée -> mot le plus fréquent
    int[] byNorm;            // indices triés par forme normalisée
    int[][] buckets;         // [première*26+dernière] -> indices
    int[][] byLen;           // longueur normalisée -> indices
    int[] byT9;              // indices triés par code T9
    String[] t9;             // code T9 par indice

    /** Mots tapés mais pas encore connus : appris à la 2e fois. */
    final HashMap<String, Integer> pending = new HashMap<>();
    private boolean dirty;

    public int size() { return n; }
    public String word(int i) { return words[i]; }

    // ---------------------------------------------------------------- chargement

    /** Charge un ou plusieurs fichiers « mot\tcentibels ». penalty s'ajoute aux fréquences du fichier. */
    public void load(InputStream[] files, int[] penalty) throws Exception {
        HashMap<String, Integer> pos = new HashMap<>(160000);
        ArrayList<String> ws = new ArrayList<>(130000);
        ArrayList<Short> cs = new ArrayList<>(130000);
        for (int f = 0; f < files.length; f++) {
            BufferedReader r = new BufferedReader(new InputStreamReader(files[f], StandardCharsets.UTF_8), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                int t = line.indexOf('\t');
                if (t <= 0) continue;
                String w = line.substring(0, t);
                int c = Integer.parseInt(line.substring(t + 1).trim()) + penalty[f];
                Integer p = pos.get(w);
                if (p != null) {
                    if (c < cs.get(p)) cs.set(p, (short) c);
                } else {
                    pos.put(w, ws.size());
                    ws.add(w);
                    cs.add((short) c);
                }
            }
            r.close();
        }
        n = nMain = ws.size();
        int cap = n + 512;
        words = new String[cap];
        norms = new String[cap];
        cb = new short[cap];
        usage = new int[cap];
        for (int i = 0; i < n; i++) {
            words[i] = ws.get(i);
            norms[i] = norm(words[i]);
            cb[i] = cs.get(i);
            exact.put(words[i], i);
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

        int[] cnt = new int[26 * 26];
        int[] lcnt = new int[40];
        for (int i = 0; i < nMain; i++) {
            int k = bucket(norms[i]);
            if (k >= 0) cnt[k]++;
            int L = Math.min(norms[i].length(), 39);
            lcnt[L]++;
        }
        buckets = new int[26 * 26][];
        for (int k = 0; k < cnt.length; k++) buckets[k] = new int[cnt[k]];
        byLen = new int[40][];
        for (int L = 0; L < 40; L++) byLen[L] = new int[lcnt[L]];
        Arrays.fill(cnt, 0);
        Arrays.fill(lcnt, 0);
        for (int i = 0; i < nMain; i++) {
            int k = bucket(norms[i]);
            if (k >= 0) buckets[k][cnt[k]++] = i;
            int L = Math.min(norms[i].length(), 39);
            byLen[L][lcnt[L]++] = i;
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
        if (u > 0) c -= Math.min(220, 45 * (Math.log(1 + u) / Math.log(2)));
        return c;
    }

    public boolean known(String w) {
        return w != null && (exact.containsKey(w) || exact.containsKey(w.toLowerCase(Locale.ROOT)));
    }

    public int indexOf(String w) {
        Integer i = exact.get(w);
        if (i == null) i = exact.get(w.toLowerCase(Locale.ROOT));
        return i == null ? -1 : i;
    }

    /** Le mot vient d'être écrit. force : ajouté tout de suite s'il est inconnu. */
    public synchronized void used(String w, boolean force) {
        if (w == null) return;
        w = w.toLowerCase(Locale.ROOT);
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
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length < 2) continue;
                int c = Integer.parseInt(p[1]);
                Integer i = exact.get(p[0]);
                if (p.length >= 3 && p[2].equals("p")) { pending.put(p[0], c); continue; }
                if (i == null) i = addExtra(p[0], 430);
                usage[i] = c;
            }
        } catch (Exception ignored) {
        }
        dirty = false;
    }

    public synchronized void saveUser(File f) {
        if (!dirty) return;
        // fichier provisoire puis renommage : jamais de fichier à moitié écrit si l'appli est coupée
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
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
        String low = typed.toLowerCase(Locale.ROOT);
        String tn = norm(low);
        ArrayList<Cand> out = new ArrayList<>();
        if (tn.isEmpty()) return out;
        HashMap<String, Cand> seen = new HashMap<>();
        boolean tapsOk = taps != null && taps.length == tn.length() && centers != null;

        // 1. même forme sans accents (accents retrouvés) et complétions
        int lo = lowerBound(tn), scanned = 0;
        for (int k = lo; k < byNorm.length && scanned < 60000; k++, scanned++) {
            int i = byNorm[k];
            if (!norms[i].startsWith(tn)) break;
            consider(i, tn, low, tapsOk ? taps : null, centers, freqW, seen);
        }
        for (int i = nMain; i < n; i++) if (cb[i] < 2000 && norms[i].startsWith(tn)) consider(i, tn, low, tapsOk ? taps : null, centers, freqW, seen);

        // 2. corrections de proximité (même longueur)
        int L = tn.length();
        if (tapsOk && L >= 2 && L < 40) {
            for (int i : byLen[L]) proximity(i, tn, taps, centers, freqW, seen);
            for (int i = nMain; i < n; i++) if (cb[i] < 2000 && norms[i].length() == L) proximity(i, tn, taps, centers, freqW, seen);
        }
        // 3. une lettre en trop, en moins ou inversée (mots inconnus seulement)
        if (L >= 3 && !exact.containsKey(low)) edits(tn, freqW, seen);
        out.addAll(seen.values());
        out.sort((a, b) -> Double.compare(a.cost, b.cost));
        if (out.size() > max) return new ArrayList<>(out.subList(0, max));
        return out;
    }

    private void consider(int i, String tn, String low, float[][] taps, float[][] centers, double freqW, HashMap<String, Cand> seen) {
        String nm = norms[i];
        double c = freqW * cost(i) / 100.0;
        int kind;
        if (nm.length() == tn.length()) {
            if (words[i].equals(low)) { kind = 0; c -= 0.4; }
            else { kind = 1; c += 0.15; }
        } else {
            kind = 2;
            c += 0.9 + 0.12 * (nm.length() - tn.length());
        }
        put(seen, new Cand(words[i], i, c, kind));
    }

    private void proximity(int i, String tn, float[][] taps, float[][] centers, double freqW, HashMap<String, Cand> seen) {
        String nm = norms[i];
        double sp = 0;
        int diff = 0;
        for (int k = 0; k < nm.length(); k++) {
            char a = nm.charAt(k);
            if (a == tn.charAt(k)) continue;
            int ci = a - 'a';
            if (ci < 0 || ci >= 26 || Float.isNaN(centers[ci][0])) return;
            float dx = taps[k][0] - centers[ci][0], dy = taps[k][1] - centers[ci][1];
            double d2 = dx * dx + dy * dy;
            if (d2 > 1.45 * 1.45) return;
            int ti = tn.charAt(k) - 'a';
            double d0 = 0;
            if (ti >= 0 && ti < 26 && !Float.isNaN(centers[ti][0])) {
                float ex = taps[k][0] - centers[ti][0], ey = taps[k][1] - centers[ti][1];
                d0 = ex * ex + ey * ey;
            }
            sp += Math.max(0, d2 - d0);
            if (++diff > 2) return;
        }
        if (diff == 0) return;
        double c = freqW * cost(i) / 100.0 + 1.0 + 2.2 * sp;
        put(seen, new Cand(words[i], i, c, 3));
    }

    private void edits(String tn, double freqW, HashMap<String, Cand> seen) {
        int L = tn.length();
        StringBuilder b = new StringBuilder(L + 1);
        for (int i = 0; i < L; i++) { // suppression
            b.setLength(0);
            b.append(tn, 0, i).append(tn, i + 1, L);
            edit(b.toString(), freqW, seen, 1.7);
        }
        for (int i = 0; i + 1 < L; i++) { // inversion
            b.setLength(0);
            b.append(tn);
            char c = b.charAt(i);
            b.setCharAt(i, b.charAt(i + 1));
            b.setCharAt(i + 1, c);
            edit(b.toString(), freqW, seen, 1.3);
        }
        for (int i = 0; i <= L; i++) { // insertion
            for (char c = 'a'; c <= 'z'; c++) {
                b.setLength(0);
                b.append(tn, 0, i).append(c).append(tn, i, L);
                edit(b.toString(), freqW, seen, 1.9);
            }
        }
    }

    private void edit(String nm, double freqW, HashMap<String, Cand> seen, double pen) {
        Integer i = bestByNorm.get(nm);
        if (i == null) return;
        put(seen, new Cand(words[i], i, freqW * cost(i) / 100.0 + pen, 3));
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

    /**
     * Correction automatique : renvoie le mot à mettre à la place de typed, ou null.
     * level 1 = doux (mots inconnus et accents évidents), 2 = fort.
     */
    public String autocorrect(String typed, List<Cand> cands, int level) {
        if (level <= 0 || cands == null || cands.isEmpty() || typed.length() < 1) return null;
        String low = typed.toLowerCase(Locale.ROOT);
        Cand best = null;
        for (Cand c : cands) if (c.kind != 2) { best = c; break; }
        if (best == null || best.w.equals(low)) return null;
        int ti = indexOf(low);
        if (ti >= 0) {
            // mot connu : on ne change que pour des accents bien plus fréquents (ou en mode fort)
            // (et des apostrophes encore plus nettes : « quelle » reste, « dune » devient « d'une »)
            boolean apos = best.w.indexOf('\'') >= 0 && low.indexOf('\'') < 0;
            if (best.kind == 1 && cost(ti) - cost(best.idx) > (apos ? 120 : 70)) return best.w;
            if (level >= 2 && best.kind == 3 && cost(ti) - cost(best.idx) > 250 && typed.length() > 2) return best.w;
            return null;
        }
        if (best.kind == 1) return best.w;
        if (typed.length() < 2) return null;
        if (best.kind == 3 && (level >= 2 || best.cost < 8.5)) return best.w;
        return null;
    }

    // ---------------------------------------------------------------- T9

    public List<String> t9(String code, int max) {
        ArrayList<int[]> found = new ArrayList<>();
        int lo = 0, hi = byT9.length;
        while (lo < hi) {
            int m = (lo + hi) >>> 1;
            if (t9[byT9[m]].compareTo(code) < 0) lo = m + 1; else hi = m;
        }
        ArrayList<Cand> c = new ArrayList<>();
        for (int k = lo, s = 0; k < byT9.length && s < 60000; k++, s++) {
            int i = byT9[k];
            if (!t9[i].startsWith(code)) break;
            addT9(c, i, code);
        }
        for (int i = nMain; i < n; i++) if (cb[i] < 2000 && t9[i].startsWith(code)) addT9(c, i, code);
        c.sort((a, b) -> Double.compare(a.cost, b.cost));
        ArrayList<String> out = new ArrayList<>();
        for (Cand x : c) {
            if (!out.contains(x.w)) out.add(x.w);
            if (out.size() >= max) break;
        }
        return out;
    }

    private void addT9(ArrayList<Cand> c, int i, String code) {
        int extra = t9[i].length() - code.length();
        double cost = cost(i) / 100.0 + (extra == 0 ? 0 : 1.2 + 0.25 * extra);
        c.add(new Cand(words[i], i, cost, extra == 0 ? 0 : 2));
    }
}
