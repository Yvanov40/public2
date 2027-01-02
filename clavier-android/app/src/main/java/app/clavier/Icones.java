package app.clavier;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.HashMap;

/** Icônes au trait, dessinées dans une grille de 24 × 24 (pas d'emoji : même style sur tous les téléphones). */
public final class Icones {

    // M x y, L x y, C (cubique), Z ; O cx cy r = cercle ; R x y w h r = rectangle arrondi
    public static final String
            MAJ = "M 12 4 L 4.5 12 L 8.5 12 L 8.5 19 L 15.5 19 L 15.5 12 L 19.5 12 Z",
            MAJ_BLOQ = "M 12 3 L 4.5 11 L 8.5 11 L 8.5 16 L 15.5 16 L 15.5 11 L 19.5 11 Z M 8.5 20 L 15.5 20",
            EFFACER = "M 8.5 5.5 L 19 5.5 C 20.4 5.5 21 6.1 21 7.5 L 21 16.5 C 21 17.9 20.4 18.5 19 18.5 L 8.5 18.5 L 3 12 Z M 11.5 9.5 L 16.5 14.5 M 16.5 9.5 L 11.5 14.5",
            ENTREE = "M 19 6 L 19 10.5 C 19 12.3 18.3 13 16.5 13 L 5 13 M 9 9 L 5 13 L 9 17",
            SMILEY = "O 12 12 8.8 M 8 13.8 C 9.4 17 14.6 17 16 13.8 M 9 9.3 L 9 10 M 15 9.3 L 15 10",
            LOUPE = "O 10.8 10.8 5.8 M 15.2 15.2 L 20 20",
            ENVOYER = "M 4 5 L 20.5 12 L 4 19 L 6.8 12 Z M 6.8 12 L 13 12",
            SUIVANT = "M 4.5 12 L 19 12 M 13 6 L 19 12 L 13 18",
            OK = "M 5 12.5 L 10 17.5 L 19.5 7",
            MICRO = "R 9 3 6 11 3 M 5.5 11.5 C 5.5 15.2 8.4 17.8 12 17.8 C 15.6 17.8 18.5 15.2 18.5 11.5 M 12 17.8 L 12 21",
            REGLAGES = "M 4 7 L 13 7 M 18 7 L 20 7 M 4 17 L 6 17 M 11 17 L 20 17 O 15.5 7 2.5 O 8.5 17 2.5",
            UNE_MAIN = "R 3 5 18 14 3 M 9 5 L 9 19 M 12.5 9 L 13 9 M 16.5 9 L 17 9 M 12.5 12 L 13 12 M 16.5 12 L 17 12 M 12.5 15.5 L 17 15.5",
            T9 = "O 6 5.5 1.5 O 12 5.5 1.5 O 18 5.5 1.5 O 6 12 1.5 O 12 12 1.5 O 18 12 1.5 O 6 18.5 1.5 O 12 18.5 1.5 O 18 18.5 1.5",
            COLLER = "R 5 5 14 16 2.5 R 9 3 6 4 1.2 M 9 12 L 15 12 M 9 16 L 13 16",
            EPINGLE = "M 8.5 4 L 15.5 4 M 9.8 4 L 9.3 10 L 6.5 13.5 L 17.5 13.5 L 14.7 10 L 14.2 4 M 12 13.5 L 12 20.5",
            CLAVIER = "R 2.5 6 19 12.5 2.5 M 6.5 10 L 7 10 M 10.2 10 L 10.7 10 M 13.8 10 L 14.3 10 M 17.2 10 L 17.7 10 M 8.5 14.7 L 15.5 14.7",
            GLOBE = "O 12 12 8.8 M 3.2 12 L 20.8 12 M 12 3.2 C 7.2 8 7.2 16 12 20.8 C 16.8 16 16.8 8 12 3.2",
            TELECHARGER = "M 12 4 L 12 15 M 7.5 10.8 L 12 15.2 L 16.5 10.8 M 5 19.5 L 19 19.5",
            AGRANDIR = "M 14 4.5 L 19.5 4.5 L 19.5 10 M 19.5 4.5 L 13.5 10.5 M 10 19.5 L 4.5 19.5 L 4.5 14 M 4.5 19.5 L 10.5 13.5",
            POSER = "M 12 4 L 12 14 M 8 10.2 L 12 14.2 L 16 10.2 M 4.5 19 L 19.5 19",
            COIN = "M 19 9 L 19 19 L 9 19 M 14 9.5 L 14 14 L 9.5 14",
            VOLANT = "R 3 3.5 18 17 3 M 3 12.5 L 7 12.5 M 17 12.5 L 21 12.5 R 7 9.5 10 6.5 1.5",
            GAUCHE = "M 14.5 5.5 L 8 12 L 14.5 18.5",
            DROITE = "M 9.5 5.5 L 16 12 L 9.5 18.5",
            CYCLE = "M 19.5 11 C 19 7.2 15.9 4.5 12 4.5 C 9.3 4.5 7 5.8 5.6 8 M 5 4.2 L 5.4 8.3 L 9.5 8 M 4.5 13 C 5 16.8 8.1 19.5 12 19.5 C 14.7 19.5 17 18.2 18.4 16 M 19 19.8 L 18.6 15.7 L 14.5 16",
            FERMER = "M 6 6 L 18 18 M 18 6 L 6 18",
            ESPACE = "M 4.5 10 L 4.5 15 L 19.5 15 L 19.5 10",
            SON = "M 4 9.5 L 7.5 9.5 L 12 5.5 L 12 18.5 L 7.5 14.5 L 4 14.5 Z M 15.5 9 C 17.2 10.8 17.2 13.2 15.5 15 M 18 6.5 C 21 9.6 21 14.4 18 17.5",
            VIBRER = "R 8 4 8 16 2 M 4.5 9 L 4.5 15 M 19.5 9 L 19.5 15 M 11.5 17 L 12.5 17",
            CHIFFRES = "M 4 9 L 6 7.5 L 6 16.5 M 9.5 9.5 C 9.7 6.9 13.8 6.9 13.8 9.6 C 13.8 11.8 9.8 13.6 9.5 16.5 L 14 16.5 M 17 7.5 L 20.5 7.5 L 18.3 11 C 21.8 11.2 21.4 16.6 18 16.6 C 17.4 16.6 16.9 16.4 16.5 16",
            TRACE = "M 3.5 16.5 C 7 5 10.5 6.5 11.5 11.5 C 12.5 17 16 17.5 18.5 8.5 O 19 6.5 1.8";

    private static final HashMap<String, Path> CACHE = new HashMap<>();
    private static final RectF RF = new RectF();

    private Icones() { }

    static Path path(String d) {
        Path p = CACHE.get(d);
        if (p != null) return p;
        p = new Path();
        String[] t = d.trim().split("\\s+");
        int i = 0;
        while (i < t.length) {
            char c = t[i++].charAt(0);
            switch (c) {
                case 'M': p.moveTo(f(t[i++]), f(t[i++])); break;
                case 'L': p.lineTo(f(t[i++]), f(t[i++])); break;
                case 'C': p.cubicTo(f(t[i++]), f(t[i++]), f(t[i++]), f(t[i++]), f(t[i++]), f(t[i++])); break;
                case 'Z': p.close(); break;
                case 'O': p.addCircle(f(t[i++]), f(t[i++]), f(t[i++]), Path.Direction.CW); break;
                case 'R': {
                    float x = f(t[i++]), y = f(t[i++]), w = f(t[i++]), h = f(t[i++]), r = f(t[i++]);
                    RF.set(x, y, x + w, y + h);
                    p.addRoundRect(RF, r, r, Path.Direction.CW);
                    break;
                }
                default: throw new IllegalArgumentException(d);
            }
        }
        CACHE.put(d, p);
        return p;
    }

    private static float f(String s) { return Float.parseFloat(s); }

    /** Dessine l'icône centrée en (cx, cy). fill : intérieur plein en plus du trait. */
    public static void draw(Canvas c, String icon, float cx, float cy, float size, int color, boolean fill, Paint p) {
        c.save();
        c.translate(cx - size / 2, cy - size / 2);
        c.scale(size / 24f, size / 24f);
        Paint.Style old = p.getStyle();
        p.setStyle(fill ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
        p.setStrokeWidth(1.8f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        c.drawPath(path(icon), p);
        p.setStyle(old);
        c.restore();
    }
}
