package app.clavier;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Dictée sans réseau : le micro est écouté et compris sur le téléphone. Le son n'est jamais gardé ni envoyé. */
final class Ecoute {

    /** Un modèle à télécharger. */
    static final class Modele {
        final String id, nom, dossier, base;
        final int taille; // Mo
        final String[][] fichiers; // nom, empreinte, octets
        Modele(String id, String nom, String dossier, String base, int taille, String[][] f) {
            this.id = id; this.nom = nom; this.dossier = dossier; this.base = base; this.taille = taille; fichiers = f;
        }
        File dossier(Context c) { return new File(c.getNoBackupFilesDir(), dossier); }
        boolean prete(Context c) {
            for (String[] f : fichiers) if (new File(dossier(c), f[0]).length() != Long.parseLong(f[2])) return false;
            return true;
        }
        volatile boolean enCours;
    }

    /** Écrit pendant qu'on parle. */
    static final Modele DIRECT = new Modele("local", "Hors ligne, en direct (Kroko)", "dictee-fr",
            "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06/resolve/08b84b7b7cf519be9817e9c16919d96a7a8bad91/", 71, new String[][]{
            {"tokens.txt", "fedfb9c844bfb2bf14171f8184863e3d617b815a8667bdd9fc9a3149fde73298", "5415"},
            {"joiner.onnx", "a51eec759bcdcaae2614686fa2a8b57417b2d420dd55a5a5558b388d35a9b2b6", "336817"},
            {"decoder.onnx", "6aed547570e3ab5afc05429a017cedd3a056c16df3baa5703f02461cefa25bac", "617488"},
            {"encoder.onnx", "e02facae1daf6f1f13da67ea3ace7c722516d0868d1768d78c0580bc22cc0c5b", "70092599"}});

    /** Plus juste, mais n'écrit qu'à la fin de la phrase. */
    static final Modele PRECIS = new Modele("precis", "Hors ligne, plus précis (Canary)", "dictee-precise",
            "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8/resolve/9077164e0d3dd1d5353743e89ceaa1d3a770838c/", 207, new String[][]{
            {"tokens.txt", "2dae6fc7815f9640645e0c765522b278ee0cef49b482d91f6913e334628d3e77", "53555"},
            {"decoder.int8.onnx", "e41a2ab9c0c2fe81a1e8ade5a45fb02a74bc4db7d1f91b89a54a25e2cf79cba2", "74437848"},
            {"encoder.int8.onnx", "7a75b4e2a5857a6dcc0819503bbe3fad66943db4a3ccf21d3f27c633667d303f", "132678643"}});

    static final Modele[] MODELES = {DIRECT, PRECIS};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object VERROU = new Object();
    private static Moteur moteur; // gardé un moment pour repartir vite
    private static String charge = "";
    private static final Runnable RANGER = () -> new Thread(() -> { synchronized (VERROU) { fermer(); } }).start();

    private static void fermer() {
        if (moteur != null) moteur.close();
        moteur = null;
        charge = "";
    }

    // ---------------------------------------------------------------- modèle

    static void supprimer(Context c, Modele m) {
        MAIN.removeCallbacks(RANGER);
        RANGER.run();
        for (String[] f : m.fichiers) new File(m.dossier(c), f[0]).delete();
    }

    interface Avance { void etape(int pourcent, String erreur); }

    /** Télécharge et vérifie le modèle. etape(100, null) : prêt. */
    static void telecharger(Context ctx, Modele m, Avance a) {
        if (m.enCours) return;
        m.enCours = true;
        Context c = ctx.getApplicationContext();
        new Thread(() -> {
            String err = null;
            File tmp = new File(c.getCacheDir(), m.dossier + ".tmp");
            try {
                File d = m.dossier(c);
                if (!d.isDirectory() && !d.mkdirs()) throw new IOException("stockage plein");
                long total = 0, lu = 0;
                int dernier = -1;
                for (String[] f : m.fichiers) total += Long.parseLong(f[2]);
                for (String[] f : m.fichiers) {
                    HttpURLConnection h = (HttpURLConnection) new URL(m.base + f[0]).openConnection();
                    h.setConnectTimeout(12000);
                    h.setReadTimeout(20000);
                    h.setRequestProperty("User-Agent", "clavier-swipe");
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    try {
                        if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
                        try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                            byte[] b = new byte[32768];
                            for (int n; (n = in.read(b)) > 0; ) {
                                out.write(b, 0, n);
                                md.update(b, 0, n);
                                lu += n;
                                int p = (int) Math.min(99, lu * 100 / total);
                                if (p != dernier) { dernier = p; MAIN.post(() -> a.etape(p, null)); }
                            }
                        }
                    } finally {
                        h.disconnect();
                    }
                    StringBuilder s = new StringBuilder();
                    for (byte x : md.digest()) s.append(String.format("%02x", x));
                    if (!s.toString().equals(f[1])) throw new IOException("fichier incomplet, réessayez");
                    if (!tmp.renameTo(new File(d, f[0]))) throw new IOException("stockage plein");
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? "erreur inconnue" : e.getMessage();
                tmp.delete();
            }
            m.enCours = false;
            String fin = err;
            MAIN.post(() -> a.etape(fin == null ? 100 : 0, fin));
        }, "modele-dictee").start();
    }

    // ---------------------------------------------------------------- écoute

    interface Suite {
        void partiel(String t);
        /** La phrase est finie, le texte arrive dans un instant. */
        void calcul();
        void phrase(String t, long finParole);
        void niveau(float v);
        void fini(String erreur);
    }

    private static final class Son {
        final short[] x; final int n; final long t;
        Son(short[] x, int n) { this.x = x; this.n = n; t = SystemClock.uptimeMillis(); }
    }

    /** Phrase très longue sans pause : on coupe à la première respiration, puis d'office. */
    static final float LONGUE = 15, TROP_LONGUE = 28;

    private volatile boolean marche = true, jeter;
    private volatile String panne;
    private final java.util.concurrent.LinkedBlockingQueue<Son> file = new java.util.concurrent.LinkedBlockingQueue<>();
    private final Suite suite;
    private final boolean continu;
    private final Context ctx;
    private final Modele modele;
    private final String langue;

    Ecoute(Context c, Modele m, String langue, boolean continu, Suite s) {
        ctx = c.getApplicationContext();
        modele = m;
        this.langue = langue;
        this.continu = continu;
        suite = s;
        MAIN.removeCallbacks(RANGER);
        new Thread(this::enregistrer, "micro").start();
        new Thread(this::comprendre, "ecoute").start();
    }

    /** Arrête ; garder : les derniers mots prononcés sont encore livrés. */
    void arreter(boolean garder) {
        jeter = !garder;
        marche = false;
    }

    /** Arrêt déjà demandé. */
    boolean finit() { return !marche; }

    private void dire(Runnable r) { MAIN.post(() -> { if (!jeter) r.run(); }); }

    /** Le micro a son propre fil : rien n'est perdu pendant que le modèle se charge ou réfléchit. */
    @SuppressLint("MissingPermission") // vérifiée avant d'ouvrir la dictée
    private void enregistrer() {
        AudioRecord micro = null;
        try {
            micro = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 64000);
            if (micro.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("micro indisponible");
            micro.startRecording();
            while (marche) {
                short[] b = new short[1600];
                int n = micro.read(b, 0, b.length);
                if (n < 0) throw new IOException("micro coupé (" + n + ")");
                if (n > 0) file.add(new Son(b, n));
            }
        } catch (Throwable e) {
            panne = String.valueOf(e.getMessage());
        } finally {
            if (micro != null) {
                try { micro.stop(); } catch (IllegalStateException ignored) { }
                micro.release();
            }
            file.add(new Son(null, 0)); // fin
        }
    }

    private void comprendre() {
        String erreur = null;
        try {
            synchronized (VERROU) {
                String cle = modele.id + langue;
                if (moteur == null || !charge.equals(cle)) {
                    fermer();
                    int fils = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
                    moteur = modele == PRECIS ? new Precis(modele.dossier(ctx), fils, langue) : new Oreille(modele.dossier(ctx), fils);
                    charge = cle;
                }
                traiter(moteur);
            }
            if (panne != null) erreur = "Dictée hors ligne impossible : " + panne;
        } catch (Throwable e) { // y compris une bibliothèque absente pour ce processeur
            erreur = "Dictée hors ligne impossible : " + e.getMessage();
        } finally {
            marche = false;
            MAIN.removeCallbacks(RANGER);
            MAIN.postDelayed(RANGER, modele == PRECIS ? 30_000 : 90_000); // le précis prend beaucoup de mémoire
        }
        String f = erreur;
        dire(() -> suite.fini(f));
    }

    private void traiter(Moteur m) throws Exception {
        m.recommencer();
        Tour tour = new Tour();
        float pause = tour.pause, duree = 0;
        float[] x = new float[1600];
        while (!jeter) {
            Son s = file.take();
            if (s.x == null) { livrer(m, tour.calme(), SystemClock.uptimeMillis()); return; }
            for (int i = 0; i < s.n; i++) x[i] = s.x[i] / 32768f;
            boolean avant = tour.parle, fin = tour.ajouter(x, s.n);
            float v = (float) Math.max(-2, Math.min(10, (20 * Math.log10(tour.niveau + 1e-6) + 50) / 4));
            dire(() -> suite.niveau(v));
            if (m.ecouter(x, s.n)) { String t = m.texte(); dire(() -> suite.partiel(t)); }
            if (!avant && !tour.parle) { m.silence(); duree = 0; } else duree += s.n / 16000f;
            tour.pause = m.differe() && duree > LONGUE ? 0.4f : pause;
            if (fin || m.differe() && duree > TROP_LONGUE) {
                livrer(m, tour.calme(), s.t - (long) (tour.calme() * 1000));
                if (!continu) { marche = false; return; }
                m.recommencer();
                duree = 0;
            }
        }
    }

    private void livrer(Moteur m, float calme, long finParole) throws Exception {
        if (jeter) return;
        if (m.differe()) dire(suite::calcul);
        m.finir(calme);
        String t = m.texte();
        dire(() -> suite.phrase(t, finParole));
    }
}
