package fr.minilauncher;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.View;

/**
 * Effet de profondeur : quand on incline le téléphone, les icônes glissent un peu à
 * l'opposé, comme si elles flottaient au-dessus du fond d'écran. La position de repos suit
 * lentement la façon de tenir le téléphone : seul le mouvement compte.
 */
final class Depth implements SensorEventListener {

    private final SensorManager sm;
    private final View[] near;   // plans proches (bougent le plus)
    private final View[] far;    // plans éloignés (bougent moins)
    private final float px;
    private final float[] rot = new float[9], ori = new float[3];
    private float baseP = Float.NaN, baseR, curX, curY;
    private float lift; // décalage vers le bas en plus (accueil à portée de pouce)
    private boolean running;
    private long lastAt; // dernière mesure (ns)
    /** Les plans bougent-ils (effet de profondeur) ? Sinon seul le reflet suit l'inclinaison. */
    boolean move = true;
    /** Reçoit l'inclinaison lissée (−1..1), pour les reflets. */
    interface Tilt {
        void onTilt(float x, float y);
    }

    Tilt tilt;

    /** Décalage vertical ajouté aux plans proches (accueil abaissé). */
    void setLift(float y) {
        lift = y;
        if (!running || !move) for (View v : near) v.setTranslationY(y);
    }

    boolean running() {
        return running;
    }

    private final android.app.WallpaperManager wm;
    private View token; // vue de l'accueil, pour décaler le fond d'écran
    private float lastWx = 0.5f, lastWy = 0.5f;

    Depth(Context c, View[] near, View[] far) {
        wm = android.app.WallpaperManager.getInstance(c);
        token = near.length > 0 ? near[0] : null;
        sm = c.getSystemService(SensorManager.class);
        this.near = near;
        this.far = far;
        px = 7 * c.getResources().getDisplayMetrics().density;
    }

    void start() {
        if (sm == null) return;
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (s == null) s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (s != null) running = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
    }

    void stop() {
        if (sm != null) sm.unregisterListener(this);
        running = false;
        baseP = Float.NaN;
        lastAt = 0;
        curX = curY = 0;
        if (tilt != null) tilt.onTilt(0, 0);
        if (token != null && token.getWindowToken() != null) {
            try {
                wm.setWallpaperOffsets(token.getWindowToken(), 0.5f, 0.5f);
            } catch (RuntimeException ignored) {
            }
        }
        for (View v : near) v.animate().translationX(0).translationY(lift).setDuration(200).start();
        for (View v : far) v.animate().translationX(0).translationY(0).setDuration(200).start();
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        SensorManager.getRotationMatrixFromVector(rot, e.values);
        SensorManager.getOrientation(rot, ori);
        float pitch = ori[1], roll = ori[2];
        if (Float.isNaN(baseP)) {
            baseP = pitch;
            baseR = roll;
        }
        // Le repos rattrape doucement la tenue actuelle (environ 3 s), quelle que soit la cadence du
        // capteur : certains téléphones envoient 50 mesures par seconde, d'autres 400.
        float dt = lastAt == 0 ? 0.02f : Math.max(0f, Math.min(0.1f, (e.timestamp - lastAt) / 1e9f));
        lastAt = e.timestamp;
        float rest = 1f - (float) Math.exp(-dt / 3f), quick = 1f - (float) Math.exp(-dt / 0.09f);
        baseP += (pitch - baseP) * rest;
        baseR += (roll - baseR) * rest;
        float tx = clamp((roll - baseR) / 0.35f), ty = clamp((pitch - baseP) / 0.35f);
        curX += (tx - curX) * quick;
        curY += (ty - curY) * quick;
        if (Sheet.typing) { // l'accueil est caché : seul le reflet du panneau suit
            FolderWheelView.setTilt(curX, curY);
            return;
        }
        if (tilt != null) tilt.onTilt(curX, curY);
        if (!move) return;
        for (View v : near) {
            v.setTranslationX(-curX * px);
            v.setTranslationY(curY * px + lift);
        }
        for (View v : far) {
            v.setTranslationX(-curX * px * 0.45f);
            v.setTranslationY(curY * px * 0.45f);
        }
        // Le fond d'écran part dans l'autre sens (s'il est plus grand que l'écran) : vrai relief.
        float wx = 0.5f + curX * 0.04f, wy = 0.5f - curY * 0.04f;
        if (token != null && token.getWindowToken() != null
                && (Math.abs(wx - lastWx) > 0.0015f || Math.abs(wy - lastWy) > 0.0015f)) {
            lastWx = wx;
            lastWy = wy;
            try {
                wm.setWallpaperOffsets(token.getWindowToken(), wx, wy);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
