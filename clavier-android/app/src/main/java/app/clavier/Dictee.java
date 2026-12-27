package app.clavier;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/** Dictée vocale par la reconnaissance d'Android, en continu si demandé. */
public final class Dictee implements RecognitionListener {

    public interface Callback {
        void onPartial(String text);
        void onFinal(String text);
        void onLevel(float rms);
        void onStopped(String error);
        /** La phrase est finie, le texte arrive dans un instant. */
        default void onCalcul() { }
    }

    private final Context ctx;
    private final Callback cb;
    private SpeechRecognizer rec;
    private boolean running, continuous, offline;
    private String lang = "fr-FR";
    private boolean gotSpeech;

    public Dictee(Context c, Callback cb) {
        this.ctx = c;
        this.cb = cb;
    }

    public static boolean available(Context c) {
        for (Ecoute.Modele m : Ecoute.MODELES) if (m.prete(c)) return true;
        return SpeechRecognizer.isRecognitionAvailable(c);
    }

    public boolean running() { return running; }

    /** Fin de la dernière parole entendue (uptimeMillis), 0 si aucune. */
    long finParole;
    private String moteur = "";
    private int reprises;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    private Ecoute ecoute;

    /** Le modèle du clavier qui servira, ou null si c'est un moteur du téléphone. */
    static Ecoute.Modele modele(Context c, String lang, String moteur) {
        Ecoute.Modele secours = null;
        for (Ecoute.Modele m : Ecoute.MODELES) {
            if (m == Ecoute.DIRECT && !lang.startsWith("fr") || !m.prete(c)) continue;
            if (m.id.equals(moteur)) return m;
            if (secours == null) secours = m;
        }
        boolean voulu = false;
        for (Ecoute.Modele m : Ecoute.MODELES) voulu |= m.id.equals(moteur);
        return voulu || !SpeechRecognizer.isRecognitionAvailable(c) ? secours : null;
    }

    static boolean locale(Context c, String lang, String moteur) { return modele(c, lang, moteur) != null; }

    /** Arrêt voulu : la dictée du clavier livre encore les derniers mots (vrai), puis appelle onStopped. */
    boolean terminer() {
        if (!running || ecoute == null || ecoute.finit()) return false;
        ecoute.arreter(true);
        return true;
    }

    private void ecouter(Ecoute.Modele m) {
        ecoute = new Ecoute(ctx, m, lang.substring(0, 2), continuous, new Ecoute.Suite() {
            @Override public void partiel(String t) { if (running) cb.onPartial(t); }
            @Override public void calcul() { if (running) cb.onCalcul(); }
            @Override public void phrase(String t, long fin) { finParole = fin; if (running) cb.onFinal(t); }
            @Override public void niveau(float v) { if (running) cb.onLevel(v); }
            @Override public void fini(String e) {
                if (!running) return;
                running = false;
                ecoute = null;
                cb.onStopped(e);
            }
        });
    }

    /** Les moteurs de reconnaissance installés : {identifiant, nom}. */
    static java.util.List<String[]> moteurs(Context c) {
        java.util.List<String[]> l = new ArrayList<>();
        for (Ecoute.Modele m : Ecoute.MODELES) if (m.prete(c)) l.add(new String[]{m.id, m.nom});
        android.content.pm.PackageManager pm = c.getPackageManager();
        for (android.content.pm.ResolveInfo r : pm.queryIntentServices(new Intent("android.speech.RecognitionService"), 0)) {
            if (r.serviceInfo == null) continue;
            String nom = String.valueOf(r.serviceInfo.applicationInfo.loadLabel(pm)), service = String.valueOf(r.loadLabel(pm));
            l.add(new String[]{new android.content.ComponentName(r.serviceInfo.packageName, r.serviceInfo.name).flattenToString(),
                    service.isEmpty() || service.equals(nom) ? nom : nom + " (" + service + ")"});
        }
        return l;
    }

    /** Nom du moteur qui servira avec ces réglages. */
    static String nomMoteur(Context c, Prefs p) {
        Ecoute.Modele local = modele(c, p.dictLang, p.dictEngine);
        if (local != null) return local.nom;
        if (p.dictOffline && Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) return "reconnaissance hors ligne d'Android";
        String id = p.dictEngine;
        boolean defaut = id.isEmpty();
        if (defaut) {
            try {
                id = android.provider.Settings.Secure.getString(c.getContentResolver(), "voice_recognition_service");
            } catch (Exception e) {
                id = null; // illisible sur certains téléphones
            }
        }
        android.content.ComponentName cn = id == null ? null : android.content.ComponentName.unflattenFromString(id);
        if (cn != null) for (String[] m : moteurs(c)) if (cn.flattenToString().equals(m[0])) return m[1] + (defaut ? " (par défaut)" : "");
        return "celui du téléphone";
    }

    public void start(String lang, boolean continuous, boolean offline, String moteur) {
        this.moteur = moteur == null ? "" : moteur;
        reprises = 0;
        finParole = 0;
        this.lang = lang;
        this.continuous = continuous;
        this.offline = offline;
        running = true;
        if (ecoute != null) { ecoute.arreter(false); ecoute = null; }
        Ecoute.Modele m = modele(ctx, lang, this.moteur);
        if (m != null) { ecouter(m); return; }
        if (rec == null) create();
        listen();
    }

    private void create() {
        if (offline && Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            rec = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
        } else {
            android.content.ComponentName cn = null;
            // un moteur choisi puis désinstallé : on revient à celui du téléphone
            for (String[] m : moteurs(ctx)) if (m[0].equals(moteur)) cn = android.content.ComponentName.unflattenFromString(moteur);
            rec = cn == null ? SpeechRecognizer.createSpeechRecognizer(ctx) : SpeechRecognizer.createSpeechRecognizer(ctx, cn);
        }
        rec.setRecognitionListener(this);
    }

    private void listen() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        if (offline) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        // laisser parler plus longtemps avant de couper
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L);
        if (Build.VERSION.SDK_INT >= 33) i.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY);
        gotSpeech = false;
        try {
            rec.startListening(i);
        } catch (Exception e) {
            stop();
            cb.onStopped("Dictée impossible : " + e.getMessage());
        }
    }

    public void stop() {
        running = false;
        if (ecoute != null) { ecoute.arreter(false); ecoute = null; }
        if (rec != null) {
            try { rec.stopListening(); rec.cancel(); rec.destroy(); } catch (Exception ignored) { }
            rec = null;
        }
    }

    @Override public void onReadyForSpeech(Bundle b) { }
    @Override public void onBeginningOfSpeech() { gotSpeech = true; }
    @Override public void onRmsChanged(float v) { cb.onLevel(v); }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onEndOfSpeech() { finParole = android.os.SystemClock.uptimeMillis(); }
    @Override public void onEvent(int t, Bundle b) { }

    @Override
    public void onPartialResults(Bundle b) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r != null && !r.isEmpty() && running) cb.onPartial(r.get(0));
    }

    @Override
    public void onResults(Bundle b) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        reprises = 0;
        if (r != null && !r.isEmpty() && running) cb.onFinal(r.get(0));
        else cb.onPartial("");
        again();
    }

    @Override
    public void onError(int error) {
        if (!running) return;
        boolean silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        if (silence && continuous) { cb.onPartial(""); again(); return; }
        // moteur occupé ou relancé par Android : on réessaie deux fois avant d'abandonner
        if ((error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT || error == 11) && reprises < 2) {
            reprises++;
            try { rec.destroy(); } catch (Exception ignored) { }
            rec = null;
            main.postDelayed(() -> { if (running && rec == null) { create(); listen(); } }, 250);
            return;
        }
        String msg;
        switch (error) {
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: msg = "Autorisez le micro dans les réglages du clavier"; break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: msg = "Pas de réseau (essayez la dictée hors ligne)"; break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: msg = "Reconnaissance occupée, réessayez"; break;
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: msg = null; break;
            case 13: /* ERROR_LANGUAGE_NOT_SUPPORTED */ msg = "Langue non disponible hors ligne"; break;
            case 12: /* ERROR_LANGUAGE_UNAVAILABLE */ msg = "Langue pas encore téléchargée"; break;
            default: msg = "Erreur de dictée (" + error + ")";
        }
        stop();
        cb.onStopped(msg);
    }

    private void again() {
        if (running && continuous) listen();
        else { stop(); cb.onStopped(null); }
    }
}
