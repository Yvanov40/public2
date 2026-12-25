package fr.minilauncher;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** Les widgets du launcher : la liste, la galerie d'aperçus, leurs réglages. */
final class Minis {

    /** type, nom, largeur et hauteur de départ (cases). */
    static final Object[][] KINDS = {
            {"clock", "Horloge", 2, 2}, {"date", "Date du jour", 2, 2},
            {"digital", "Heure et date", 4, 1}, {"weather", "Météo", 4, 2},
            {"battery", "Batterie", 2, 2}, {"month", "Calendrier", 3, 3},
            {"music", "Musique", 4, 1},
            {"light", "Luminosité", 2, 2}, {"volume", "Volume", 2, 2},
            {"toggles", "Interrupteurs", 4, 1},
            {"timer", "Minuteur", 2, 2}, {"chrono", "Chronomètre", 2, 2},
            {"todo", "Tâches", 3, 2}, {"note", "Note", 2, 2},
            {"world", "Heures du monde", 3, 2}, {"sun", "Soleil", 3, 2},
            {"moon", "Lune", 2, 2}, {"compass", "Boussole", 2, 2},
            {"count", "Compte à rebours", 2, 2}, {"memory", "Stockage et mémoire", 2, 2},
            {"year", "Le temps qui passe", 3, 2}};

    static final String PREFIX = "mini:";

    interface Pick {
        void on(String type, int w, int h);
    }

    private Minis() {
    }

    static boolean is(String key) {
        return key != null && key.startsWith(PREFIX);
    }

    static String type(String key) {
        String[] p = key.split(":");
        return p.length > 1 ? p[1] : "";
    }

    static String name(String key) {
        String t = type(key);
        for (Object[] k : KINDS) if (k[0].equals(t)) return (String) k[1];
        return "Widget";
    }

    static boolean known(String key) {
        String t = type(key);
        for (Object[] k : KINDS) if (k[0].equals(t)) return true;
        return false;
    }

    /** Clé d'un nouveau widget : chacun a son numéro, donc ses réglages. */
    static String fresh(Store st, String type) {
        int n = st.num("miniCount", 0) + 1;
        st.setNum("miniCount", n);
        return PREFIX + type + ":" + n;
    }

    // ------------------------------------------------------------ galerie

    static void gallery(Activity a, Pick pick, Runnable others) {
        Sheet s = new Sheet(a, "Ajouter un widget");
        View more = s.row(row("Widgets des autres applis", "Ceux des applis installées"));
        more.setOnClickListener(v -> {
            s.dialog.dismiss();
            others.run();
        });
        s.content.addView(more);
        LinearLayout line = null;
        int used = 0;
        for (Object[] k : KINDS) {
            int w = (Integer) k[2], h = (Integer) k[3];
            int units = w == 4 ? 2 : 1; // une ligne = deux petits aperçus ou un large
            if (line == null || used + units > 2) {
                if (line != null && used == 1) line.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
                line = new LinearLayout(a);
                line.setPadding(s.px(12), 0, s.px(12), 0);
                s.content.addView(line);
                used = 0;
            }
            used += units;
            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(s.px(4), s.px(4), s.px(4), s.px(10));
            MiniView view = new MiniView(a, PREFIX + k[0] + ":apercu", true);
            card.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    s.px(units == 2 ? (h == 1 ? 96 : 190) : 160)));
            TextView t = s.text(k[1] + "  " + w + " × " + h, 13, Sheet.TEXT);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            card.addView(t);
            Sheet.ripple(card);
            card.setContentDescription(k[1] + ", " + w + " sur " + h);
            card.setOnClickListener(v -> {
                s.dialog.dismiss();
                pick.on((String) k[0], w, h);
            });
            line.addView(card, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, units));
        }
        if (used == 1) line.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        s.show();
    }

    private static Sheet.Item row(String label, String sub) {
        Sheet.Item it = new Sheet.Item(label);
        it.subtitle = sub;
        return it;
    }

    // ------------------------------------------------------------ menu d'un widget posé

    static void menu(Activity a, String key, Runnable resize, Runnable remove) {
        Store st = Store.get(a);
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("Taille…");
        acts.add(resize);
        switch (type(key)) {
            case "weather":
            case "sun":
                names.add("Ville…");
                acts.add(() -> askCity(a));
                break;
            case "note":
            case "count":
                names.add("Modifier…");
                acts.add(() -> edit(a, key));
                break;
            case "todo":
                names.add("Toutes les tâches…");
                acts.add(() -> showTasks(a, key));
                names.add("Effacer les tâches faites");
                acts.add(() -> {
                    List<String> t = tasks(st, key);
                    t.removeIf(x -> x.charAt(0) == '1');
                    setTasks(st, key, t);
                });
                break;
            case "chrono":
                names.add("Remettre à zéro");
                acts.add(() -> {
                    st.setText(key + ":sum", "0");
                    st.setText(key + ":since", "0");
                    MiniView.wakeAll("chrono");
                });
                break;
            case "world":
                names.add("Villes…");
                acts.add(() -> zones(a, key));
                break;
            default:
                break;
        }
        names.add("Couleur…");
        acts.add(() -> color(a, key));
        names.add("Fond…");
        acts.add(() -> Menus.choose(a, "Fond du widget", new String[]{"Verre sombre", "Verre clair", "Coloré", "Sans fond"},
                st.num(key + ":bg", 0), i -> {
                    st.setNum(key + ":bg", i);
                    MiniView.wakeAll(null);
                }));
        names.add("Retirer de l'accueil");
        acts.add(remove);
        Sheet.list(a, name(key), names.toArray(new String[0]), i -> acts.get(i).run());
    }

    private static void color(Activity a, String key) {
        Store st = Store.get(a);
        String[] names = {"Comme le launcher", "Orange", "Vert", "Rose", "Violet", "Bleu ciel", "Jaune", "Citron vert", "Corail"};
        int[] colors = new int[names.length];
        colors[0] = st.accent();
        System.arraycopy(Store.GROUP_COLORS, 0, colors, 1, Store.GROUP_COLORS.length);
        int cur = st.num(key + ":col", 0), at = 0;
        for (int i = 1; i < colors.length; i++) if (colors[i] == cur) at = i;
        Sheet.colors(a, "Couleur du widget", names, colors, at, i -> {
            st.setNum(key + ":col", i == 0 ? 0 : colors[i]);
            MiniView.wakeAll(null);
        });
    }

    private static void zones(Activity a, String key) {
        Store st = Store.get(a);
        String[] all = MiniView.zoneNames(), three = new String[3];
        for (int i = 0; i < 3; i++) three[i] = "Ligne " + (i + 1) + " : " + all[st.num(key + ":zone" + i, MiniView.ZONE_DEFAULTS[i])];
        Sheet.list(a, "Heures du monde", three, i -> Menus.choose(a, "Ville de la ligne " + (i + 1), all,
                st.num(key + ":zone" + i, MiniView.ZONE_DEFAULTS[i]), z -> {
                    st.setNum(key + ":zone" + i, z);
                    MiniView.wakeAll("world");
                }));
    }

    static void askCity(Activity a) {
        Store st = Store.get(a);
        Object[] cur = MiniData.city(st);
        Sheet.askName(a, "Ta ville", cur == null ? "" : (String) cur[0], name -> {
            Toast.makeText(a, "Recherche de « " + name + " »…", Toast.LENGTH_SHORT).show();
            MiniData.findCity(name, found -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (found == null || found.isEmpty()) {
                    Toast.makeText(a, found == null ? "Pas de réponse : vérifie la connexion Internet"
                            : "Aucune ville trouvée pour « " + name + " »", Toast.LENGTH_LONG).show();
                    return;
                }
                String[] labels = new String[found.size()];
                for (int i = 0; i < labels.length; i++) labels[i] = found.get(i)[0];
                Sheet.list(a, "Laquelle ?", labels, i -> {
                    String[] c = found.get(i);
                    st.setText("miniWeather", null); // les prévisions de l'ancienne ville ne valent plus rien
                    st.setText("miniCity", c[1] + "|" + c[2] + "|" + c[3]);
                    MiniData.refreshWeather(a, true);
                    MiniView.wakeAll("sun");
                    MiniView.wakeAll("weather");
                });
            });
        });
    }

    static void edit(Activity a, String key) {
        Store st = Store.get(a);
        if (type(key).equals("note")) {
            String old = st.text(key + ":text");
            Sheet.askName(a, "Note", old == null ? "" : old, t -> {
                st.setText(key + ":text", t);
                MiniView.wakeAll("note");
            });
            return;
        }
        String old = st.text(key + ":name");
        Sheet.askName(a, "Quel évènement ?", old == null ? "" : old, name -> {
            Calendar c = Calendar.getInstance();
            String day = st.text(key + ":day");
            if (day != null) {
                Calendar u = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
                u.setTimeInMillis(Long.parseLong(day) * 86400000L);
                c.set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH));
            }
            new DatePickerDialog(a, (v, y, m, d) -> {
                st.setText(key + ":name", name);
                st.setText(key + ":day", String.valueOf(epochDay(y, m, d)));
                Calendar n = Calendar.getInstance();
                st.setText(key + ":from", String.valueOf(epochDay(n.get(Calendar.YEAR), n.get(Calendar.MONTH), n.get(Calendar.DAY_OF_MONTH))));
                MiniView.wakeAll("count");
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
        });
    }

    private static long epochDay(int y, int m, int d) {
        Calendar u = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        u.clear();
        u.set(y, m, d);
        return Math.floorDiv(u.getTimeInMillis(), 86400000L);
    }

    // ------------------------------------------------------------ tâches : « 0 » ou « 1 » (faite) puis le texte

    static List<String> tasks(Store st, String key) {
        List<String> out = new ArrayList<>();
        String raw = st.text(key + ":tasks");
        if (raw == null) return out;
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) if (a.getString(i).length() > 1) out.add(a.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    private static void setTasks(Store st, String key, List<String> t) {
        st.setText(key + ":tasks", new JSONArray(t).toString());
        MiniView.wakeAll("todo");
    }

    static void addTask(Activity a, String key) {
        Sheet.askName(a, "Nouvelle tâche", "", t -> {
            Store st = Store.get(a);
            List<String> all = tasks(st, key);
            all.add("0" + t);
            setTasks(st, key, all);
        });
    }

    static void flipTask(Store st, String key, int i) {
        List<String> all = tasks(st, key);
        if (i < 0 || i >= all.size()) return;
        String t = all.get(i);
        all.set(i, (t.charAt(0) == '1' ? "0" : "1") + t.substring(1));
        setTasks(st, key, all);
    }

    static void showTasks(Activity a, String key) {
        Store st = Store.get(a);
        List<String> all = tasks(st, key);
        String[] labels = new String[all.size() + 1];
        for (int i = 0; i < all.size(); i++) labels[i] = (all.get(i).charAt(0) == '1' ? "✓  " : "○  ") + all.get(i).substring(1);
        labels[all.size()] = "＋  Ajouter une tâche";
        Sheet.list(a, "À faire", labels, i -> {
            if (i == all.size()) addTask(a, key);
            else flipTask(st, key, i);
        });
    }

    // ------------------------------------------------------------ ouvrir

    static boolean open(Activity a, Intent i) {
        try {
            a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException e) {
            Toast.makeText(a, "Aucune appli ne sait ouvrir ça sur ce téléphone", Toast.LENGTH_SHORT).show();
            return false;
        }
    }
}
