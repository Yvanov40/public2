package app.clavier;

import java.util.ArrayList;
import java.util.List;

/** Dispositions des touches (largeurs en unités : une ligne pleine = 10). */
public final class Disposition {

    public static final int SHIFT = -1, DEL = -2, ENTER = -3, SYM = -4, ABC = -5, MIC = -6, SYM2 = -7,
            T9_NEXT = -8, T9_PUNCT = -9, T9 = -11, NUM = -12, ONEHAND = -13, EMOJI = -19, SETTINGS = -14;

    public static final class Key {
        public String label;
        public int code;           // caractère, ou code spécial négatif
        public String[] alts;      // appui long
        public String hint;        // petit texte en haut à droite
        public float units;
        public boolean special;
        public String text;        // texte à écrire (si différent du libellé)
        // géométrie en pixels (calculée par la vue)
        public float x, y, w, h;
        // animations (0 à 1) : enfoncement, éclat au passage du swipe
        float press, glow;

        Key(String label, int code, float units) {
            this.label = label;
            this.code = code;
            this.units = units;
            this.special = code < 0;
        }

        public boolean isLetter() { return code > 0 && Character.isLetter(code); }
        public float cx() { return x + w / 2; }
        public float cy() { return y + h / 2; }
    }

    public final String name;
    public final List<List<Key>> rows = new ArrayList<>();
    public final boolean letters;
    public float rowUnits = 10;

    Disposition(String name, boolean letters) {
        this.name = name;
        this.letters = letters;
    }

    static Key k(String s) {
        Key k = new Key(s, s.codePointAt(0), 1);
        k.text = s;
        return k;
    }

    static Key sp(String label, int code, float u) {
        return new Key(label, code, u);
    }

    static String[] accents(char c) {
        switch (c) {
            case 'a': return new String[]{"à", "â", "æ", "ä", "á"};
            case 'e': return new String[]{"é", "è", "ê", "ë", "€"};
            case 'c': return new String[]{"ç", "©"};
            case 'i': return new String[]{"î", "ï", "í"};
            case 'o': return new String[]{"ô", "œ", "ö", "ó", "º"};
            case 'u': return new String[]{"ù", "û", "ü", "ú"};
            case 'y': return new String[]{"ÿ", "ý"};
            case 'n': return new String[]{"ñ"};
            case 's': return new String[]{"ß", "$"};
            default: return null;
        }
    }

    /** Signes en appui long : mêmes places que dans la page ?123. La première rangée n'en a que si les chiffres sont ailleurs. */
    private static final String SIGNES1 = "%«»[]=\\<>°", SIGNES2 = "@#€&_-+()/", SIGNES3 = "*\":;!?'";

    /** Ajoute un signe à l'appui long : d'abord, sauf si un accent courant du français passe devant. */
    private static void signe(Key key, char s) {
        String t = String.valueOf(s);
        List<String> l = new ArrayList<>();
        if (key.alts != null) for (String a : key.alts) if (!a.equals(t)) l.add(a);
        l.add(l.isEmpty() || "aeiouc".indexOf(key.code) < 0 ? 0 : 1, t);
        key.alts = l.toArray(new String[0]);
        key.hint = t;
    }

    private static void signes(List<Key> r, String s) {
        int i = 0;
        for (Key key : r) if (key.isLetter() && i < s.length()) signe(key, s.charAt(i++));
    }

    private void letterRow(String letters, String digits, float pad) {
        List<Key> r = new ArrayList<>();
        if (pad > 0) r.add(spacer(pad));
        for (int i = 0; i < letters.length(); i++) {
            Key key = k(String.valueOf(letters.charAt(i)));
            String[] acc = accents(letters.charAt(i));
            String dg = digits != null && i < digits.length() ? String.valueOf(digits.charAt(i)) : null;
            if (dg != null) {
                key.hint = dg;
                if (acc == null) key.alts = new String[]{dg};
                else {
                    String[] all = new String[acc.length + 1];
                    all[0] = dg; // le chiffre d'abord, puis les accents
                    System.arraycopy(acc, 0, all, 1, acc.length);
                    key.alts = all;
                }
            } else key.alts = acc;
            r.add(key);
        }
        if (pad > 0) r.add(spacer(pad));
        rows.add(r);
    }

    static Key spacer(float u) {
        Key s = new Key("", 0, u);
        s.special = true;
        return s;
    }

    private void numberRow() {
        List<Key> r = new ArrayList<>();
        String d = "1234567890";
        String[][] alts = {{"¹", "½", "¼"}, {"²"}, {"³", "¾"}, {"⁴"}, {}, {}, {}, {}, {}, {"°", "∅"}};
        for (int i = 0; i < 10; i++) {
            Key key = k(String.valueOf(d.charAt(i)));
            if (alts[i].length > 0) key.alts = alts[i];
            r.add(key);
        }
        rows.add(r);
    }

    private void bottomRow(boolean lettersPage) {
        List<Key> r = new ArrayList<>();
        r.add(sp(lettersPage ? "?123" : "ABC", lettersPage ? SYM : ABC, 1.5f));
        r.add(sp("☺", EMOJI, 1f));
        Key comma = k(",");
        comma.alts = new String[]{"'", "\"", "-", ";", ":", "(", ")", "_"};
        r.add(comma);
        Key space = sp(" ", ' ', 4f);
        space.special = false;
        space.text = " ";
        r.add(space);
        Key dot = k(".");
        dot.alts = new String[]{"?", "!", "…", "@", "/", "&", "#", "%"};
        r.add(dot);
        r.add(sp("⏎", ENTER, 1.5f));
        rows.add(r);
    }

    /** Lettres : "azerty", "qwerty" ou "qwertz". */
    public static Disposition lettres(String type, boolean numbers, boolean digitHints) { return lettres(type, numbers, digitHints, true); }

    static Disposition lettres(Prefs p) { return lettres(p.layout, p.numberRow, p.digitHints, p.signes); }

    static Disposition lettres(String type, boolean numbers, boolean digitHints, boolean signes) {
        Disposition d = new Disposition(type, true);
        if (numbers) d.numberRow();
        String dg = numbers || !digitHints ? null : "1234567890";
        List<Key> r3 = new ArrayList<>();
        switch (type) {
            case "qwerty":
            case "qwertz": {
                boolean z = type.equals("qwertz");
                d.letterRow(z ? "qwertzuiop" : "qwertyuiop", dg, 0);
                d.letterRow("asdfghjkl", null, 0.5f);
                r3.add(sp("⇧", SHIFT, 1.5f));
                String low = z ? "yxcvbnm" : "zxcvbnm";
                for (char c : low.toCharArray()) {
                    Key key = k(String.valueOf(c));
                    key.alts = accents(c);
                    r3.add(key);
                }
                r3.add(sp("⌫", DEL, 1.5f));
                break;
            }
            default: {
                d.letterRow("azertyuiop", dg, 0);
                d.letterRow("qsdfghjklm", null, 0);
                r3.add(sp("⇧", SHIFT, 1.5f));
                for (char c : "wxcvbn".toCharArray()) {
                    Key key = k(String.valueOf(c));
                    key.alts = accents(c);
                    r3.add(key);
                }
                Key apo = k("'");
                apo.alts = new String[]{"’", "\"", "«", "»", "-"};
                r3.add(apo);
                r3.add(sp("⌫", DEL, 1.5f));
            }
        }
        d.rows.add(r3);
        if (signes) {
            int n = d.rows.size();
            if (dg == null) signes(d.rows.get(n - 3), SIGNES1);
            signes(d.rows.get(n - 2), SIGNES2);
            signes(r3, SIGNES3);
        }
        d.bottomRow(true);
        return d;
    }

    public static Disposition symboles(int page) {
        Disposition d = new Disposition(page == 1 ? "sym" : "sym2", false);
        if (page == 1) {
            d.symRow("1234567890");
            d.symRow("@#€&_-+()/");
            List<Key> r = new ArrayList<>();
            r.add(sp("=\\<", SYM2, 1.5f));
            for (char c : "*\"':;!?".toCharArray()) r.add(k(String.valueOf(c)));
            r.add(sp("⌫", DEL, 1.5f));
            d.rows.add(r);
        } else {
            d.symRow("~`|•√π÷×¶∆");
            d.symRow("£$¥^°={}%©");
            List<Key> r = new ArrayList<>();
            r.add(sp("?123", SYM, 1.5f));
            for (char c : "\\[]<>«»".toCharArray()) r.add(k(String.valueOf(c)));
            r.add(sp("⌫", DEL, 1.5f));
            d.rows.add(r);
        }
        d.bottomRow(false);
        return d;
    }

    private void symRow(String s) {
        List<Key> r = new ArrayList<>();
        for (char c : s.toCharArray()) r.add(k(String.valueOf(c)));
        rows.add(r);
    }

    /** Pavé numérique (champs nombre / téléphone). */
    public static Disposition pave(boolean phone) {
        Disposition d = new Disposition("num", false);
        d.rowUnits = 4;
        String[][] g = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}};
        int[] right = {'-', DEL, ' '};
        String[] rightL = {"-", "⌫", "␣"};
        for (int i = 0; i < 3; i++) {
            List<Key> r = new ArrayList<>();
            for (String s : g[i]) r.add(k(s));
            Key x = right[i] < 0 ? sp(rightL[i], right[i], 1) : k(rightL[i]);
            if (right[i] == ' ') { x = sp("␣", ' ', 1); x.special = false; x.text = " "; }
            r.add(x);
            d.rows.add(r);
        }
        List<Key> r = new ArrayList<>();
        Key a = k(phone ? "+" : ",");
        a.alts = phone ? new String[]{"*", "#", "(", ")"} : new String[]{".", "/", ":", "%"};
        r.add(a);
        r.add(k("0"));
        Key b = k(phone ? "#" : ".");
        b.alts = new String[]{",", "*", "+", "="};
        r.add(b);
        r.add(sp("⏎", ENTER, 1));
        d.rows.add(r);
        return d;
    }

    /** T9 : neuf touches, prédiction par mot. */
    public static Disposition t9() {
        Disposition d = new Disposition("t9", true);
        d.rowUnits = 4;
        String[][] lab = {{".,?!", "abc", "def"}, {"ghi", "jkl", "mno"}, {"pqrs", "tuv", "wxyz"}};
        int[][] side = {{DEL}, {ENTER}, {SHIFT}};
        String[] sideL = {"⌫", "⏎", "⇧"};
        int digit = 1;
        String[] signes = {"", "@#", "€&", "()", "-_", "+=", "/*", "\"'", "%…"};
        for (int i = 0; i < 3; i++) {
            List<Key> r = new ArrayList<>();
            for (String s : lab[i]) {
                Key key = new Key(s, digit == 1 ? T9_PUNCT : ('0' + digit), 1);
                key.hint = String.valueOf(digit);
                List<String> al = new ArrayList<>();
                al.add(String.valueOf(digit)); // le chiffre d'abord, puis deux signes
                for (char c : signes[digit - 1].toCharArray()) al.add(String.valueOf(c));
                key.alts = al.toArray(new String[0]);
                if (digit == 1) key.alts = new String[]{"1", "'", "-", ":", ";", "@", "(", ")"};
                key.special = false;
                r.add(key);
                digit++;
            }
            r.add(sp(sideL[i], side[i][0], 1));
            d.rows.add(r);
        }
        List<Key> r = new ArrayList<>();
        r.add(sp("?123", SYM, 0.75f));
        r.add(sp("☺", EMOJI, 0.75f));
        Key sp = sp("␣", ' ', 1);
        sp.special = false;
        sp.text = " ";
        sp.hint = "0";
        sp.alts = new String[]{"0"};
        r.add(sp);
        r.add(sp("⟳", T9_NEXT, 0.75f));
        Key q = k("?"); // le micro est dans la barre du haut
        q.units = 0.75f;
        q.alts = new String[]{"!", ".", ",", "…", ":", ";"};
        r.add(q);
        d.rows.add(r);
        return d;
    }
}
