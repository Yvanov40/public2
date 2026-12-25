package fr.minilauncher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Écriture en glissant : retrouve le mot dont le tracé idéal (de touche en touche) ressemble le plus
 * à celui du doigt. Tout se passe sur le téléphone. Deux vocabulaires : les mots proposés par le
 * panneau (applis, contacts…), prioritaires, et les mots français courants, du plus au moins fréquent.
 * Distances en largeurs de touche.
 */
final class Swipe {

    private static final int N = 40;          // points gardés du tracé
    private static final float REACH = 1.35f; // écart permis au départ et à l'arrivée

    static final class Word {
        final String text;
        final byte[] keys;  // lettres sans accent, répétitions fondues
        final float prior;  // pénalité de rareté

        Word(String text, byte[] keys, float prior) {
            this.text = text;
            this.keys = keys;
            this.prior = prior;
        }
    }

    /** Un mot possible ; plus {@code cost} est petit, mieux il va. */
    static final class Guess {
        final String text;
        final float cost;
        final boolean own;

        Guess(String text, float cost, boolean own) {
            this.text = text;
            this.cost = cost;
            this.own = own;
        }
    }

    private static volatile List<Word> common; // mots français, chargés une fois

    private final float[] kx, ky; // centre des 26 touches
    private volatile List<Word> own = new ArrayList<>();
    private volatile List<String> phrases = new ArrayList<>();

    Swipe(float[] kx, float[] ky) {
        this.kx = kx;
        this.ky = ky;
    }

    static byte[] keys(String s) {
        String p = s;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z' || c == '-' || c == '\'') continue;
            p = flat(s); // accents, majuscules
            break;
        }
        byte[] out = new byte[p.length()];
        int n = 0;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c < 'a' || c > 'z') {
                if (Character.isLetterOrDigit(c)) return new byte[0]; // chiffre, autre alphabet : pas de tracé
                continue;
            }
            if (n == 0 || out[n - 1] != c - 'a') out[n++] = (byte) (c - 'a');
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static final String FROM = "àâäéèêëîïôöùûüÿçñ", TO = "aaaeeeeiioouuuycn";

    /** Sans accents ; les lettres françaises d'abord, bien plus vite que par Normalizer. */
    private static String flat(String s) {
        StringBuilder b = new StringBuilder(s.length() + 2);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int at = c < 128 ? -1 : FROM.indexOf(c);
            if (c < 128) b.append(Character.toLowerCase(c));
            else if (at >= 0) b.append(TO.charAt(at));
            else if (c == 'œ' || c == 'Œ') b.append("oe");
            else if (c == 'æ' || c == 'Æ') b.append("ae");
            else b.append(Sheet.fold(String.valueOf(c)));
        }
        return b.toString();
    }

    /** Charge les mots français (à appeler hors du fil d'affichage). */
    static void load() {
        if (common != null) return;
        List<Word> l = new ArrayList<>(16000);
        try (InputStream in = Swipe.class.getResourceAsStream("mots.txt")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                int rank = 0;
                for (String s; (s = r.readLine()) != null; rank++) {
                    byte[] k = keys(s);
                    if (k.length > 1) l.add(new Word(s, k, (float) Math.log(rank + 30) * 0.055f));
                }
            }
        } catch (IOException ignored) {
        }
        common = l;
    }

    /** Vocabulaire du panneau : noms entiers et chacun de leurs mots. */
    void own(Collection<String> names) {
        List<Word> l = new ArrayList<>();
        List<String> ph = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String name : names) {
            ph.add(Sheet.fold(name));
            String[] parts = name.trim().split("[\\s\\-_.,:&+/()]+");
            for (String s : parts) add(l, seen, s, 0.05f);
            if (parts.length > 1 && parts.length < 4) add(l, seen, name.trim(), 0.09f); // « Google Maps » d'un trait
        }
        phrases = ph;
        own = l;
    }

    private static void add(List<Word> l, java.util.Set<String> seen, String s, float prior) {
        byte[] k = keys(s);
        if (k.length > 1 && seen.add(Sheet.fold(s))) l.add(new Word(s, k, prior));
    }

    /** Ces mots se suivent-ils dans un des noms ? */
    boolean follows(String text) {
        String f = Sheet.fold(text);
        for (String p : phrases) if (p.contains(f)) return true;
        return false;
    }

    /**
     * Les {@code max} mots les plus proches du tracé (points {@code x}, {@code y}), du meilleur au
     * moins bon. first : le vocabulaire du panneau passe avant, le français ne sert qu'à défaut.
     */
    List<Guess> read(float[] x, float[] y, int n, int max, boolean first) {
        List<Guess> best = new ArrayList<>();
        if (n < 2) return best;
        float[] px = new float[N], py = new float[N];
        float len = resample(x, y, n, px, py);
        Scratch s = new Scratch();
        for (Word w : own) offer(best, w, px, py, len, max, true, s);
        // Un nom d'appli ressemble assez au tracé : inutile de proposer autre chose devant lui.
        boolean enough = first && !best.isEmpty() && best.get(0).cost < 1.25f;
        List<Word> fr = common;
        if (!enough && fr != null) for (Word w : fr) offer(best, w, px, py, len, max, false, s);
        return best;
    }

    private static final class Scratch {
        final float[] wx = new float[64], wy = new float[64], qx = new float[N], qy = new float[N], row = new float[N];
    }

    private void offer(List<Guess> best, Word w, float[] px, float[] py, float len, int max, boolean mine, Scratch s) {
        int m = w.keys.length;
        if (m > 64) return;
        int a = w.keys[0], b = w.keys[m - 1];
        float da = (float) Math.hypot(kx[a] - px[0], ky[a] - py[0]);
        if (da > REACH) return;
        float db = (float) Math.hypot(kx[b] - px[N - 1], ky[b] - py[N - 1]);
        if (db > REACH) return;
        float ideal = 0;
        for (int i = 0; i < m; i++) {
            s.wx[i] = kx[w.keys[i]];
            s.wy[i] = ky[w.keys[i]];
            if (i > 0) ideal += (float) Math.hypot(s.wx[i] - s.wx[i - 1], s.wy[i] - s.wy[i - 1]);
        }
        if (ideal > len * 1.7f + 1.2f || len > ideal * 1.7f + 1.2f) return;
        float limit = best.size() < max ? 3.2f : best.get(best.size() - 1).cost;
        float cost = w.prior + 0.16f * (da * da + db * db);
        if (cost >= limit) return;
        // Chaque lettre, dans l'ordre, doit être frôlée par le tracé.
        java.util.Arrays.fill(s.row, 0f);
        for (int j = 0; j < m; j++) {
            float low = Float.MAX_VALUE;
            for (int i = 0; i < N; i++) {
                low = Math.min(low, s.row[i]);
                s.row[i] = low + (float) Math.hypot(s.wx[j] - px[i], s.wy[j] - py[i]);
            }
        }
        float near = Float.MAX_VALUE;
        for (float v : s.row) near = Math.min(near, v);
        cost += 0.75f * near / m;
        if (cost >= limit) return;
        // Et le tracé idéal, parcouru à la même allure, doit rester près du vrai.
        resample(s.wx, s.wy, m, s.qx, s.qy);
        float gap = 0;
        for (int i = 0; i < N; i++) gap += (float) Math.hypot(s.qx[i] - px[i], s.qy[i] - py[i]);
        cost += 0.85f * gap / N;
        if (cost >= limit) return;
        for (int i = 0; i < best.size(); i++) {
            if (!best.get(i).text.equalsIgnoreCase(w.text)) continue;
            if (best.get(i).cost <= cost) return;
            best.remove(i);
            break;
        }
        int at = best.size();
        while (at > 0 && best.get(at - 1).cost > cost) at--;
        best.add(at, new Guess(w.text, cost, mine));
        if (best.size() > max) best.remove(max);
    }

    /** N points à intervalles réguliers le long du tracé ; renvoie sa longueur. */
    private static float resample(float[] x, float[] y, int n, float[] ox, float[] oy) {
        float len = 0;
        for (int i = 1; i < n; i++) len += (float) Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
        float step = len / (N - 1), done = 0;
        int out = 0;
        for (int i = 1; i < n && out < N; i++) {
            float d = (float) Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
            while (out < N && out * step <= done + d) {
                float t = d == 0 ? 0 : (out * step - done) / d;
                ox[out] = x[i - 1] + (x[i] - x[i - 1]) * t;
                oy[out] = y[i - 1] + (y[i] - y[i - 1]) * t;
                out++;
            }
            done += d;
        }
        for (; out < N; out++) {
            ox[out] = x[n - 1];
            oy[out] = y[n - 1];
        }
        return len;
    }
}
