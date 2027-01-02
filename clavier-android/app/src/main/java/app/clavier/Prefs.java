package app.clavier;

import android.content.Context;
import android.content.SharedPreferences;

/** Tous les réglages, lus d'un coup. */
public final class Prefs {
    public String layout, theme, dictLang, dictEngine, presseImages;
    public boolean doigt, espaceDeux, signes, numberRow, digitHints, swipe, trail, autoSpace, swipeDeleteWord, autoCap, doubleSpace,
            preview, sound, spaceCursor, delSwipe, english, dictOffline, dictContinuous,
            dictCommands, recapture, oneHand, oneHandRight, t9Mode, learn, effaceHaut, swapPunct, anim, live, borders, bold, majAuto, majInstall, rec, ia, presse;
    public int keyHeight, vibrate, longPress, autocorrect, oneHandWidth, largeur, swipeFreq, swipeShape, swipeTol, bottomPad, radius, vitre, paysageHaut, volVoile;
    public String forme = "normal"; // "normal", "mini" (très bas) ou "volant"
    public String paysage = "deux"; // écran couché : "deux" (coupé en deux), "groupe", "large"

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("reglages", Context.MODE_PRIVATE);
    }

    public static Prefs load(Context c) {
        SharedPreferences s = sp(c);
        Prefs p = new Prefs();
        p.layout = s.getString("layout", "azerty");
        p.theme = s.getString("theme", "auto");
        p.dictEngine = s.getString("dictEngine", "");
        p.dictLang = s.getString("dictLang", "fr-FR");
        p.numberRow = s.getBoolean("numberRow", false);
        p.signes = s.getBoolean("signes", true);
        p.digitHints = s.getBoolean("digitHints", true);
        p.swipe = s.getBoolean("swipe", true);
        p.trail = s.getBoolean("trail", true);
        p.autoSpace = s.getBoolean("autoSpace", true);
        p.swipeDeleteWord = s.getBoolean("swipeDeleteWord", true);
        p.autoCap = s.getBoolean("autoCap", true);
        p.doubleSpace = s.getBoolean("doubleSpace", true);
        p.doigt = s.getBoolean("doigt", true);
        p.espaceDeux = s.getBoolean("espaceDeux", true);
        p.preview = s.getBoolean("preview", true);
        p.sound = s.getBoolean("sound", false);
        p.spaceCursor = s.getBoolean("spaceCursor", true);
        p.delSwipe = s.getBoolean("delSwipe", true);
        p.english = s.getBoolean("english", false);
        p.dictOffline = s.getBoolean("dictOffline", false);
        p.dictContinuous = s.getBoolean("dictContinuous", true);
        p.dictCommands = s.getBoolean("dictCommands", true);
        p.recapture = s.getBoolean("recapture", true);
        p.oneHand = s.getBoolean("oneHand", false);
        p.oneHandRight = s.getBoolean("oneHandRight", true);
        p.t9Mode = s.getBoolean("t9Mode", false);
        p.learn = s.getBoolean("learn", true);
        p.swapPunct = s.getBoolean("swapPunct", true);
        p.anim = s.getBoolean("anim", true);
        p.live = s.getBoolean("live", true);
        p.borders = s.getBoolean("borders", true);
        p.bold = s.getBoolean("bold", false);
        p.majAuto = s.getBoolean("majAuto", true);
        p.majInstall = s.getBoolean("majInstall", false);
        p.presse = s.getBoolean("presse", true);
        p.presseImages = s.getString("presseImages", "copiees");
        p.effaceHaut = s.getBoolean("effaceHaut", true);
        p.ia = s.getBoolean("ia", true);
        p.rec = s.getBoolean("rec", false);
        p.vitre = s.getInt("vitre", 40);
        p.radius = s.getInt("radius", 10);
        p.keyHeight = s.getInt("keyHeight", 54);
        p.vibrate = s.getInt("vibrate", 12);
        p.longPress = s.getInt("longPress", 320);
        p.autocorrect = s.getInt("autocorrect", 1);
        p.oneHandWidth = s.getInt("oneHandWidth", 78);
        p.largeur = s.getInt("largeur", 100);
        p.swipeFreq = s.getInt("swipeFreq", 100);
        p.swipeShape = s.getInt("swipeShape", 50);
        p.swipeTol = s.getInt("swipeTol", 120);
        p.bottomPad = s.getInt("bottomPad", 0);
        p.paysage = s.getString("paysage", "deux");
        p.forme = s.getString("forme", "normal");
        p.volVoile = s.getInt("volVoile", 45);
        p.paysageHaut = s.getInt("paysageHaut", 45);
        return p;
    }
}
