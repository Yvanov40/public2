package fr.minilauncher;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Recherche d'applis au clavier : le clavier est déjà sorti, les résultats suivent chaque
 * lettre, Entrée ouvre la première appli trouvée.
 */
final class AppSearch {

    private static final int MAX = 8;

    private AppSearch() {
    }

    static void show(Activity a, List<AppRepository.AppEntry> all) {
        Store store = Store.get(a);
        List<AppRepository.AppEntry> apps = store.visible(all); // sans les applis masquées
        Map<String, Integer> usage = new HashMap<>();
        for (Map.Entry<String, Integer> u : store.usage()) usage.put(u.getKey(), u.getValue());

        boolean grid = store.searchGrid();
        int pos = store.searchPos();
        Sheet s = new Sheet(a, null, pos);
        EditText q = s.addSearch("⌕   Rechercher une appli");
        int max = grid ? (pos == Sheet.CENTER ? 8 : 12) : MAX;
        // Une seule appli trouvée : elle s'ouvre après une courte pause dans la frappe.
        Runnable[] autoOpen = {null};
        q.setImeOptions(EditorInfo.IME_ACTION_GO);
        List<AppRepository.AppEntry> shown = new ArrayList<>();

        Runnable update = () -> {
            s.content.removeAllViews();
            shown.clear();
            String query = Sheet.fold(q.getText().toString().trim());
            if (query.isEmpty()) {
                for (Object[] r : Recents.load(a, apps)) {
                    if (shown.size() >= max) break;
                    shown.add((AppRepository.AppEntry) r[0]);
                }
            } else {
                List<AppRepository.AppEntry> found = rank(apps, query, usage);
                shown.addAll(found.subList(0, Math.min(max, found.size())));
                if (autoOpen[0] != null) q.removeCallbacks(autoOpen[0]);
                if (found.size() == 1 && store.searchAutoOpen()) {
                    AppRepository.AppEntry only = found.get(0);
                    String typed = q.getText().toString();
                    autoOpen[0] = () -> {
                        if (s.dialog.isShowing() && q.getText().toString().equals(typed)) open(a, s, only);
                    };
                    q.postDelayed(autoOpen[0], 450);
                }
            }
            if (grid) {
                grid(a, s, shown, !query.isEmpty());
            } else for (int i = 0; i < shown.size(); i++) {
                AppRepository.AppEntry app = shown.get(i);
                if (i > 0) s.addDivider();
                Sheet.Item it = new Sheet.Item(app.label);
                it.icon = app.icon;
                if (i == 0 && !query.isEmpty()) {
                    it.selected = true;           // ouverte par Entrée
                    it.subtitle = "Entrée pour ouvrir";
                }
                View row = s.row(it);
                row.setOnClickListener(v -> open(a, s, app));
                row.setOnLongClickListener(v -> place(a, s, app));
                s.content.addView(row);
            }
            if (!query.isEmpty()) {
                String typed = q.getText().toString().trim();
                // Calcul tapé (« 12*3,5 ») : le résultat, à toucher pour le copier.
                Double result = store.searchCalc() ? calc(typed) : null;
                if (result != null) {
                    String text = format(result);
                    Sheet.Item it = new Sheet.Item("= " + text);
                    it.subtitle = "Toucher pour copier";
                    it.selected = shown.isEmpty();
                    View row = s.row(it);
                    row.setOnClickListener(v -> {
                        android.content.ClipboardManager cm = a.getSystemService(android.content.ClipboardManager.class);
                        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("résultat", text));
                        android.widget.Toast.makeText(a, text + " copié", android.widget.Toast.LENGTH_SHORT).show();
                        s.dialog.dismiss();
                    });
                    s.content.addView(row);
                }
                chips(a, s, typed);
            }
        };

        q.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence c, int st, int n, int af) {
            }

            @Override
            public void onTextChanged(CharSequence c, int st, int b, int n) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                update.run();
            }
        });
        q.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN);
            if (!enter) return false;
            String text = q.getText().toString().trim();
            if (!shown.isEmpty() && !text.isEmpty()) open(a, s, shown.get(0));
            else if (!text.isEmpty()) web(a, s, text);
            return true;
        });

        update.run();
        s.show();
        if (s.dialog.getWindow() != null) {
            s.dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        q.requestFocus();
        closeWithKeyboard(s);
    }

    /** Le clavier redescend (Retour, flèche du clavier, glissé) : la recherche se ferme aussi. */
    private static void closeWithKeyboard(Sheet s) {
        if (s.dialog.getWindow() == null) return;
        View decor = s.dialog.getWindow().getDecorView();
        boolean[] seen = {false};
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            decor.setOnApplyWindowInsetsListener((v, insets) -> {
                boolean visible = insets.isVisible(android.view.WindowInsets.Type.ime());
                if (visible) seen[0] = true;
                else if (seen[0] && s.dialog.isShowing()) s.dialog.dismiss();
                return v.onApplyWindowInsets(insets);
            });
        } else {
            int screen = decor.getResources().getDisplayMetrics().heightPixels;
            decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                android.graphics.Rect r = new android.graphics.Rect();
                decor.getWindowVisibleDisplayFrame(r);
                boolean visible = screen - r.bottom > screen * 0.15f;
                if (visible) seen[0] = true;
                else if (seen[0] && s.dialog.isShowing()) s.dialog.dismiss();
            });
        }
    }

    /**
     * Classement : le nom commence par la recherche, puis un mot du nom, puis les initiales
     * (« gm » → Google Maps), puis le nom la contient. À égalité : les plus utilisées d'abord.
     */
    static List<AppRepository.AppEntry> rank(List<AppRepository.AppEntry> apps, String query,
                                             Map<String, Integer> usage) {
        List<Object[]> scored = new ArrayList<>();
        for (AppRepository.AppEntry e : apps) {
            String label = Sheet.fold(e.label);
            int score;
            if (label.startsWith(query)) score = 0;
            else if (wordStarts(label, query)) score = 1;
            else if (initials(label).startsWith(query)) score = 2;
            else if (label.contains(query)) score = 3;
            else continue;
            Integer u = usage.get(Store.key(e.component));
            scored.add(new Object[]{e, score, u == null ? 0 : u});
        }
        scored.sort((x, y) -> {
            int c = Integer.compare((Integer) x[1], (Integer) y[1]);
            if (c != 0) return c;
            return Integer.compare((Integer) y[2], (Integer) x[2]);
        });
        List<AppRepository.AppEntry> out = new ArrayList<>();
        for (int i = 0; i < Math.min(12, scored.size()); i++) out.add((AppRepository.AppEntry) scored.get(i)[0]);
        return out;
    }

    /** Grille d'icônes (4 par ligne), la première mise en avant quand on a tapé quelque chose. */
    private static void grid(Activity a, Sheet s, List<AppRepository.AppEntry> apps, boolean highlightFirst) {
        int cols = 4;
        android.widget.LinearLayout row = null;
        for (int i = 0; i < apps.size(); i++) {
            if (i % cols == 0) {
                row = new android.widget.LinearLayout(a);
                row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                row.setPadding(s.px(10), 0, s.px(10), 0);
                s.content.addView(row);
            }
            AppRepository.AppEntry app = apps.get(i);
            android.widget.LinearLayout cell = new android.widget.LinearLayout(a);
            cell.setOrientation(android.widget.LinearLayout.VERTICAL);
            cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            cell.setPadding(s.px(2), s.px(8), s.px(2), s.px(8));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(s.px(18));
            bg.setColor(i == 0 && highlightFirst ? ((s.accent & 0x00FFFFFF) | 0x33000000) : 0);
            android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
            mask.setCornerRadius(s.px(18));
            mask.setColor(0xFFFFFFFF);
            cell.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Sheet.RIPPLE), bg, mask));
            android.widget.ImageView icon = new android.widget.ImageView(a);
            icon.setImageDrawable(Sheet.copy(app.icon));
            cell.addView(icon, new android.widget.LinearLayout.LayoutParams(s.px(40), s.px(40)));
            android.widget.TextView name = s.text(app.label, 11, Sheet.TEXT);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(android.view.Gravity.CENTER);
            name.setPadding(0, s.px(6), 0, 0);
            cell.addView(name, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
            cell.setOnClickListener(v -> open(a, s, app));
            cell.setOnLongClickListener(v -> place(a, s, app));
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(s.px(2), s.px(2), s.px(2), s.px(2));
            row.addView(cell, lp);
        }
        // Cases vides pour garder la largeur des colonnes sur la dernière ligne.
        if (row != null) {
            for (int k = apps.size() % cols; k != 0 && k < cols; k++) {
                row.addView(new View(a), new android.widget.LinearLayout.LayoutParams(0, 1, 1f));
            }
        }
    }

    /** Chercher le texte tapé ailleurs : web, Play Store, YouTube, Maps. */
    private static void chips(Activity a, Sheet s, String text) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(a);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setPadding(s.px(14), s.px(6), s.px(14), s.px(4));
        String[] names = {"Web", "Play Store", "YouTube", "Maps"};
        for (int i = 0; i < names.length; i++) {
            int which = i;
            android.widget.TextView chip = s.text(names[i], 13, s.accent);
            chip.setGravity(android.view.Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(s.px(4), s.px(9), s.px(4), s.px(9));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Sheet.FIELD);
            bg.setCornerRadius(s.px(16));
            android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
            mask.setColor(0xFFFFFFFF);
            mask.setCornerRadius(s.px(16));
            chip.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Sheet.RIPPLE), bg, mask));
            chip.setOnClickListener(v -> elsewhere(a, s, which, text));
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(s.px(3), 0, s.px(3), 0);
            row.addView(chip, lp);
        }
        s.content.addView(row);
    }

    private static void elsewhere(Activity a, Sheet s, int which, String text) {
        if (which == 0) {
            web(a, s, text);
            return;
        }
        s.dialog.dismiss();
        String q = android.net.Uri.encode(text);
        Intent[] tries;
        if (which == 1) {
            tries = new Intent[]{view("market://search?q=" + q), view("https://play.google.com/store/search?q=" + q)};
        } else if (which == 2) {
            tries = new Intent[]{new Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube")
                    .putExtra("query", text), view("https://www.youtube.com/results?search_query=" + q)};
        } else {
            tries = new Intent[]{view("geo:0,0?q=" + q), view("https://www.google.com/maps/search/" + q)};
        }
        for (Intent i : tries) {
            try {
                a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static Intent view(String uri) {
        return new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri));
    }

    // ------------------------------------------------------------ calculatrice

    private static String format(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < 1e15) return String.valueOf((long) Math.rint(v));
        String s = String.format(java.util.Locale.FRANCE, "%.6f", v);
        s = s.replaceAll("0+$", "");
        return s.endsWith(",") ? s.substring(0, s.length() - 1) : s;
    }

    /** Résultat d'un calcul simple (+ − × ÷ % ^ parenthèses), ou null si ce n'en est pas un. */
    static Double calc(String text) {
        String e = text.replace(" ", "").replace(',', '.').replace('×', '*').replace('x', '*')
                .replace('÷', '/').replace('−', '-');
        if (e.isEmpty() || !e.matches("[0-9+\\-*/().%^]+") || !e.matches(".*[0-9].*")
                || !e.matches(".*[+\\-*/%^].*") || e.matches("[+\\-]?[0-9.]+")) return null;
        try {
            int[] pos = {0};
            double v = sum(e, pos);
            if (pos[0] != e.length() || Double.isNaN(v) || Double.isInfinite(v)) return null;
            return v;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static double sum(String e, int[] p) {
        double v = product(e, p);
        while (p[0] < e.length()) {
            char c = e.charAt(p[0]);
            if (c == '+') {
                p[0]++;
                v += product(e, p);
            } else if (c == '-') {
                p[0]++;
                v -= product(e, p);
            } else break;
        }
        return v;
    }

    private static double product(String e, int[] p) {
        double v = power(e, p);
        while (p[0] < e.length()) {
            char c = e.charAt(p[0]);
            if (c == '*') {
                p[0]++;
                v *= power(e, p);
            } else if (c == '/') {
                p[0]++;
                v /= power(e, p);
            } else break;
        }
        return v;
    }

    private static double power(String e, int[] p) {
        double v = unary(e, p);
        if (p[0] < e.length() && e.charAt(p[0]) == '^') {
            p[0]++;
            v = Math.pow(v, power(e, p));
        }
        return v;
    }

    private static double unary(String e, int[] p) {
        if (p[0] < e.length() && e.charAt(p[0]) == '-') {
            p[0]++;
            return -unary(e, p);
        }
        if (p[0] < e.length() && e.charAt(p[0]) == '+') {
            p[0]++;
            return unary(e, p);
        }
        double v;
        if (p[0] < e.length() && e.charAt(p[0]) == '(') {
            p[0]++;
            v = sum(e, p);
            if (p[0] >= e.length() || e.charAt(p[0]) != ')') throw new IllegalArgumentException();
            p[0]++;
        } else {
            int start = p[0];
            while (p[0] < e.length() && (Character.isDigit(e.charAt(p[0])) || e.charAt(p[0]) == '.')) p[0]++;
            if (start == p[0]) throw new IllegalArgumentException();
            v = Double.parseDouble(e.substring(start, p[0]));
        }
        while (p[0] < e.length() && e.charAt(p[0]) == '%') { // 20% = 0,2
            p[0]++;
            v /= 100.0;
        }
        return v;
    }

    private static boolean wordStarts(String label, String q) {
        for (String w : label.split("[\\s\\-_.:]+")) if (w.startsWith(q)) return true;
        return false;
    }

    private static String initials(String label) {
        StringBuilder b = new StringBuilder();
        for (String w : label.split("[\\s\\-_.:]+")) if (!w.isEmpty()) b.append(w.charAt(0));
        return b.toString();
    }

    /** Maintenue : la recherche se ferme et l'appli attend d'être posée sur l'accueil. */
    private static boolean place(Activity a, Sheet s, AppRepository.AppEntry app) {
        if (!(a instanceof HomeActivity)) return false;
        s.dialog.dismiss();
        ((HomeActivity) a).placeOnHome(app);
        return true;
    }

    private static void open(Activity a, Sheet s, AppRepository.AppEntry app) {
        s.dialog.dismiss();
        Launcher.launch(a, app, null, null);
    }

    private static void web(Activity a, Sheet s, String text) {
        s.dialog.dismiss();
        try {
            a.startActivity(new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, text));
        } catch (ActivityNotFoundException e) {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(text))));
            } catch (ActivityNotFoundException ignored) {
            }
        }
    }
}
