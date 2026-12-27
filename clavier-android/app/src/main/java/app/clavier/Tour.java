package app.clavier;

/** Repère, au volume, quand on parle et quand on a fini. Java pur. */
final class Tour {

    /** Silence qui termine une phrase, en secondes. */
    float pause = 1.6f;
    float niveau;         // volume du dernier morceau
    boolean parle;        // une phrase est en cours
    private float calme;
    private int fort, vus;
    /** Volumes récents : les plus bas donnent le bruit de fond, même quand on parle. */
    private final float[] recents = new float[60];

    private float fond() {
        float a = 1, b = 1;
        int n = Math.min(vus, recents.length);
        for (int i = 0; i < n; i++) {
            float v = recents[i];
            if (v < a) { b = a; a = v; } else if (v < b) b = v;
        }
        float f = n < 2 ? 0.0015f : (a + b) / 2;
        // au tout début, on a pu commencer à parler tout de suite
        return Math.max(0.0004f, Math.min(vus < 20 ? 0.004f : 0.03f, f));
    }

    /** Renvoie vrai quand la phrase vient de se terminer. */
    boolean ajouter(float[] x, int n) {
        // les graves (vent, moteur, souffle du micro) comptent peu
        double s = 0;
        float g = grave;
        for (int i = 0; i < n; i++) {
            g += 0.08f * (x[i] - g);
            float v = x[i] - g;
            s += v * v;
        }
        grave = g;
        niveau = (float) Math.sqrt(s / Math.max(1, n));
        float d = n / 16000f;
        recents[vus++ % recents.length] = niveau;
        float fond = fond();
        if (niveau > Math.max(0.0015f, fond * (parle ? 1.5f : 2f))) {
            calme = 0;
            if (++fort >= 2) parle = true;
            return false;
        }
        fort = 0;
        calme += d;
        if (!parle || calme < pause) return false;
        parle = false;
        return true;
    }
    private float grave;

    /** Secondes de silence depuis la dernière parole. */
    float calme() { return calme; }
}
