package app.clavier;

/** Repère, au volume, quand on parle et quand on a fini. Java pur. */
final class Tour {

    /** Silence qui termine une phrase, en secondes. */
    float pause = 1.6f;
    float niveau;         // volume du dernier morceau
    boolean parle;        // une phrase est en cours
    private float fond = 0.004f, calme;
    private int fort;

    /** Renvoie vrai quand la phrase vient de se terminer. */
    boolean ajouter(float[] x, int n) {
        double s = 0;
        for (int i = 0; i < n; i++) s += x[i] * x[i];
        niveau = (float) Math.sqrt(s / Math.max(1, n));
        float d = n / 16000f;
        // le bruit de fond descend vite et remonte lentement
        fond += (niveau - fond) * (niveau < fond ? 0.3f : 0.02f * d / 0.1f);
        fond = Math.max(0.0005f, Math.min(0.03f, fond));
        if (niveau > Math.max(0.0025f, fond * 2.5f)) {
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

    /** Secondes de silence depuis la dernière parole. */
    float calme() { return calme; }
}
