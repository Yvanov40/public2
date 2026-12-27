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

    static final String LOCAL = "local";
    static final int TAILLE = 71; // Mo
    private static final String BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06/resolve/08b84b7b7cf519be9817e9c16919d96a7a8bad91/";
    private static final String[][] FICHIERS = {
            {"tokens.txt", "fedfb9c844bfb2bf14171f8184863e3d617b815a8667bdd9fc9a3149fde73298", "5415"},
            {"joiner.onnx", "a51eec759bcdcaae2614686fa2a8b57417b2d420dd55a5a5558b388d35a9b2b6", "336817"},
            {"decoder.onnx", "6aed547570e3ab5afc05429a017cedd3a056c16df3baa5703f02461cefa25bac", "617488"},
            {"encoder.onnx", "e02facae1daf6f1f13da67ea3ace7c722516d0868d1768d78c0580bc22cc0c5b", "70092599"}};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object VERROU = new Object();
    private static Oreille oreille; // gardée un moment pour repartir vite
    private static final Runnable RANGER = () -> new Thread(() -> { synchronized (VERROU) { if (oreille != null) { oreille.close(); oreille = null; } } }).start();

    // ---------------------------------------------------------------- modèle

    static File dossier(Context c) { return new File(c.getNoBackupFilesDir(), "dictee-fr"); }

    static boolean prete(Context c) {
        for (String[] f : FICHIERS) if (new File(dossier(c), f[0]).length() != Long.parseLong(f[2])) return false;
        return true;
    }

    static void supprimer(Context c) {
        MAIN.removeCallbacks(RANGER);
        RANGER.run();
        for (String[] f : FICHIERS) new File(dossier(c), f[0]).delete();
    }

    interface Avance { void etape(int pourcent, String erreur); }

    private static volatile boolean enCours;

    /** Télécharge et vérifie le modèle. etape(100, null) : prêt. */
    static void telecharger(Context ctx, Avance a) {
        if (enCours) return;
        enCours = true;
        Context c = ctx.getApplicationContext();
        new Thread(() -> {
            String err = null;
            File tmp = new File(c.getCacheDir(), "dictee.tmp");
            try {
                File d = dossier(c);
                if (!d.isDirectory() && !d.mkdirs()) throw new IOException("stockage plein");
                long total = 0, lu = 0;
                int dernier = -1;
                for (String[] f : FICHIERS) total += Long.parseLong(f[2]);
                for (String[] f : FICHIERS) {
                    HttpURLConnection h = (HttpURLConnection) new URL(BASE + f[0]).openConnection();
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
            enCours = false;
            String fin = err;
            MAIN.post(() -> a.etape(fin == null ? 100 : 0, fin));
        }, "modele-dictee").start();
    }

    // ---------------------------------------------------------------- écoute

    interface Suite {
        void partiel(String t);
        void phrase(String t, long finParole);
        void niveau(float v);
        void fini(String erreur);
    }

    private volatile boolean marche = true, jeter;
    private boolean livre; // dernière phrase déjà donnée
    private final Suite suite;
    private final boolean continu;
    private final Context ctx;

    Ecoute(Context c, boolean continu, Suite s) {
        ctx = c.getApplicationContext();
        this.continu = continu;
        suite = s;
        MAIN.removeCallbacks(RANGER);
        new Thread(this::ecouter, "ecoute").start();
    }

    /** Arrête ; garder : les derniers mots prononcés sont encore livrés. */
    void arreter(boolean garder) {
        jeter = !garder;
        marche = false;
    }

    /** Arrêt déjà demandé. */
    boolean finit() { return !marche; }

    private void dire(Runnable r) { MAIN.post(() -> { if (!jeter) r.run(); }); }

    @SuppressLint("MissingPermission") // vérifiée avant d'ouvrir la dictée
    private void ecouter() {
        AudioRecord micro = null;
        String erreur = null;
        try {
            // dix secondes d'avance : on peut parler pendant que le modèle se charge
            micro = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 320000);
            if (micro.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("micro indisponible");
            micro.startRecording();
            synchronized (VERROU) {
                if (oreille == null) oreille = new Oreille(dossier(ctx), Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
                else oreille.recommencer();
                Tour tour = new Tour();
                short[] b = new short[1600];
                float[] x = new float[1600];
                while (marche) {
                    int n = micro.read(b, 0, b.length);
                    if (n < 0) throw new IOException("micro coupé (" + n + ")");
                    for (int i = 0; i < n; i++) x[i] = b[i] / 32768f;
                    boolean fin = tour.ajouter(x, n);
                    float v = (float) Math.max(-2, Math.min(10, (20 * Math.log10(tour.niveau + 1e-6) + 50) / 4));
                    dire(() -> suite.niveau(v));
                    livre = false;
                    if (oreille.ecouter(x, n)) { String t = oreille.texte(); dire(() -> suite.partiel(t)); }
                    if (fin) {
                        livrer(SystemClock.uptimeMillis() - (long) (tour.calme() * 1000));
                        if (!continu) break;
                        oreille.recommencer();
                    }
                }
                // ce qui a été dit pendant le chargement ou juste avant l'arrêt
                for (int n; !jeter && !marche && (n = micro.read(b, 0, b.length, AudioRecord.READ_NON_BLOCKING)) > 0; ) {
                    for (int i = 0; i < n; i++) x[i] = b[i] / 32768f;
                    oreille.ecouter(x, n);
                    livre = false;
                }
                if (!marche && !jeter && !livre) livrer(SystemClock.uptimeMillis());
            }
        } catch (Throwable e) { // y compris une bibliothèque absente pour ce processeur
            erreur = "Dictée hors ligne impossible : " + e.getMessage();
        } finally {
            if (micro != null) {
                try { micro.stop(); } catch (IllegalStateException ignored) { }
                micro.release();
            }
            MAIN.removeCallbacks(RANGER);
            MAIN.postDelayed(RANGER, 90_000);
        }
        String f = erreur;
        dire(() -> suite.fini(f));
    }

    private void livrer(long finParole) throws Exception {
        oreille.finir();
        livre = true;
        String t = oreille.texte();
        dire(() -> suite.phrase(t, finParole));
    }
}
