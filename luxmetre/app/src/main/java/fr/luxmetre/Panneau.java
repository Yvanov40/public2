package fr.luxmetre;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Petit panneau flottant, par-dessus les autres applis, pour régler le filtre
 * sans ouvrir Luxmètre. Il s'ouvre en touchant la notification et se ferme
 * en touchant ailleurs, avec ✕, ou tout seul après quelques secondes sans y toucher.
 */
final class Panneau {
    private Panneau() { }

    private static final long FERMETURE_AUTO_MS = 8000;

    private static WindowManager windowManager;
    private static View vue;
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Runnable fermetureAuto = Panneau::fermer;

    static boolean ouvert() {
        return vue != null;
    }

    static void ouvrir(Context ctx) {
        ctx = ctx.getApplicationContext();
        fermer();
        windowManager = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        final Context c = ctx;
        float d = ctx.getResources().getDisplayMetrics().density;

        LinearLayout carte = new LinearLayout(ctx);
        carte.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(20 * d);
        carte.setPadding(p, Math.round(12 * d), p, Math.round(16 * d));
        GradientDrawable fond = new GradientDrawable();
        fond.setColor(Color.rgb(0x1E, 0x24, 0x30));
        fond.setCornerRadius(24 * d);
        fond.setStroke(Math.round(d), Color.rgb(0x3A, 0x42, 0x52));
        carte.setBackground(fond);
        carte.setElevation(12 * d);

        // En-tête : niveau + bouton fermer
        LinearLayout entete = new LinearLayout(ctx);
        entete.setGravity(Gravity.CENTER_VERTICAL);
        TextView libelle = new TextView(ctx);
        libelle.setTextColor(Color.rgb(0xFF, 0xC8, 0x3D));
        libelle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        libelle.setText("Assombrir : " + Reglages.niveau(ctx) + " %");
        TextView croix = new TextView(ctx);
        croix.setText("✕");
        croix.setTextColor(Color.rgb(0xB0, 0xB8, 0xC8));
        croix.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        int pc = Math.round(10 * d);
        croix.setPadding(pc, pc, 0, pc);
        croix.setOnClickListener(v -> fermer());
        entete.addView(libelle, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        entete.addView(croix);

        SeekBar curseur = new SeekBar(ctx);
        curseur.setMax(FiltreService.NIVEAU_MAX);
        curseur.setProgress(Reglages.niveau(ctx));
        curseur.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int niveau, boolean parUtilisateur) {
                if (!parUtilisateur) return;
                libelle.setText("Assombrir : " + niveau + " %");
                FiltreService.ajuster(c, niveau);
                relancerMinuterie();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { handler.removeCallbacks(fermetureAuto); }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                FiltreService.regler(c, sb.getProgress());
                relancerMinuterie();
            }
        });
        LinearLayout.LayoutParams lpCurseur = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(48 * d));
        lpCurseur.topMargin = Math.round(4 * d);

        Button eteindre = new Button(ctx);
        eteindre.setText("Éteindre le filtre");
        eteindre.setOnClickListener(v -> {
            fermer();
            FiltreService.arreter(c);
        });
        LinearLayout.LayoutParams lpBouton = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpBouton.gravity = Gravity.CENTER_HORIZONTAL;
        lpBouton.topMargin = Math.round(8 * d);

        carte.addView(entete);
        carte.addView(curseur, lpCurseur);
        carte.addView(eteindre, lpBouton);

        // Toucher en dehors du panneau : il se ferme.
        carte.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE) fermer();
            return false;
        });

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;
        int largeur = Math.min(Math.round(340 * d),
                ctx.getResources().getDisplayMetrics().widthPixels - Math.round(32 * d));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                largeur, WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.y = Math.round(96 * d);
        vue = carte;
        windowManager.addView(vue, params);
        relancerMinuterie();
    }

    private static void relancerMinuterie() {
        handler.removeCallbacks(fermetureAuto);
        handler.postDelayed(fermetureAuto, FERMETURE_AUTO_MS);
    }

    static void fermer() {
        handler.removeCallbacks(fermetureAuto);
        if (vue != null) {
            windowManager.removeView(vue);
            vue = null;
        }
    }
}
