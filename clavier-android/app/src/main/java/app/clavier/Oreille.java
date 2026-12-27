package app.clavier;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

/** Transforme le son en texte au fur et à mesure, sur le téléphone (modèle Kroko, de Banafo). */
final class Oreille implements Moteur {

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession enc, dec, join;
    private final String[] signes;
    private final int image, avance;
    private final Map<String, OnnxTensor> etat = new LinkedHashMap<>();
    private OrtSession.Result garde;
    private Spectre spectre = new Spectre();
    private final ArrayList<float[]> images = new ArrayList<>();
    private final ArrayList<Integer> texte = new ArrayList<>();
    private float[][] contexte;
    /** Durée écoulée depuis le dernier signe reconnu, en secondes. */
    float silence;

    Oreille(File dossier, int fils) throws Exception {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(fils);
        o.setInterOpNumThreads(1);
        enc = env.createSession(new File(dossier, "encoder.onnx").getPath(), o);
        dec = env.createSession(new File(dossier, "decoder.onnx").getPath(), o);
        join = env.createSession(new File(dossier, "joiner.onnx").getPath(), o);
        Map<String, String> m = enc.getMetadata().getCustomMetadata();
        image = Integer.parseInt(m.get("T"));
        avance = Integer.parseInt(m.get("decode_chunk_len"));
        HashMap<Integer, String> s = new HashMap<>();
        int max = 0;
        for (String l : new String(Files.readAllBytes(new File(dossier, "tokens.txt").toPath()), StandardCharsets.UTF_8).split("\n")) {
            int k = l.lastIndexOf(' ');
            if (k < 0) continue;
            int id = Integer.parseInt(l.substring(k + 1).trim());
            s.put(id, l.substring(0, k));
            max = Math.max(max, id);
        }
        signes = new String[max + 1];
        for (Map.Entry<Integer, String> e : s.entrySet()) signes[e.getKey()] = e.getValue();
        recommencer();
    }

    /** Oublie tout : nouvelle dictée. */
    @Override
    public void recommencer() throws OrtException {
        liberer();
        for (Map.Entry<String, NodeInfo> e : enc.getInputInfo().entrySet()) {
            if (e.getKey().equals("x")) continue;
            TensorInfo t = (TensorInfo) e.getValue().getInfo();
            long[] f = t.getShape().clone();
            int n = 1;
            for (int i = 0; i < f.length; i++) { if (f[i] < 0) f[i] = 1; n *= (int) f[i]; }
            etat.put(e.getKey(), t.type == OnnxJavaType.INT64 ? OnnxTensor.createTensor(env, LongBuffer.wrap(new long[n]), f)
                    : OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[n]), f));
        }
        spectre = new Spectre();
        images.clear();
        phraseSuivante();
    }

    /** Le texte lu est pris : on continue d'écouter pour la suite. */
    void phraseSuivante() throws OrtException {
        texte.clear();
        silence = 0;
        contexte = predire();
    }

    /** Ajoute du son (16 kHz, entre -1 et 1). Renvoie vrai si le texte a changé. */
    @Override
    public boolean ecouter(float[] son, int n) throws OrtException {
        spectre.ajouter(son, n);
        for (float[] f; (f = spectre.suivante()) != null; ) images.add(f);
        boolean change = false;
        while (images.size() >= image) change |= morceau();
        return change;
    }

    /** Fin de la parole : on pousse du silence pour faire sortir les derniers mots. */
    @Override
    public void finir(float calme) throws OrtException { ecouter(new float[(image + avance) * 160], (image + avance) * 160); }

    private boolean morceau() throws OrtException {
        float[] x = new float[image * Spectre.BANDES];
        for (int i = 0; i < image; i++) System.arraycopy(images.get(i), 0, x, i * Spectre.BANDES, Spectre.BANDES);
        images.subList(0, avance).clear();
        int avant = texte.size();
        OrtSession.Result r;
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), new long[]{1, image, Spectre.BANDES})) {
            Map<String, OnnxTensor> in = new LinkedHashMap<>(etat);
            in.put("x", t);
            r = enc.run(in);
        }
        float[][] sortie = ((float[][][]) r.get("encoder_out").get().getValue())[0];
        List<String> noms = new ArrayList<>(etat.keySet());
        liberer();
        garde = r;
        for (String k : noms) etat.put(k, (OnnxTensor) r.get("new_" + k).get());
        float parImage = avance * 0.01f / sortie.length;
        for (float[] s : sortie) {
            silence += parImage;
            float[] l;
            try (OnnxTensor a = OnnxTensor.createTensor(env, new float[][]{s}); OnnxTensor b = OnnxTensor.createTensor(env, contexte)) {
                Map<String, OnnxTensor> in = new HashMap<>();
                in.put("encoder_out", a);
                in.put("decoder_out", b);
                try (OrtSession.Result j = join.run(in)) { l = ((float[][]) j.get(0).getValue())[0]; }
            }
            int m = 0;
            for (int i = 1; i < l.length; i++) if (l[i] > l[m]) m = i;
            if (m == 0 || m == 4 || m == 1) continue; // rien, inconnu, fin
            texte.add(m);
            silence = 0;
            contexte = predire();
        }
        return texte.size() != avant;
    }

    private float[][] predire() throws OrtException {
        int n = texte.size();
        long[][] y = {{n > 1 ? texte.get(n - 2) : n == 1 ? 0 : -1, n > 0 ? texte.get(n - 1) : 0}};
        try (OnnxTensor t = OnnxTensor.createTensor(env, y); OrtSession.Result r = dec.run(java.util.Collections.singletonMap("y", t))) {
            return (float[][]) r.get(0).getValue();
        }
    }

    @Override
    public String texte() {
        StringBuilder b = new StringBuilder();
        for (int i : texte) if (i < signes.length && signes[i] != null) b.append(signes[i]);
        return b.toString().replace('▁', ' ').replace('’', '\'').trim();
    }

    private void liberer() {
        if (garde != null) garde.close();
        else for (OnnxTensor t : etat.values()) t.close();
        garde = null;
        etat.clear();
    }

    @Override
    public void close() {
        liberer();
        try { enc.close(); dec.close(); join.close(); } catch (OrtException ignored) { }
    }
}
