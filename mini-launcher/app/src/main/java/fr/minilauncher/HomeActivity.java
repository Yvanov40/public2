package fr.minilauncher;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Le launcher : fond d'écran, horloge, grille (applis, dossiers, widgets), alphabet sur les bords. */
public final class HomeActivity extends Activity
        implements HomeView.Host, AlphaStripView.Listener, FolderWheelView.Listener {

    private static final int HOST_ID = 1024;
    private static final int REQ_BIND = 1;
    private static final int REQ_CONFIGURE = 2;

    private HomeGrid grid;
    private AlphaStripView strip;
    private FolderWheelView folderWheel;
    private HomeView home;
    private boolean returning;
    private Aurora aurora;
    private ChargeFx chargeFx;
    private EdgeLight edgeLight;
    private Sky sky;
    private Relief relief; // fond en 3D
    /** Voile noir du retour de la veilleuse : l'accueil s'éclaire lentement depuis le noir. */
    private View wakeVeil;

    private void wakeFromNight() {
        long left = NightLight.leftAt;
        if (left < 0 || android.os.SystemClock.uptimeMillis() - left > 5000) return;
        NightLight.leftAt = -1;
        // Le téléphone a pu repartir au maximum : on remet sa luminosité d'avant, plusieurs fois
        // pendant que l'écran est encore noir (certains systèmes la changent avec un temps de retard).
        NightLight.restoreBrightness(this);
        for (long d : new long[]{120, 350, 800, 1600, 2600}) home.postDelayed(() -> NightLight.restoreBrightness(this), d);
        wakeVeil.animate().cancel();
        wakeVeil.bringToFront();
        wakeVeil.setVisibility(View.VISIBLE);
        wakeVeil.setAlpha(1f);
        // Lent au début (les yeux sont habitués au noir), puis plus franc.
        wakeVeil.animate().alpha(0f).setStartDelay(150).setDuration(1100)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.8f))
                .withEndAction(() -> wakeVeil.setVisibility(View.GONE)).start();
    }
    private Season season;
    private final MusicBeat music = new MusicBeat();

    // ------------------------------------------------------------ veille nocturne

    private View nightVeil;
    private android.animation.ValueAnimator breath;
    private final Runnable nightTick = new Runnable() {
        @Override
        public void run() {
            updateNight();
            home.postDelayed(this, 60_000);
        }
    };

    /** 0 le jour, 1 de 22 h à 6 h, avec une heure de transition de chaque côté. */
    private static float nightAmount() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        float h = c.get(java.util.Calendar.HOUR_OF_DAY) + c.get(java.util.Calendar.MINUTE) / 60f;
        if (h >= 22f || h < 6f) return 1f;
        if (h >= 21f) return h - 21f;
        if (h < 7f) return 7f - h;
        return 0f;
    }

    /**
     * La nuit, l'accueil s'assombrit doucement et les icônes respirent très lentement, comme un
     * appareil en veille. Le jour, tout redevient normal.
     */
    private void updateNight() {
        Store st = Store.get(this);
        float n = st.flag("nightMode", true) ? nightAmount() : 0f;
        nightVeil.animate().alpha(0.32f * n).setDuration(1200).start();
        if (n > 0.3f && st.speedFactor() != 0f) {
            if (breath == null) {
                breath = android.animation.ValueAnimator.ofFloat(1f, 0.8f);
                breath.setDuration(3600);
                breath.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                breath.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                breath.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                breath.addUpdateListener(a -> grid.setAlpha((float) a.getAnimatedValue()));
                breath.start();
            }
        } else {
            stopBreath();
        }
    }

    private void stopBreath() {
        if (breath != null) breath.cancel();
        breath = null;
        grid.setAlpha(1f);
    }
    /** Secousse du téléphone (accéléromètre) : les icônes rebondissent. */
    private final Shaker shaker = new Shaker();

    private final class Shaker implements android.hardware.SensorEventListener {
        private long firstAt, lastShake;
        private int hits;
        private boolean on;

        void start() {
            if (on || !Store.get(HomeActivity.this).flag("shakeFx", true)) return;
            android.hardware.SensorManager sm = getSystemService(android.hardware.SensorManager.class);
            android.hardware.Sensor s = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
            if (s != null) on = sm.registerListener(this, s, android.hardware.SensorManager.SENSOR_DELAY_UI);
        }

        void stop() {
            if (!on) return;
            android.hardware.SensorManager sm = getSystemService(android.hardware.SensorManager.class);
            if (sm != null) sm.unregisterListener(this);
            on = false;
        }

        @Override
        public void onSensorChanged(android.hardware.SensorEvent e) {
            float g = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
            if (Math.abs(g - 9.81f) < 11f) return; // il faut une vraie secousse
            long now = android.os.SystemClock.uptimeMillis();
            if (now - firstAt > 600) {
                firstAt = now;
                hits = 0;
            }
            if (++hits >= 3 && now - lastShake > 1500) {
                lastShake = now;
                hits = 0;
                if (!hasWindowFocus()) return;
                grid.shake();
                season.clearSnow();
                ModuleFx.shake();
                // L'horloge saute aussi, et retombe en gelée.
                clockBox.animate().cancel();
                clockBox.setRotation((float) (Math.random() - 0.5) * 10f);
                clockBox.setScaleX(1.08f);
                clockBox.setScaleY(0.94f);
                clockBox.animate().rotation(0).scaleX(1f).scaleY(1f).setDuration(650)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(3.5f)).start();
                aurora.poke(home.getWidth() / 2f, home.getHeight() / 2f);
                Haptics.play(home, android.view.HapticFeedbackConstants.LONG_PRESS);
            }
        }

        @Override
        public void onAccuracyChanged(android.hardware.Sensor s, int a) {
        }
    }
    private long chargePendingAt;
    /** Chargeur branché : l'animation tout de suite si l'accueil est visible, sinon au retour. */
    private final android.content.BroadcastReceiver powerReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, Intent i) {
            if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) {
                // Déverrouillage : la lumière fait le tour de l'écran, aux couleurs de l'accent.
                if (edgeLight != null && Store.get(HomeActivity.this).flag("unlockLight", true)) {
                    home.postDelayed(() -> {
                        if (hasWindowFocus()) edgeLight.play(Store.get(HomeActivity.this).accent());
                    }, 280);
                }
                return;
            }
            if (chargeFx == null) return;
            if (hasWindowFocus()) chargeFx.play();
            else chargePendingAt = android.os.SystemClock.uptimeMillis();
        }
    };
    private Depth depth;
    private SphereView sphere;
    private MosaicView mosaic;
    private ArcView arc;
    private SearchPill pill;

    @Override
    public void onGesturePrevious() {
        Actions.run(this, Actions.PREVIOUS, null);
    }

    @Override
    public void onSearchPill(boolean voice) {
        if (!voice) {
            AppSearch.show(this, repository.cached());
            return;
        }
        try {
            startActivity(new Intent(android.speech.RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException e2) {
                Toast.makeText(this, "Pas de recherche vocale sur ce téléphone", Toast.LENGTH_SHORT).show();
            }
        }
    }
    private SphereView people;

    private boolean reach;
    private float reachY;

    /**
     * Accueil à portée de pouce : toute la grille descend vers le bas de l'écran (les icônes
     * du haut deviennent atteignables) ; elle remonte au prochain toucher dans le vide, au
     * lancement d'une appli, ou en refaisant le geste.
     */
    void toggleReach() {
        setReach(!reach);
    }

    private void setReach(boolean on) {
        if (on == reach) return;
        reach = on;
        float dp = getResources().getDisplayMetrics().density;
        float target = on ? Math.max(0f, home.getHeight() * 0.36f) : 0f;
        float f = Math.max(0.01f, Store.get(this).speedFactor());
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(reachY, target);
        va.setDuration((long) (320 * f));
        va.setInterpolator(new android.view.animation.OvershootInterpolator(on ? 1.1f : 0.6f));
        va.addUpdateListener(an -> {
            reachY = (float) an.getAnimatedValue();
            if (depth != null && depth.running()) depth.setLift(reachY);
            else grid.setTranslationY(reachY);
            clockBox.setAlpha(1f - Math.min(1f, reachY / (120 * dp))); // l'horloge s'efface pour laisser place
        });
        va.start();
        if (Store.get(this).haptic()) home.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
    }

    @Override
    public void onEmptyTap() {
        if (reach) setReach(false);
    }

    @Override
    public void onEmptyTouch(float x, float y) {
        aurora.poke(x, y);
        grid.flashAt(x, y);
        if (grid.glintMode() != 0) ModuleFx.flash(x, y);
        season.poke(x, y);
    }

    @Override
    public void onNeedContacts() {
        Toast.makeText(this, "Autorise l'accès aux contacts pour la bulle contacts", Toast.LENGTH_LONG).show();
        requestPermissions(new String[]{android.Manifest.permission.READ_CONTACTS}, 88);
    }
    private AppRepository repository;
    private AppWidgetHost widgetHost;
    private AppWidgetManager widgetManager;
    private LinearLayout clockBox;
    private View scrim;
    private View wallDim, bottomScrim; // assombrissement du fond, voile dégradé en bas
    private android.app.WallpaperManager.OnColorsChangedListener colorsListener;
    private TextClock clockTime, clockDate;
    private ClockInk ink;

    private int pendingWidgetId = -1;
    private AppWidgetProviderInfo pendingInfo;

    private final AppRepository.Callback callback = new AppRepository.Callback() {
        @Override
        public void onAppsChanged(List<AppRepository.AppEntry> apps) {
            if (isDestroyed()) return;
            grid.setApps(apps);
            strip.setApps(apps);
            if (mosaic != null) mosaic.refresh();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        // Presque transparent plutôt que transparent : certains systèmes (HyperOS) remplacent la
        // transparence totale par leur propre bandeau.
        window.setNavigationBarColor(0x01000000);
        window.setStatusBarColor(0x01000000);
        if (Build.VERSION.SDK_INT >= 29) {
            // Pas de bandeau clair ajouté par Android derrière les barres : le fond d'écran reste visible.
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }

        widgetHost = new AppWidgetHost(this, HOST_ID);
        widgetManager = AppWidgetManager.getInstance(this);

        grid = new HomeGrid(this, widgetHost);
        strip = new AlphaStripView(this);
        strip.setListener(this);
        folderWheel = new FolderWheelView(this);
        folderWheel.setListener(this);
        home = new HomeView(this, grid, strip, folderWheel, this);
        Store.onLayoutChanged = () -> home.post(this::offerUndo);
        sphere = new SphereView(this);
        home.setSphere(sphere);
        mosaic = new MosaicView(this);
        mosaic.setFocus(() -> focusHome(true), () -> focusHome(false));
        home.setMosaic(mosaic);
        pill = new SearchPill(this);
        home.setPill(pill);
        arc = new ArcView(this);
        arc.setFocus(() -> focusHome(true), () -> focusHome(false));
        home.setArc(arc);
        people = new SphereView(this, true);
        home.setPeople(people);
        home.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        clockBox = clock();
        home.addView(clockBox, 0);
        scrim = new View(this);
        scrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x80000000, 0x40000000, 0x00000000}));
        home.addView(scrim, 0, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                (int) (150 * getResources().getDisplayMetrics().density), Gravity.TOP));
        aurora = new Aurora(this);
        home.addView(aurora, 0, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        bottomScrim = new View(this);
        bottomScrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0x99000000, 0x4D000000, 0x00000000}));
        home.addView(bottomScrim, 0, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                (int) (260 * getResources().getDisplayMetrics().density), Gravity.BOTTOM));
        wallDim = new View(this);
        home.addView(wallDim, 0, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        sky = new Sky(this);
        home.addView(sky, 0, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        relief = new Relief(this);
        home.addView(relief, 1, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT)); // devant le ciel, derrière tout le reste
        // Effets de saison : juste au-dessus de l'aurore, sous les icônes.
        season = new Season(this);
        season.grid = grid;
        nightVeil = new View(this);
        nightVeil.setBackgroundColor(0xFF000008);
        nightVeil.setAlpha(0f);
        home.addView(nightVeil, home.indexOfChild(season) + 1, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        home.addView(season, home.indexOfChild(aurora) + 1, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (Build.VERSION.SDK_INT >= 27) {
            colorsListener = (colors, which) -> applyAppearance();
            android.app.WallpaperManager.getInstance(this).addOnColorsChangedListener(colorsListener,
                    new android.os.Handler(android.os.Looper.getMainLooper()));
        }
        home.setClock(clockBox, this::openAlarms);
        // La grille commence juste sous l'horloge.
        clockBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateGridTop());
        setContentView(home);
        wakeVeil = new View(this);
        wakeVeil.setBackgroundColor(Color.BLACK);
        wakeVeil.setVisibility(View.GONE);
        home.addView(wakeVeil, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        edgeLight = new EdgeLight(this);
        home.addView(edgeLight, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        chargeFx = new ChargeFx(this);
        home.addView(chargeFx, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        android.content.IntentFilter pf = new android.content.IntentFilter(Intent.ACTION_POWER_CONNECTED);
        pf.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(powerReceiver, pf, android.content.Context.RECEIVER_EXPORTED);
        else registerReceiver(powerReceiver, pf);
        preferFastestRefresh();

        Badges.addListener(badgeListener);
        repository = AppRepository.get(this);
        grid.setApps(repository.cached());
        strip.setApps(repository.cached());
        grid.reload();
    }

    // ------------------------------------------------------------ lisibilité

    /** Le fond d'écran est-il clair (texte foncé conseillé) ? D'après les couleurs qu'Android en extrait. */
    private boolean wallpaperIsLight() {
        if (Relief.covers(this)) return Store.get(this).flag("reliefLight", false);
        if (Build.VERSION.SDK_INT < 27) return false;
        try {
            android.app.WallpaperColors wc = android.app.WallpaperManager.getInstance(this)
                    .getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM);
            if (wc == null) return false;
            if (Build.VERSION.SDK_INT >= 31) {
                return (wc.getColorHints() & android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0;
            }
            return wc.getPrimaryColor().luminance() > 0.6f;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Couleur des icônes de la barre d'état, de l'horloge et des noms d'applis ; voile en haut. */
    private void applyAppearance() {
        Store st = Store.get(this);
        boolean light = wallpaperIsLight();
        boolean withScrim = st.topScrim();
        int bar = st.barIcons();
        boolean darkIcons = bar == 2 || (bar == 0 && light && !withScrim);
        boolean darkNav = darkIcons && st.navKeys() == 0;
        int t = st.homeText();
        boolean darkText = t == 2 || (t == 0 && light);

        int layout = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (Build.VERSION.SDK_INT >= 30) {
            home.setSystemUiVisibility(layout);
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                int value = (darkIcons ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0)
                        | (darkNav ? android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0);
                c.setSystemBarsAppearance(value, mask);
            }
        } else {
            home.setSystemUiVisibility(layout | (darkIcons ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0)
                    | (darkNav ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        }

        float dp = getResources().getDisplayMetrics().density;
        int color = darkText ? 0xFF15171C : Color.WHITE;
        int shadow = darkText ? 0x55FFFFFF : 0x66000000;
        clockTime.setTextColor(color);
        clockTime.setShadowLayer(6 * dp, 0, dp, shadow);
        clockDate.setTextColor(color);
        clockDate.setShadowLayer(6 * dp, 0, dp, shadow);
        if (ink == null) ink = new ClockInk(clockTime, clockDate);
        ink.apply(Store.get(this).num("clockInk", 0));
        scrim.setVisibility(withScrim ? View.VISIBLE : View.GONE);
        Store.updateAutoAccent(this);
        Store look = Store.get(this);
        bottomScrim.setVisibility(look.bottomScrim() ? View.VISIBLE : View.GONE);
        wallDim.setBackgroundColor(Color.argb((int) (255 * Math.min(90, look.wallDim()) / 100f), 0, 0, 0));
        if (HomeGrid.darkText != darkText) {
            HomeGrid.darkText = darkText;
            grid.reload();
        }
    }

    /** Nouveaux nombres de notifications : on redessine les pastilles. */
    private final Runnable badgeListener = () -> {
        if (isDestroyed()) return;
        grid.invalidateIcons();
        strip.invalidate();
        folderWheel.invalidate();
        // L'icône qui reçoit une notification frétille ; le temps que la pastille fasse son saut.
        java.util.Set<String> popped = Badges.justPopped();
        grid.wiggle(popped);
        // Bords lumineux de la couleur de l'appli, si l'accueil est affiché.
        if (!popped.isEmpty() && hasWindowFocus() && edgeLight != null) {
            String pkg = popped.iterator().next();
            int col = Store.get(this).accent();
            for (AppRepository.AppEntry e : repository.cached()) {
                if (e.component.getPackageName().equals(pkg)) {
                    col = HomeGrid.dominant(e);
                    break;
                }
            }
            edgeLight.play(col);
        }
        if (Store.get(this).speedFactor() != 0f) {
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(Badges.POP_MS + 60);
            a.addUpdateListener(v -> {
                if (!isDestroyed()) grid.invalidateIcons();
            });
            a.start();
        }
    };

    @Override
    protected void onDestroy() {
        Store.onLayoutChanged = null;
        try {
            unregisterReceiver(powerReceiver);
        } catch (RuntimeException ignored) {
        }
        Badges.removeListener(badgeListener);
        if (colorsListener != null && Build.VERSION.SDK_INT >= 27) {
            android.app.WallpaperManager.getInstance(this).removeOnColorsChangedListener(colorsListener);
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------ horloge

    private void updateGridTop() {
        float dp = getResources().getDisplayMetrics().density;
        grid.setTopOffset(clockBox.getVisibility() == View.VISIBLE ? clockBox.getBottom() + 12 * dp : 0);
    }

    /** Applique les réglages de l'horloge (taille, alignement, date, masquée). */
    private void applyClockSettings() {
        Store store = Store.get(this);
        float dp = getResources().getDisplayMetrics().density;
        clockBox.setVisibility(store.clock() ? View.VISIBLE : View.GONE);
        int size = store.clockSize();
        int style = store.clockStyle();
        clockDate.setVisibility(store.clockDate() ? View.VISIBLE : View.GONE);
        int align = store.clockAlign();
        int g = align == 1 ? Gravity.CENTER_HORIZONTAL : align == 2 ? Gravity.END : Gravity.START;
        clockBox.setGravity(g);
        clockTime.setGravity(g);
        clockDate.setGravity(g);
        // Ordre : heure puis date, sauf « Date en tête ». (La carte peut les avoir gardées.)
        for (View v : new View[]{clockTime, clockDate}) {
            if (v.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) v.getParent()).removeView(v);
        }
        clockBox.removeAllViews();
        clockBox.setBackground(null);
        clockBox.setPadding((int) (28 * dp), (int) (48 * dp), (int) (28 * dp), 0);
        clockTime.setLetterSpacing(0f);
        clockDate.setLetterSpacing(0f);
        clockTime.setIncludeFontPadding(true);
        clockTime.setLineSpacing(0, 1f);
        String time = "HH:mm", time12 = "h:mm", date = "EEE d MMM";
        Typeface face = Typeface.create("sans-serif", Typeface.NORMAL);
        Typeface dateFace = Typeface.create("sans-serif", Typeface.NORMAL);
        float dateSize = Math.max(13, size * 0.3f);
        boolean dateFirst = false;
        switch (style) {
            case 1: // Fine
                face = Typeface.create("sans-serif-thin", Typeface.NORMAL);
                size = (int) (size * 1.25f);
                dateFace = Typeface.create("sans-serif-light", Typeface.NORMAL);
                break;
            case 2: // Grasse
                face = Typeface.create("sans-serif-black", Typeface.NORMAL);
                clockTime.setLetterSpacing(-0.03f);
                dateFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);
                break;
            case 3: // Empilée
                face = Typeface.create("sans-serif-light", Typeface.NORMAL);
                time = "HH\nmm";
                time12 = "hh\nmm";
                size = (int) (size * 1.3f);
                clockTime.setIncludeFontPadding(false);
                clockTime.setLineSpacing(0, 0.82f);
                break;
            case 4: // Date en tête
                face = Typeface.create("sans-serif-light", Typeface.NORMAL);
                date = "EEEE d MMMM";
                dateFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);
                clockDate.setLetterSpacing(0.18f);
                dateSize = Math.max(12, size * 0.22f);
                dateFirst = true;
                break;
            case 5: // Carte
                face = Typeface.create("sans-serif-light", Typeface.NORMAL);
                size = (int) (size * 0.8f);
                date = "EEEE d MMMM";
                break;
            case 6: // Numérique
                face = Typeface.MONOSPACE;
                clockTime.setLetterSpacing(0.05f);
                dateFace = Typeface.MONOSPACE;
                date = "EEE dd/MM";
                break;
            case 7: // Une ligne
                face = Typeface.create("sans-serif-medium", Typeface.NORMAL);
                size = (int) (size * 0.5f);
                time = "HH:mm  ·  EEE d MMM";
                time12 = "h:mm  ·  EEE d MMM";
                break;
            default:
                break;
        }
        clockTime.setFormat24Hour(time);
        clockTime.setFormat12Hour(time12);
        clockDate.setFormat24Hour(date);
        clockDate.setFormat12Hour(date);
        clockTime.setTypeface(face);
        clockDate.setTypeface(dateFace);
        clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        clockDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, dateSize);
        if (style == 7) clockDate.setVisibility(View.GONE);
        if (dateFirst) {
            clockBox.addView(clockDate);
            clockBox.addView(clockTime);
        } else {
            clockBox.addView(clockTime);
            clockBox.addView(clockDate);
        }
        if (style == 5) {
            android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
            card.setColor(HomeGrid.darkText ? 0x55FFFFFF : 0x44000000);
            card.setCornerRadius(26 * dp);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            inner.setGravity(g);
            inner.setBackground(card);
            inner.setPadding((int) (22 * dp), (int) (14 * dp), (int) (22 * dp), (int) (16 * dp));
            clockBox.removeAllViews();
            clockBox.setPadding((int) (16 * dp), (int) (44 * dp), (int) (16 * dp), 0);
            inner.addView(clockTime);
            inner.addView(clockDate);
            clockBox.addView(inner);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) clockBox.getLayoutParams();
        lp.gravity = Gravity.TOP | g;
        clockBox.setLayoutParams(lp);
        updateGridTop();
    }

    /** Toucher l'horloge : l'appli choisie dans les réglages, sinon l'horloge du téléphone. */
    /**
     * Fluidité : demande au téléphone son mode d'affichage le plus rapide (120 Hz sur les écrans
     * qui le permettent), à la même définition. Sans cela, l'accueil peut rester à 60 Hz.
     */
    private void preferFastestRefresh() {
        try {
            android.view.Display d = Build.VERSION.SDK_INT >= 30 ? getDisplay() : getWindowManager().getDefaultDisplay();
            if (d == null) return;
            android.view.Display.Mode cur = d.getMode(), best = cur;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate()) best = m;
            }
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            getWindow().setAttributes(lp);
        } catch (RuntimeException ignored) {
        }
    }

    private void openAlarms() {
        // L'horloge rebondit sous le doigt.
        float f = Store.get(this).speedFactor();
        if (f != 0f) {
            clockBox.setScaleX(0.93f);
            clockBox.setScaleY(0.93f);
            clockBox.animate().scaleX(1f).scaleY(1f).setDuration((long) (320 * f))
                    .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
        }
        AppRepository.AppEntry app = appByKey(Store.get(this).clockApp());
        if (app == null) app = defaultClockApp();
        if (app != null && Launcher.launch(this, app, null, home)) return;
        try {
            startActivity(new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Toast.makeText(this, "Choisis l'appli de l'horloge dans Réglages > Accueil", Toast.LENGTH_LONG).show();
        }
    }

    /** L'appli Horloge installée : celle qui gère les alarmes, ou une appli « clock ». */
    private AppRepository.AppEntry defaultClockApp() {
        String pkg = null;
        try {
            android.content.pm.ResolveInfo r = getPackageManager().resolveActivity(
                    new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS), 0);
            if (r != null && r.activityInfo != null && !"android".equals(r.activityInfo.packageName)) {
                pkg = r.activityInfo.packageName;
            }
        } catch (RuntimeException ignored) {
        }
        AppRepository.AppEntry guess = null;
        for (AppRepository.AppEntry e : repository.cached()) {
            String p = e.component.getPackageName();
            if (p.equals(pkg)) return e;
            if (guess == null && p.contains("deskclock")) guess = e;
        }
        if (guess != null) return guess;
        for (AppRepository.AppEntry e : repository.cached()) {
            if (e.component.getPackageName().toLowerCase().contains("clock")) return e;
        }
        return null;
    }

    private LinearLayout clock() {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (28 * dp), (int) (48 * dp), (int) (28 * dp), 0);
        TextClock time = new TextClock(this);
        time.setFormat24Hour("HH:mm");
        time.setFormat12Hour("h:mm");
        time.setTextColor(Color.WHITE);
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 60);
        time.setShadowLayer(6 * dp, 0, dp, 0x66000000);
        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEE d MMM");
        date.setFormat12Hour("EEE d MMM");
        date.setTextColor(Color.WHITE);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        date.setShadowLayer(6 * dp, 0, dp, 0x66000000);
        box.addView(time);
        box.addView(date);
        clockTime = time;
        clockDate = date;
        // Changement de minute : les chiffres tombent doucement à leur place.
        time.addTextChangedListener(new android.text.TextWatcher() {
            private String before = "";

            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
                before = s.toString();
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                float f = Store.get(HomeActivity.this).speedFactor();
                if (f == 0f || before.isEmpty() || before.equals(s.toString()) || !time.isShown()) return;
                time.setTranslationY(-10 * dp);
                time.setAlpha(0.35f);
                time.animate().translationY(0f).alpha(1f).setDuration((long) (520 * f))
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
            }
        });
        box.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));
        return box;
    }

    // ------------------------------------------------------------ cycle de vie

    @Override
    protected void onStart() {
        super.onStart();
        wakeFromNight();
        try {
            widgetHost.startListening();
        } catch (RuntimeException ignored) {
        }
        Store.get(this).pruneFolders();
        sphere.invalidate(); // bulle affichée ou masquée selon les réglages
        aurora.invalidate(); // l'aurore reprend son mouvement
        sky.invalidate(); // le ciel se remet à l'heure
        relief.reload();
        home.removeCallbacks(nightTick);
        home.post(nightTick); // veille nocturne
        season.invalidate();
        mosaic.invalidate();
        arc.invalidate();
        pill.invalidate();
        people.invalidate();
        if (returning) {
            returning = false;
            // Après la mise en place de la grille : l'accueil revient en vague, l'horloge glisse.
            home.post(() -> {
                float[] lp = grid.launchPoint(); // l'onde part de l'appli qu'on quitte
                grid.animateIn();
                grid.postDelayed(grid::sweep, 180); // un éclat balaie les icônes
                ModuleFx.sweep(); // … et les modules, dans la même lumière
                pill.wake();
                // Onde d'arrivée depuis le bas de l'écran, avec la vague des icônes.
                if (lp != null) startWave(lp[0] + grid.getLeft() + grid.getTranslationX(),
                        lp[1] + grid.getTop() + grid.getTranslationY(), 900);
                else startWave(home.getWidth() / 2f, home.getHeight() * 1.02f, 900);
                sphere.pop();
                float f = Store.get(this).speedFactor();
                if (f != 0f) {
                    clockBox.setAlpha(0f);
                    clockBox.setTranslationY(-14 * getResources().getDisplayMetrics().density);
                    clockBox.animate().alpha(1f).translationY(0f).setDuration((long) (360 * f))
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f)).start();
                    // La date arrive juste après l'heure.
                    clockDate.setAlpha(0f);
                    clockDate.setTranslationX(-12 * getResources().getDisplayMetrics().density);
                    clockDate.animate().alpha(1f).translationX(0f).setStartDelay((long) (140 * f))
                            .setDuration((long) (320 * f)).start();
                }
            });
        }
        applyClockSettings();
        applyAppearance();
        KeepAliveService.sync(this);
        grid.reload();
        strip.refresh();
        home.invalidate();
        repository.refresh(callback);
    }

    @Override
    protected void onStop() {
        super.onStop();
        returning = true; // au prochain retour sur l'accueil : la vague d'entrée
        if (ink != null) ink.stop(); // l'aurore des chiffres s'arrête hors de l'accueil
        home.removeCallbacks(nightTick);
        stopBreath();
        try {
            widgetHost.stopListening();
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        closeOverlays(); // bouton Accueil
    }

    @Override
    protected void onPause() {
        super.onPause();
        closeOverlays();
        if (depth != null) depth.stop();
        shaker.stop();
        music.stop();
    }

    /** Le clavier de la recherche est parti : l'accueil reprend vie. */
    void thaw() {
        for (View v : new View[]{relief, aurora, season}) if (v != null) v.invalidate();
        MiniView.wakeAll(null);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && Sheet.typing) {
            Sheet.typing = false;
            thaw();
        }
        // Branché écran éteint ou dans une appli : l'animation joue en revenant (dans la minute).
        if (hasFocus && chargePendingAt > 0) {
            boolean recent = android.os.SystemClock.uptimeMillis() - chargePendingAt < 60_000;
            chargePendingAt = 0;
            if (recent && chargeFx != null) home.postDelayed(chargeFx::play, 450);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        startSensors();
    }

    /** Fond d'écran : la photo en 3D du launcher, ou le fond du téléphone. */
    private void wallpaperMenu() {
        Store st = Store.get(this);
        boolean on = Relief.covers(this);
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add(on ? "Changer la photo en 3D…" : "Photo en 3D…");
        acts.add(() -> Relief.pick(this));
        if (on) {
            names.add("Enlever la photo en 3D");
            acts.add(() -> {
                st.setNum("relief", 0);
                reliefChanged();
            });
        } else if (Relief.hasPhoto(this)) {
            names.add("Remettre ma photo en 3D");
            acts.add(() -> {
                st.setNum("relief", 2);
                reliefChanged();
            });
        }
        names.add("Fond du téléphone…");
        acts.add(() -> {
            try {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Fond d'écran"));
            } catch (RuntimeException e) {
                Toast.makeText(this, "Aucune appli ne sait changer le fond d'écran", Toast.LENGTH_SHORT).show();
            }
        });
        Sheet.list(this, "Fond d'écran", names.toArray(new String[0]), i -> acts.get(i).run());
    }

    private void reliefChanged() {
        relief.reload();
        applyAppearance();
        startSensors();
    }

    /** Capteurs d'inclinaison et de secousse, selon les réglages. */
    private void startSensors() {
        if (depth == null) {
            depth = new Depth(this, new View[]{grid}, new View[]{clockBox});
            depth.tilt = (x, y) -> {
                grid.setGlint(x, y);
                grid.tilt3d(x, y);
                ModuleFx.tilt(x, y);
                FolderWheelView.setTilt(x, y);
                if (sky != null) sky.tilt(x, y);
                if (relief != null) relief.tilt(x, y);
                if (season != null) season.tilt(x, y);
                if (ink != null) ink.tilt(x, y);
            };
        }
        Store st = Store.get(this);
        grid.reloadGlint();
        depth.move = st.flag("depth", true);
        boolean holo = st.num("clockInk", 0) == 4 || Sky.enabled(this) || Relief.enabled(this) || st.flag("icons3d", true)
                || st.num("season", 0) != 5;
        shaker.start();
        if (MusicBeat.enabled(this)) {
            music.start(this, level -> {
                if (!Sheet.typing) aurora.setBeat(level);
            });
        } else {
            music.stop();
            aurora.setBeat(-1f);
        }
        if ((depth.move || grid.glintMode() != 0 || holo) && st.speedFactor() != 0f) depth.start();
    }

    @Override
    public void onBackPressed() {
        closeOverlays();
    }

    /** Cadre à poignées autour de l'élément : on l'étire pour changer sa taille. */
    private void startResize(Store.HomeItem item) {
        grid.startResize(item);
        Toast.makeText(this, "Étire les poignées ; touche à côté pour terminer", Toast.LENGTH_SHORT).show();
    }

    /** Appli maintenue dans la recherche : à poser sur l'accueil d'un toucher. */
    void placeOnHome(AppRepository.AppEntry app) {
        if (Store.get(this).homeLocked()) {
            Toast.makeText(this, "Accueil verrouillé", Toast.LENGTH_SHORT).show();
            return;
        }
        home.startPlacement(app);
        Toast.makeText(this, "Pose le doigt à l'endroit voulu, glisse si besoin, puis lâche",
                Toast.LENGTH_LONG).show();
    }

    private void closeOverlays() {
        if (grid.isEditing()) grid.setEditing(false);
        if (HomeView.arranging) home.setArranging(false);
        if (reach) setReach(false);
        if (arc != null) arc.dismiss();
        home.cancelPlacement();
        grid.endResize();
        Sheet.dismissAll();
        strip.close();
        folderWheel.close();
        if (mosaic != null) mosaic.dismiss();
    }

    /** Un thème vient d'être choisi : tout se remet à jour, avec une onde et un éclat. */
    private void applyTheme() {
        applyClockSettings();
        applyAppearance();
        refreshAll();
        aurora.invalidate();
        sky.invalidate();
        season.invalidate();
        pill.invalidate();
        sphere.invalidate();
        people.invalidate();
        mosaic.invalidate();
        if (depth != null) depth.stop();
        shaker.stop();
        startSensors();
        home.post(() -> {
            startWave(home.getWidth() / 2f, home.getHeight() / 2f, 900);
            grid.animateIn();
            grid.sweep();
            ModuleFx.sweep();
            pill.wake();
        });
    }

    private void refreshAll() {
        grid.reload();
        strip.refresh();
    }

    // ------------------------------------------------------------ annuler

    private android.widget.TextView undoPill;
    private final Runnable hideUndo = () -> {
        if (undoPill != null) undoPill.animate().alpha(0f).translationY(30 * getResources().getDisplayMetrics().density)
                .setDuration(220).withEndAction(() -> undoPill.setVisibility(View.GONE)).start();
    };

    /** Après un changement de l'accueil : une pastille « Annuler » pendant 5 secondes. */
    private void offerUndo() {
        if (isFinishing() || home == null) return;
        float dp = getResources().getDisplayMetrics().density;
        if (undoPill == null) {
            undoPill = new android.widget.TextView(this);
            undoPill.setText("Accueil modifié      Annuler");
            undoPill.setTextColor(Color.WHITE);
            undoPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            undoPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            undoPill.setPadding((int) (20 * dp), (int) (12 * dp), (int) (20 * dp), (int) (12 * dp));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xF01B1D26);
            bg.setCornerRadius(24 * dp);
            bg.setStroke(Math.max(1, (int) dp), (Store.get(this).accent() & 0x00FFFFFF) | 0x99000000);
            undoPill.setBackground(bg);
            undoPill.setElevation(8 * dp);
            undoPill.setOnClickListener(v -> {
                Store.get(this).undo();
                refreshAll();
                hideUndo.run();
                Toast.makeText(this, "Changement annulé", Toast.LENGTH_SHORT).show();
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = (int) (96 * dp);
            home.addView(undoPill, lp);
        }
        undoPill.removeCallbacks(hideUndo);
        if (undoPill.getVisibility() != View.VISIBLE || undoPill.getAlpha() < 1f) {
            undoPill.setVisibility(View.VISIBLE);
            undoPill.setAlpha(0f);
            undoPill.setTranslationY(30 * dp);
            undoPill.animate().alpha(1f).translationY(0f).setDuration(260)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
        }
        undoPill.bringToFront();
        undoPill.postDelayed(hideUndo, 5000);
    }

    // ------------------------------------------------------------ HomeView.Host

    @Override
    public void onGesture(String gesture) {
        if (Actions.actionFor(this, gesture) == Actions.RECENTS) {
            home.openRecents(home.getWidth() / 2f, home.getHeight() * 0.55f, null);
            return;
        }
        Actions.runGesture(this, gesture);
    }

    private AppRepository.AppEntry appByKey(String key) {
        if (key == null) return null;
        for (AppRepository.AppEntry e : repository.cached()) if (Store.key(e.component).equals(key)) return e;
        return null;
    }

    @Override
    public void onFolderAppDrop(AppRepository.AppEntry app, String folder, float x, float y, boolean moved) {
        if (Store.isSub(app.component)) {
            // Sous-dossier soulevé : lâché sur place = son menu, ailleurs = il sort du dossier.
            if (!moved) {
                Menus.folderMenu(this, app.label, grid.appsWithFolders(app.label), this::refreshAll, null, 0);
                return;
            }
            String message = grid.dropFolder(app.label, folder, x, y);
            if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            refreshAll();
            return;
        }
        if (!moved) {
            // Maintenue puis lâchée sur place : le menu de l'appli, comme avant.
            Menus.appMenu(this, app.component, app.label, folder, this::refreshAll);
            return;
        }
        String message = grid.dropApp(Store.key(app.component), folder, x, y);
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        refreshAll();
    }

    @Override
    public void onDrawing(List<float[]> points) {
        android.gesture.Gesture g = Drawings.fromPoints(points);
        AppRepository.AppEntry app = appByKey(Drawings.recognize(this, g));
        if (app != null) {
            Launcher.launch(this, app, null, home);
            return;
        }
        // Tracé inconnu : on l'apprend tout de suite.
        Sheet.apps(this, "Ce tracé ouvrira…", grid.sortedApps(), chosen -> {
            Drawings.learn(this, g, Store.key(chosen.component));
            Toast.makeText(this, "Tracé appris : dessine-le pour ouvrir " + chosen.label
                    + ". Le refaire 2 ou 3 fois l'améliore.", Toast.LENGTH_LONG).show();
        });
    }

    @Override
    public List<AppRepository.AppEntry> recentApps() {
        List<AppRepository.AppEntry> out = new ArrayList<>();
        for (Object[] r : Recents.load(this, repository.cached())) out.add((AppRepository.AppEntry) r[0]);
        return out;
    }

    @Override
    public void onHomeLongPress() {
        Store st = Store.get(this);
        boolean locked = st.homeLocked();
        Runnable lockedToast = () -> Toast.makeText(this, "Accueil verrouillé : le déverrouiller d'abord",
                Toast.LENGTH_SHORT).show();
        List<Object[]> acts = new ArrayList<>();
        acts.add(new Object[]{"＋", "Appli", false, (Runnable) () -> {
            if (locked) {
                lockedToast.run();
                return;
            }
            Menus.pickApp(this, "Ajouter à l'accueil", grid.sortedApps(), app -> {
                String key = Store.key(app.component);
                if (!st.isOnHome(key)) st.toggleHomeApp(key);
                refreshAll();
            });
        }});
        acts.add(new Object[]{"▦", "Dossier", false, (Runnable) () -> {
            if (locked) lockedToast.run();
            else Menus.newFolder(this, grid.sortedApps(), this::refreshAll);
        }});
        acts.add(new Object[]{"▭", "Widget", false, (Runnable) () -> {
            if (locked) lockedToast.run();
            else pickWidget();
        }});
        acts.add(new Object[]{"◩", "Fond d'écran", false, (Runnable) this::wallpaperMenu});
        acts.add(new Object[]{locked ? "🔓" : "🔒", locked ? "Déverrouiller la disposition" : "Verrouiller la disposition",
                false, (Runnable) () -> {
            st.setFlag(Store.HOME_LOCKED, !locked);
            Toast.makeText(this, locked ? "Disposition déverrouillée"
                    : "Disposition verrouillée : plus rien ne bouge", Toast.LENGTH_SHORT).show();
        }});
        acts.add(new Object[]{"⏻", "Verrouiller l'écran", false, (Runnable) () -> Actions.lock(this)});
        acts.add(new Object[]{"☾", "Veilleuse", false, (Runnable) () -> NightLight.start(this)});
        acts.add(new Object[]{"🔦", "Lampe", false, (Runnable) () -> Torch.show(this, false)});
        acts.add(new Object[]{"📏", "Mètre", false, (Runnable) () -> startActivity(
                new Intent(this, Tools.class).putExtra(Tools.EXTRA_TOOL, Tools.RULER))});
        acts.add(new Object[]{"◎", "Niveau", false, (Runnable) () -> startActivity(
                new Intent(this, Tools.class).putExtra(Tools.EXTRA_TOOL, Tools.LEVEL))});
        acts.add(new Object[]{"◐", "Thème", false, (Runnable) () -> Menus.choose(this, "Thème", Themes.NAMES,
                Math.max(0, Themes.current(this)), i -> {
                    Themes.apply(this, i);
                    applyTheme();
                })});
        acts.add(new Object[]{"◫", "Disposer les modules", false, (Runnable) () -> home.setArranging(true)});
        acts.add(new Object[]{"✎", "Modifier l'accueil", false, (Runnable) () -> {
            if (Store.get(this).homeLocked()) {
                Toast.makeText(this, "Déverrouille d'abord la disposition", Toast.LENGTH_SHORT).show();
                return;
            }
            grid.setEditing(true);
            Toast.makeText(this, "Déplace, retire avec « − » ; touche le vide pour finir", Toast.LENGTH_LONG).show();
        }});
        acts.add(new Object[]{"⚙", "Réglages", false, (Runnable) () -> startActivity(new Intent(this, SettingsActivity.class))});
        acts.add(new Object[]{"↓", "Mise à jour", false, (Runnable) () -> startActivity(
                new Intent(this, SettingsActivity.class).putExtra(SettingsActivity.EXTRA_PAGE, "Mise à jour"))});
        Menus.tileSheet(this, getApplicationInfo().loadIcon(getPackageManager()), 0, "Mini Launcher",
                "Version " + Store.version(this) + (locked ? " · disposition verrouillée" : ""), acts);
    }

    @Override
    public void onLiftMenu(AppRepository.AppEntry app, String folder) {
        if (Store.isSub(app.component)) {
            Menus.folderMenu(this, app.label, grid.appsWithFolders(app.label), this::refreshAll, null, 0);
            return;
        }
        Menus.appMenu(this, app.component, app.label, folder, this::refreshAll);
    }

    @Override
    public void onLaunchHomeApp(AppRepository.AppEntry app, Rect bounds) {
        if (Store.isSub(app.component)) {
            int[] loc = new int[2];
            home.getLocationOnScreen(loc);
            home.openFolderSticky(app.label, bounds.exactCenterX() - loc[0], bounds.exactCenterY() - loc[1]);
            return;
        }
        if (bounds != null) {
            int[] loc = new int[2];
            home.getLocationOnScreen(loc);
            home.ripple(bounds.exactCenterX() - loc[0], bounds.exactCenterY() - loc[1]);
        }
        grid.hop(app);
        // Si l'appli ne s'ouvre pas, les voisines aspirées reviennent à leur place.
        home.postDelayed(() -> {
            if (hasWindowFocus() && !isFinishing()) grid.animateIn();
        }, 1400);
        if (reach) home.postDelayed(() -> setReach(false), 400);
        if (Build.VERSION.SDK_INT >= 30) Haptics.play(home, android.view.HapticFeedbackConstants.CONFIRM);
        Launcher.launch(this, app, bounds, home);
    }

    @Override
    public void onHomeItemMenu(Store.HomeItem item) {
        if (item.folder == null && !item.widget && Store.isBubble(item.key)) {
            String title = Store.BUBBLE_PEOPLE.equals(item.key) ? "Bulle contacts"
                    : Store.BUBBLE_MOSAIC.equals(item.key) ? "Mosaïque" : "Bulle alphabet";
            Sheet.list(this, title, new String[]{"Retirer de l'accueil"}, which -> {
                Store.get(this).setFlag(Store.bubbleFlag(item.key), false);
                grid.remove(item);
            });
            return;
        }
        if (grid.miniOf(item) != null) {
            Minis.menu(this, item.key, () -> {
                if (Store.get(this).homeLocked()) Toast.makeText(this, "Accueil verrouillé", Toast.LENGTH_SHORT).show();
                else startResize(item);
            }, () -> grid.remove(item));
            return;
        }
        if (item.folder != null) {
            Menus.folderMenu(this, item.folder, grid.appsWithFolders(item.folder), this::refreshAll,
                    Store.get(this).homeLocked() ? null : () -> startResize(item), grid.folderVisibleCount(item));
        } else if (item.widget) {
            AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(item.widgetId);
            boolean configurable = info != null && info.configure != null;
            String[] opts = configurable
                    ? new String[]{"Taille…", "Régler le widget", "Retirer de l'accueil"}
                    : new String[]{"Taille…", "Retirer de l'accueil"};
            String title = info == null ? "Widget" : info.loadLabel(getPackageManager());
            Sheet.list(this, title, opts, which -> {
                if (which == 0) {
                    if (Store.get(this).homeLocked()) {
                        Toast.makeText(this, "Accueil verrouillé", Toast.LENGTH_SHORT).show();
                    } else {
                        startResize(item);
                    }
                } else if (configurable && which == 1) {
                    try {
                        widgetHost.startAppWidgetConfigureActivityForResult(this, item.widgetId, 0, 99, null);
                    } catch (RuntimeException e) {
                        Toast.makeText(this, "Ce widget ne peut pas être réglé ici", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    grid.remove(item);
                }
            });
        } else {
            AppRepository.AppEntry app = grid.appOf(item);
            if (app != null) {
                Menus.appMenu(this, app.component, app.label, null, this::refreshAll);
            } else {
                grid.remove(item);
            }
        }
    }

    private void chooseSize(Store.HomeItem item) {
        List<int[]> sizes = new ArrayList<>();
        List<Sheet.Item> items = new ArrayList<>();
        for (int h = 1; h <= Math.min(4, grid.rows()); h++) {
            for (int w = 1; w <= grid.cols(); w++) {
                sizes.add(new int[]{w, h});
                Sheet.Item it = new Sheet.Item(w + " × " + h);
                it.subtitle = w + (w > 1 ? " colonnes, " : " colonne, ") + h + (h > 1 ? " lignes" : " ligne");
                it.selected = w == item.w && h == item.h;
                items.add(it);
            }
        }
        Sheet.list(this, "Taille sur l'accueil", items, which -> {
            int[] s = sizes.get(which);
            if (!grid.resize(item, s[0], s[1])) {
                Toast.makeText(this, "Pas assez de place pour cette taille", Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ------------------------------------------------------------ widgets

    private void pickWidget() {
        Minis.gallery(this, (type, w, h) -> {
            if (!grid.addMini(type, w, h)) {
                Toast.makeText(this, "Plus de place sur l'accueil pour ce widget", Toast.LENGTH_LONG).show();
            }
        }, () -> WidgetPicker.show(this, widgetManager.getInstalledProviders(), grid::spanFor, this::bindWidget));
    }

    private void bindWidget(AppWidgetProviderInfo info) {
        int id = widgetHost.allocateAppWidgetId();
        pendingWidgetId = id;
        pendingInfo = info;
        if (widgetManager.bindAppWidgetIdIfAllowed(id, info.getProfile(), info.provider, null)) {
            configureWidget();
        } else {
            // Android demande à l'utilisateur d'autoriser le launcher à créer des widgets.
            Intent intent = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.getProfile());
            try {
                startActivityForResult(intent, REQ_BIND);
            } catch (ActivityNotFoundException e) {
                cancelPendingWidget();
            }
        }
    }

    private void configureWidget() {
        if (pendingInfo.configure != null) {
            try {
                widgetHost.startAppWidgetConfigureActivityForResult(this, pendingWidgetId, 0, REQ_CONFIGURE, null);
                return;
            } catch (RuntimeException ignored) {
                // Écran de configuration inaccessible : on pose le widget tel quel.
            }
        }
        placePendingWidget();
    }

    private void placePendingWidget() {
        int[] span = grid.spanFor(pendingInfo);
        int id = pendingWidgetId;
        pendingWidgetId = -1;
        pendingInfo = null;
        if (!grid.addWidget(id, span[0], span[1])) {
            widgetHost.deleteAppWidgetId(id);
            Toast.makeText(this, "Plus de place sur l'accueil pour ce widget", Toast.LENGTH_LONG).show();
        }
    }

    private void cancelPendingWidget() {
        if (pendingWidgetId != -1) widgetHost.deleteAppWidgetId(pendingWidgetId);
        pendingWidgetId = -1;
        pendingInfo = null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == Relief.PICK) {
            Relief.picked(this, resultCode, data, this::reliefChanged);
            return;
        }
        if (requestCode == Minis.REQ_PHOTO) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) Minis.savePhoto(this, data.getData());
            return;
        }
        if (pendingWidgetId == -1 || pendingInfo == null) return;
        if (resultCode != RESULT_OK) {
            cancelPendingWidget();
            return;
        }
        if (requestCode == REQ_BIND) configureWidget();
        else if (requestCode == REQ_CONFIGURE) placePendingWidget();
    }

    // ------------------------------------------------------------ alphabet

    @Override
    public void onStripLaunch(AppRepository.AppEntry app, Rect bounds) {
        Launcher.launch(this, app, bounds, home);
    }

    @Override
    public void onStripAppMenu(AppRepository.AppEntry app, String group) {
        Menus.appMenu(this, app.component, app.label, group, this::refreshAll);
    }

    @Override
    public void onStripClosed() {
        home.stripClosed();
        focusHome(false);
        mosaic.recede(false);
        arc.recede(false);
        pill.recede(false);
        people.recede(false);
        sphere.recede(false);
    }

    @Override
    public void onStripOpened() {
        focusHome(true);
        mosaic.recede(true);
        arc.recede(true);
        pill.recede(true);
        people.recede(true);
        sphere.recede(true);
    }

    // ------------------------------------------------------------ dossiers

    @Override
    public void onFolderLaunch(AppRepository.AppEntry app, Rect bounds) {
        if (Store.isSub(app.component)) return;
        if (Contacts.isAction(app.component)) {
            Contacts.run(this, app.component); // Appeler, SMS ou WhatsApp
            return;
        }
        Launcher.launch(this, app, bounds, home);
    }

    @Override
    public void onFolderAppMenu(AppRepository.AppEntry app, String folder) {
        folderWheel.close();
        if (Store.isSub(app.component)) {
            Menus.folderMenu(this, app.label, grid.appsWithFolders(app.label), this::refreshAll, null, 0);
            return;
        }
        Menus.appMenu(this, app.component, app.label, folder, this::refreshAll);
    }

    @Override
    public void onFolderClosed() {
        home.folderClosed();
        focusHome(false);
        mosaic.recede(false);
        arc.recede(false);
        pill.recede(false);
        people.recede(false);
        sphere.recede(false);
    }

    @Override
    public void onFolderOpened() {
        focusHome(true);
        mosaic.recede(true);
        arc.recede(true);
        pill.recede(true);
        people.recede(true);
        sphere.recede(true);
    }

    private android.animation.ValueAnimator blurAnim;
    private float blurNow;

    /**
     * Profondeur de champ : quand un cercle s'ouvre, l'accueil recule un peu et devient flou
     * (Android 12+) ; il revient net à la fermeture.
     */
    private void focusHome(boolean back) {
        float f = Store.get(this).speedFactor();
        if (f == 0f || !Store.get(this).flag("depthOfField", true)) return;
        float scale = back ? 0.94f : 1f;
        grid.animate().scaleX(scale).scaleY(scale).setDuration((long) ((back ? 320 : 240) * f))
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        clockBox.animate().scaleX(scale).scaleY(scale).alpha(back ? 0.6f : 1f)
                .setDuration((long) ((back ? 320 : 240) * f)).start();
        if (Build.VERSION.SDK_INT < 31) return;
        if (blurAnim != null) blurAnim.cancel();
        blurAnim = android.animation.ValueAnimator.ofFloat(blurNow, back ? 14f : 0f);
        blurAnim.setDuration((long) ((back ? 320 : 220) * f));
        blurAnim.addUpdateListener(a -> {
            blurNow = (float) a.getAnimatedValue();
            applyFx();
        });
        blurAnim.start();
        // Onde de choc : une vague déforme l'accueil depuis le centre du cercle qui s'ouvre.
        if (back) {
            float cx = folderWheel.isOpen() ? folderWheel.centerX() : home.getWidth() / 2f;
            float cy = folderWheel.isOpen() ? folderWheel.centerY() : home.getHeight() * 0.7f;
            startWave(cx, cy, 720);
        }
    }

    /** Lance une onde de choc depuis (x, y) de l'écran d'accueil (Android 13+). */
    private void startWave(float x, float y, long ms) {
        float f = Store.get(this).speedFactor();
        if (Build.VERSION.SDK_INT < 33 || f == 0f || !Store.get(this).flag("shockwave", true)) return;
        waveX = x - grid.getLeft();
        waveY = y - grid.getTop();
        if (waveAnim != null) waveAnim.cancel();
        waveAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        waveAnim.setDuration((long) (ms * f));
        waveAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
        waveAnim.addUpdateListener(a -> {
            waveT = (float) a.getAnimatedValue();
            applyFx();
        });
        waveAnim.start();
    }

    private android.animation.ValueAnimator waveAnim;
    private float waveT = 1f, waveX, waveY;
    private Object waveShader; // RuntimeShader (Android 13+)

    private static final String WAVE_AGSL =
            "uniform shader content;"
            + "uniform float2 center; uniform float radius; uniform float width; uniform float strength;"
            + "half4 main(float2 p) {"
            + "  float2 d = p - center; float dist = length(d);"
            + "  float x = (dist - radius) / width; float w = exp(-x * x);"
            + "  float2 dir = dist > 0.5 ? d / dist : float2(0.0);"
            + "  float2 off = dir * w * strength;"
            + "  half4 c = content.eval(p - off);"
            + "  half r = content.eval(p - off * 1.25).r; half b = content.eval(p - off * 0.75).b;"
            + "  return half4(r, c.g, b, c.a);"
            + "}";

    /** Flou (profondeur de champ) et onde de choc, réunis sur l'accueil. */
    private void applyFx() {
        if (Build.VERSION.SDK_INT < 31) return;
        float dp = getResources().getDisplayMetrics().density;
        float r = blurNow * dp;
        android.graphics.RenderEffect blur = r < 0.5f ? null
                : android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP);
        android.graphics.RenderEffect fx = blur;
        if (Build.VERSION.SDK_INT >= 33 && waveT < 1f) {
            try {
                if (waveShader == null) waveShader = new android.graphics.RuntimeShader(WAVE_AGSL);
                android.graphics.RuntimeShader sh = (android.graphics.RuntimeShader) waveShader;
                float reach = (float) Math.hypot(home.getWidth(), home.getHeight());
                sh.setFloatUniform("center", waveX, waveY);
                sh.setFloatUniform("radius", reach * waveT);
                sh.setFloatUniform("width", 46 * dp);
                sh.setFloatUniform("strength", 22 * dp * (1f - waveT));
                android.graphics.RenderEffect wave = android.graphics.RenderEffect.createRuntimeShaderEffect(sh, "content");
                fx = blur == null ? wave : android.graphics.RenderEffect.createChainEffect(blur, wave);
            } catch (RuntimeException ignored) {
            }
        }
        grid.setRenderEffect(fx);
        clockBox.setRenderEffect(blur);
    }
}
