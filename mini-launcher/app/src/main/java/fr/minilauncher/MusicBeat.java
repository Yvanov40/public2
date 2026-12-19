package fr.minilauncher;

import android.content.Context;
import android.media.AudioManager;
import android.media.audiofx.Visualizer;

/**
 * Écoute le son joué par le téléphone (pas le micro : la sortie audio) et en tire le battement
 * des basses, pour que l'aurore ondule au rythme de la musique. Optionnel, coupé par défaut.
 */
final class MusicBeat {

    interface Listener {
        void onBeat(float level);
    }

    private Visualizer vis;
    private float level, peak = 1f;

    static boolean enabled(Context c) {
        return Store.get(c).flag("musicAurora", false)
                && c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    void start(Context c, Listener l) {
        if (vis != null || !enabled(c)) return;
        AudioManager am = c.getSystemService(AudioManager.class);
        try {
            vis = new Visualizer(0);
            vis.setCaptureSize(Visualizer.getCaptureSizeRange()[0]);
            vis.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] wave, int rate) {
                }

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int rate) {
                    if (am != null && !am.isMusicActive()) {
                        level *= 0.85f;
                        l.onBeat(level);
                        return;
                    }
                    // Basses : les premières bandes de la FFT.
                    float e = 0;
                    int bands = Math.min(8, fft.length / 2 - 1);
                    for (int i = 1; i <= bands; i++) {
                        float re = fft[2 * i], im = fft[2 * i + 1];
                        e += (float) Math.hypot(re, im);
                    }
                    e /= bands;
                    peak = Math.max(peak * 0.995f, e);
                    float target = peak > 0 ? Math.min(1f, e / peak) : 0f;
                    target = target * target; // les coups ressortent
                    level += (target - level) * (target > level ? 0.6f : 0.15f);
                    l.onBeat(level);
                }
            }, Math.min(Visualizer.getMaxCaptureRate(), 20000), false, true);
            vis.setEnabled(true);
        } catch (RuntimeException e) {
            stop();
        }
    }

    void stop() {
        if (vis == null) return;
        try {
            vis.setEnabled(false);
            vis.release();
        } catch (RuntimeException ignored) {
        }
        vis = null;
    }
}
