package app.clavier;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/** Moteur plus précis mais plus lourd : comprend la phrase entière une fois finie (modèle Canary 180M, de NVIDIA). */
final class Precis implements Moteur {

    private static final int BANDES = 128, N = 512, PAS = 160, COUCHES = 6, LARGEUR = 1024;
    private static final int FIN = 3;
    /** Son gardé avant que la voix ne soit repérée, pour ne pas manquer la première syllabe. */
    private static final int AVANT = 12800;

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession enc, dec;
    private final String[] signes;
    private final int[] consigne;
    private float[] son = new float[16000 * 10];
    private int n;
    private boolean parole;
    private String texte = "";

    Precis(File dossier, int fils, String langue) throws Exception {
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(fils);
            o.setInterOpNumThreads(1);
            // sinon la mémoire prise par une longue phrase n'est jamais rendue
            o.setCPUArenaAllocator(false);
            o.setMemoryPatternOptimization(false);
            enc = env.createSession(new File(dossier, "encoder.int8.onnx").getPath(), o);
            dec = env.createSession(new File(dossier, "decoder.int8.onnx").getPath(), o);
        }
        HashMap<String, Integer> id = new HashMap<>();
        String[] l = new String(Files.readAllBytes(new File(dossier, "tokens.txt").toPath()), StandardCharsets.UTF_8).split("\n");
        signes = new String[l.length + 1];
        for (String x : l) {
            int k = x.lastIndexOf(' ');
            if (k < 0) continue;
            int i = Integer.parseInt(x.substring(k + 1).trim());
            if (i < signes.length) signes[i] = x.substring(0, k);
            id.put(x.substring(0, k), i);
        }
        String[] c = {"<|startofcontext|>", "<|startoftranscript|>", "<|emo:undefined|>", "<|" + langue + "|>", "<|" + langue + "|>",
                "<|pnc|>", "<|noitn|>", "<|notimestamp|>", "<|nodiarize|>"};
        consigne = new int[c.length];
        for (int i = 0; i < c.length; i++) consigne[i] = id.get(c[i]);
    }

    @Override public boolean differe() { return true; }

    @Override
    public void recommencer() {
        n = 0;
        parole = false;
        texte = "";
    }

    @Override
    public boolean ecouter(float[] x, int m) {
        if (n + m > son.length) son = Arrays.copyOf(son, Math.max(n + m, son.length * 2));
        System.arraycopy(x, 0, son, n, m);
        n += m;
        parole = true;
        return false;
    }

    @Override
    public void silence() {
        parole = false;
        if (n <= AVANT) return;
        System.arraycopy(son, n - AVANT, son, 0, AVANT);
        n = AVANT;
    }

    @Override
    public void finir(float calme) throws OrtException {
        texte = "";
        if (!parole) return; // rien n'a été dit : le modèle inventerait quelque chose
        int m = n - Math.max(0, (int) ((calme - 0.4f) * 16000));
        if (m < 4000) return;
        texte = lire(spectre(son, m));
    }

    @Override public String texte() { return texte; }

    private String lire(float[][] s) throws OrtException {
        float[] x = new float[s.length * BANDES];
        for (int i = 0; i < s.length; i++) System.arraycopy(s[i], 0, x, i * BANDES, BANDES);
        StringBuilder b = new StringBuilder();
        Map<String, OnnxTensor> in = new HashMap<>();
        in.put("x", OnnxTensor.createTensor(env, FloatBuffer.wrap(x), new long[]{1, s.length, BANDES}));
        in.put("x_len", OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{s.length}), new long[]{1}));
        try (OrtSession.Result e = enc.run(in)) {
            for (OnnxTensor t : in.values()) t.close();
            OnnxTensor vide = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), new long[]{1, 0, LARGEUR});
            OrtSession.Result avant = null;
            int max = consigne.length + 20 + s.length / 12, y = 0;
            try {
                for (int k = 0; k < max; k++) {
                    int t = k < consigne.length ? consigne[k] : y;
                    Map<String, OnnxTensor> d = new HashMap<>();
                    for (int i = 0; i < COUCHES; i++)
                        d.put("decoder_mems_list_" + i, avant == null ? vide : (OnnxTensor) avant.get("next_decoder_mem_list_" + i).get());
                    d.put("enc_states", (OnnxTensor) e.get("enc_states").get());
                    d.put("enc_mask", (OnnxTensor) e.get("enc_mask").get());
                    OrtSession.Result r;
                    try (OnnxTensor q = OnnxTensor.createTensor(env, IntBuffer.wrap(new int[]{t, k}), new long[]{1, 2})) {
                        d.put("decoder_input_ids", q);
                        r = dec.run(d);
                    }
                    if (avant != null) avant.close();
                    avant = r;
                    if (k < consigne.length - 1) continue;
                    FloatBuffer l = ((OnnxTensor) r.get("logits").get()).getFloatBuffer();
                    y = -1;
                    for (int i = 0; i < l.limit(); i++) {
                        // une voix a été repérée : le modèle n'a pas le droit de répondre « rien »
                        if (i == FIN ? b.length() == 0 : i >= signes.length || !lisible(signes[i])) continue;
                        if (y < 0 || l.get(i) > l.get(y)) y = i;
                    }
                    if (y == FIN) break;
                    b.append(signes[y]);
                }
            } finally {
                if (avant != null) avant.close();
                vide.close();
            }
        }
        return b.toString().replace('▁', ' ').replace('’', '\'').replaceAll("(?<=\\p{L}) - (?=\\p{L})", "-").trim();
    }

    private static boolean lisible(String s) { return s != null && !s.isEmpty() && !s.startsWith("<|") && !s.equals("<unk>") && !s.equals("<pad>"); }

    // ---------------------------------------------------------------- son → images de 10 ms

    private static double hz(double m) { return m < 15 ? m * 200 / 3 : 1000 * Math.exp((m - 15) * Math.log(6.4) / 27); }

    private static float[][] filtres;
    private static int[] premiers;

    private static synchronized void preparer() {
        if (filtres != null) return;
        double haut = 15 + Math.log(8) / (Math.log(6.4) / 27);
        float[][] f = new float[BANDES][];
        premiers = new int[BANDES];
        for (int b = 0; b < BANDES; b++) {
            double g = hz(haut * b / (BANDES + 1)), c = hz(haut * (b + 1) / (BANDES + 1)), d = hz(haut * (b + 2) / (BANDES + 1));
            int de = (int) Math.ceil(g * N / 16000), a = Math.min(N / 2, (int) (d * N / 16000));
            premiers[b] = de;
            f[b] = new float[Math.max(0, a - de + 1)];
            for (int i = de; i <= a; i++) {
                double h = i * 16000.0 / N;
                f[b][i - de] = (float) (Math.max(0, Math.min((h - g) / (c - g), (d - h) / (d - c))) * 2 / (d - g));
            }
        }
        filtres = f;
    }

    static float[][] spectre(float[] x, int n) {
        preparer();
        float[][] r = brut(x, n);
        // chaque bande ramenée à la même échelle sur toute la phrase
        for (int b = 0; b < BANDES; b++) {
            double m = 0, v = 0;
            for (float[] f : r) m += f[b];
            m /= r.length;
            for (float[] f : r) v += (f[b] - m) * (f[b] - m);
            double e = Math.sqrt(v / Math.max(1, r.length - 1)) + 1e-5;
            for (float[] f : r) f[b] = (float) ((f[b] - m) / e);
        }
        return r;
    }

    static float[][] brut(float[] x, int n) {
        preparer();
        float[][] r = new float[n / PAS + 1][BANDES];
        float[] re = new float[N], im = new float[N], p = new float[N / 2 + 1];
        for (int t = 0; t < r.length; t++) {
            Arrays.fill(re, 0);
            Arrays.fill(im, 0);
            for (int i = 0; i < 400; i++) {
                int k = t * PAS - 200 + i;
                if (k < 0 || k >= n) continue;
                float v = k == 0 ? x[0] : x[k] - 0.97f * x[k - 1];
                re[56 + i] = v * (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / 399));
            }
            Spectre.fourier(re, im);
            for (int i = 0; i <= N / 2; i++) p[i] = re[i] * re[i] + im[i] * im[i];
            for (int b = 0; b < BANDES; b++) {
                double e = 0;
                for (int i = 0; i < filtres[b].length; i++) e += filtres[b][i] * p[premiers[b] + i];
                r[t][b] = (float) Math.log(e + 5.9604645e-8);
            }
        }
        return r;
    }

    @Override
    public void close() {
        try { enc.close(); dec.close(); } catch (OrtException ignored) { }
    }
}
