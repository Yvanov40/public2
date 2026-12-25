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

    static void show(Activity a, List<AppRepository.AppEntry> apps) {
        Store store = Store.get(a);
        Map<String, Integer> usage = new HashMap<>();
        for (Map.Entry<String, Integer> u : store.usage()) usage.put(u.getKey(), u.getValue());

        boolean grid = store.searchGrid();
        int pos = store.searchPos();
        Sheet s = new Sheet(a, null, pos);
        android.widget.TextView[] clear = {null};
        EditText q = field(a, s, clear);
        PanelFx fx = PanelFx.attach(s, q);
        s.fx = fx;
        s.input = q;
        int max = grid ? (pos == Sheet.CENTER ? 8 : 12) : MAX;
        // Une seule appli trouvée : elle s'ouvre après une courte pause dans la frappe.
        Runnable[] autoOpen = {null};
        q.setImeOptions(EditorInfo.IME_ACTION_GO);
        List<AppRepository.AppEntry> shown = new ArrayList<>();

        Runnable update = () -> {
            s.content.removeAllViews();
            shown.clear();
            String query = Sheet.fold(q.getText().toString().trim());
            clear[0].setVisibility(q.getText().length() > 0 ? View.VISIBLE : View.INVISIBLE);
            if (query.isEmpty()) {
                for (Object[] r : Recents.load(a, apps)) {
                    if (shown.size() >= max) break;
                    shown.add((AppRepository.AppEntry) r[0]);
                }
                if (!shown.isEmpty()) {
                    android.widget.TextView head = s.text("RÉCENTES", 11, Sheet.MUTED);
                    head.setLetterSpacing(0.12f);
                    head.setPadding(s.px(24), s.px(2), s.px(24), s.px(6));
                    s.content.addView(head);
                }
            } else {
                List<AppRepository.AppEntry> found = rank(apps, query, usage);
                shown.addAll(found.subList(0, Math.min(max, found.size())));
                if (autoOpen[0] != null) q.removeCallbacks(autoOpen[0]);
                if (found.size() == 1 && store.searchAutoOpen()) {
                    AppRepository.AppEntry only = found.get(0);
                    String typed = q.getText().toString();
                    autoOpen[0] = () -> {
                        if (s.dialog.isShowing() && q.getText().toString().equals(typed)) open(a, s, only, null, fx);
                    };
                    q.postDelayed(autoOpen[0], 450);
                }
            }
            if (grid) {
                grid(a, s, shown, !query.isEmpty(), query, fx);
            } else for (int i = 0; i < shown.size(); i++) {
                AppRepository.AppEntry app = shown.get(i);
                View row = listRow(a, s, app, query, i == 0 && !query.isEmpty());
                float fl = store.speedFactor();
                if (fl != 0f) { // les lignes arrivent en glissant, l'une après l'autre
                    row.setAlpha(0f);
                    row.setTranslationX(s.px(22));
                    row.animate().alpha(1f).translationX(0f).setStartDelay((long) (i * 30 * fl))
                            .setDuration((long) (240 * fl))
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
                }
                row.setOnClickListener(v -> open(a, s, app, v, fx));
                row.setOnLongClickListener(v -> place(a, s, app));
                s.content.addView(row);
            }
            if (fx != null) fx.lead(query.isEmpty() || shown.isEmpty() ? null : shown.get(0));
            // Outils du launcher qui correspondent (mètre, niveau, veilleuse…).
            boolean people = !query.isEmpty() && tools(a, s, query);
            if (people && autoOpen[0] != null) q.removeCallbacks(autoOpen[0]);
            // Contacts dont le nom correspond, sous les applis.
            if (!query.isEmpty() && store.searchContacts()) {
                people |= contacts(a, s, q.getText().toString().trim(), query);
                // Un contact trouvé : on n'ouvre pas tout seul l'unique appli, on laisse choisir.
                if (people && autoOpen[0] != null) q.removeCallbacks(autoOpen[0]);
            }
            if (!query.isEmpty() && shown.isEmpty() && !people) {
                String typed = q.getText().toString().trim();
                android.widget.TextView none = s.text("Aucune appli pour « " + typed + " »", 14, Sheet.MUTED);
                none.setGravity(android.view.Gravity.CENTER);
                none.setPadding(s.px(22), s.px(10), s.px(22), s.px(10));
                s.content.addView(none);
                // Rien trouvé : le message secoue la tête, le clavier aussi.
                if (s.keys != null) s.keys.miss();
                if (store.speedFactor() != 0f) {
                    android.animation.ObjectAnimator no = android.animation.ObjectAnimator.ofFloat(none,
                            View.TRANSLATION_X, 0f, -s.px(10), s.px(9), -s.px(6), s.px(4), -s.px(2), 0f);
                    no.setDuration(420);
                    no.start();
                }
                android.widget.TextView web = s.text("Chercher sur le web   ↵", 15, s.accent);
                web.setGravity(android.view.Gravity.CENTER);
                web.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                web.setPadding(s.px(16), s.px(12), s.px(16), s.px(12));
                web.setBackground(pill(s, (s.accent & 0x00FFFFFF) | 0x26000000, (s.accent & 0x00FFFFFF) | 0x66000000, 18));
                web.setOnClickListener(v -> web(a, s, typed));
                android.widget.LinearLayout.LayoutParams wl = new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
                wl.setMargins(s.px(18), 0, s.px(18), s.px(6));
                s.content.addView(web, wl);
            }
            // Les résultats changent en fondu, sans à-coup.
            if (store.speedFactor() != 0f && s.dialog.isShowing()) {
                s.content.setAlpha(0.55f);
                s.content.animate().alpha(1f).setDuration(130).start();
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
                if (fx != null) fx.key();
                update.run();
                if (s.keys != null) guide(s, apps, Sheet.fold(q.getText().toString().trim()), shown);
            }
        });
        q.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN);
            if (!enter) return false;
            String text = q.getText().toString().trim();
            if (!shown.isEmpty() && !text.isEmpty()) open(a, s, shown.get(0), null, fx);
            else if (!text.isEmpty()) web(a, s, text);
            return true;
        });

        update.run();
        s.onSystemKeys = () -> closeWithKeyboard(s);
        s.show();
        s.typeNow();
    }

    /** Le clavier montre la suite : lettres qui mènent à une appli, et celle de la première trouvée. */
    private static void guide(Sheet s, List<AppRepository.AppEntry> apps, String query, List<AppRepository.AppEntry> shown) {
        if (query.isEmpty() || shown.isEmpty()) {
            s.keys.guide(null, (char) 0, s.accent);
            return;
        }
        List<String> names = new ArrayList<>();
        for (AppRepository.AppEntry e : apps) {
            String n = Sheet.fold(e.label);
            if (matches(n, query)) names.add(n);
        }
        StringBuilder b = new StringBuilder();
        for (char c = 'a'; c <= 'z'; c++) {
            for (String n : names) {
                if (matches(n, query + c)) {
                    b.append(c);
                    break;
                }
            }
        }
        String first = Sheet.fold(shown.get(0).label);
        int at = first.indexOf(query);
        char next = at >= 0 && at + query.length() < first.length() ? first.charAt(at + query.length()) : 0;
        s.keys.guide(b.length() == 0 ? null : b.toString(), next >= 'a' && next <= 'z' ? next : 0,
                HomeGrid.dominant(shown.get(0)));
    }

    private static boolean matches(String label, String query) {
        return label.contains(query) || initials(label).startsWith(query);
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

    // ------------------------------------------------------------ contacts

    private static final int REQ_CONTACTS = 77;

    /**
     * Ajoute sous les applis les contacts dont le nom correspond (3 au plus). Sans l'autorisation
     * « Contacts », une ligne propose de la donner. Renvoie true si un contact est affiché.
     */
    /** Outils intégrés, trouvés par leurs mots : {symbole, nom, action, mots-clés}. */
    private static final Object[][] TOOLS = {
            {"📏", "Mètre", Actions.RULER, "metre regle mesure mesurer centimetre ruler"},
            {"◎", "Niveau à bulle", Actions.LEVEL, "niveau bulle aplomb horizontal level"},
            {"☾", "Veilleuse", Actions.NIGHT_LIGHT, "veilleuse lumiere nuit enfant"},
            {"🔦", "Lampe torche", Actions.TORCH, "lampe torche flash lumiere"},
            {"◌", "Entourer pour chercher", Actions.CIRCLE_SEARCH, "entourer chercher lens circle"},
    };

    /** Une rangée de pastilles pour les outils dont un mot commence par la recherche. */
    private static boolean tools(Activity a, Sheet s, String query) {
        if (query.length() < 2) return false;
        android.widget.LinearLayout row = null;
        for (Object[] t : TOOLS) {
            boolean match = false;
            for (String w : ((String) t[3]).split(" ")) {
                if (w.startsWith(query)) {
                    match = true;
                    break;
                }
            }
            if (!match) continue;
            if (row == null) {
                android.widget.TextView head = s.text("OUTILS", 11, Sheet.MUTED);
                head.setLetterSpacing(0.12f);
                head.setPadding(s.px(24), s.px(8), s.px(24), s.px(4));
                s.content.addView(head);
                row = new android.widget.LinearLayout(a);
                row.setPadding(s.px(18), 0, s.px(18), s.px(6));
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(a);
                hs.setHorizontalScrollBarEnabled(false);
                hs.addView(row);
                s.content.addView(hs);
            }
            android.widget.TextView chip = s.text(t[0] + "  " + t[1], 14, Sheet.TEXT);
            chip.setPadding(s.px(14), s.px(9), s.px(16), s.px(9));
            chip.setBackground(pill(s, (s.accent & 0x00FFFFFF) | 0x22000000, (s.accent & 0x00FFFFFF) | 0x55000000, 18));
            int action = (Integer) t[2];
            chip.setOnClickListener(v -> {
                Haptics.play(v, android.view.HapticFeedbackConstants.CONFIRM);
                s.dialog.dismiss();
                Actions.run(a, action, null);
            });
            android.widget.LinearLayout.LayoutParams cl = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            cl.rightMargin = s.px(8);
            row.addView(chip, cl);
            if (Store.get(a).speedFactor() != 0f) {
                chip.setScaleX(0.85f);
                chip.setScaleY(0.85f);
                chip.setAlpha(0f);
                chip.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(row.getChildCount() * 40L)
                        .setDuration(220).setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
            }
        }
        return row != null;
    }

    private static boolean contacts(Activity a, Sheet s, String typed, String query) {
        if (typed.length() < 2) return false;
        if (a.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.widget.TextView ask = s.text("Chercher aussi dans les contacts  ›", 13, s.accent);
            ask.setGravity(android.view.Gravity.CENTER);
            ask.setPadding(s.px(16), s.px(10), s.px(16), s.px(10));
            ask.setBackground(pill(s, 0, 0, 16));
            ask.setOnClickListener(v -> a.requestPermissions(
                    new String[]{android.Manifest.permission.READ_CONTACTS}, REQ_CONTACTS));
            s.content.addView(ask);
            return false;
        }
        List<String[]> found = new ArrayList<>(); // {id, clé, nom, numéro, photo}
        android.database.Cursor c = null;
        try {
            android.net.Uri uri = android.net.Uri.withAppendedPath(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
                    android.net.Uri.encode(typed));
            c = a.getContentResolver().query(uri, new String[]{
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    android.provider.ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                    android.provider.ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI},
                    null, null, android.provider.ContactsContract.CommonDataKinds.Phone.STARRED + " DESC, "
                            + android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
            java.util.Set<String> seen = new java.util.HashSet<>();
            while (c != null && c.moveToNext() && found.size() < 3) {
                String id = c.getString(0), name = c.getString(2);
                // Le filtre du téléphone cherche aussi dans les numéros : on ne garde que les noms.
                if (name == null || !Sheet.fold(name).contains(query) || !seen.add(id)) continue;
                found.add(new String[]{id, c.getString(1), name, c.getString(3), c.getString(4)});
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (c != null) c.close();
        }
        if (found.isEmpty()) return false;
        android.widget.TextView head = s.text("CONTACTS", 11, Sheet.MUTED);
        head.setLetterSpacing(0.12f);
        head.setPadding(s.px(24), s.px(10), s.px(24), s.px(4));
        s.content.addView(head);
        for (String[] p : found) s.content.addView(contactRow(a, s, p, query));
        return true;
    }

    /** Un contact : photo ou initiale, nom, numéro ; à droite « Appeler » et « SMS ». */
    private static View contactRow(Activity a, Sheet s, String[] p, String query) {
        android.widget.LinearLayout r = new android.widget.LinearLayout(a);
        r.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(s.px(54));
        r.setPadding(s.px(14), s.px(6), s.px(8), s.px(6));
        r.setBackground(pill(s, 0, 0, 18));

        View avatar;
        android.graphics.drawable.GradientDrawable round = new android.graphics.drawable.GradientDrawable();
        round.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        round.setColor((s.accent & 0x00FFFFFF) | 0x33000000);
        if (p[4] != null) {
            android.widget.ImageView iv = new android.widget.ImageView(a);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            try {
                iv.setImageURI(android.net.Uri.parse(p[4]));
            } catch (RuntimeException ignored) {
            }
            iv.setBackground(round);
            iv.setClipToOutline(true);
            avatar = iv;
        } else {
            android.widget.TextView t = s.text(p[2].isEmpty() ? "?" : p[2].substring(0, 1).toUpperCase(), 17, s.accent);
            t.setGravity(android.view.Gravity.CENTER);
            t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            t.setBackground(round);
            avatar = t;
        }
        android.widget.LinearLayout.LayoutParams al = new android.widget.LinearLayout.LayoutParams(s.px(38), s.px(38));
        al.rightMargin = s.px(14);
        r.addView(avatar, al);

        android.widget.LinearLayout texts = new android.widget.LinearLayout(a);
        texts.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.TextView name = s.text("", 16, Sheet.TEXT);
        name.setText(mark(p[2], query, s.accent));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        if (p[3] != null) {
            android.widget.TextView num = s.text(p[3], 12, Sheet.MUTED);
            num.setSingleLine(true);
            texts.addView(num);
            // Sous le nom : les façons de le joindre.
            android.widget.LinearLayout ways = new android.widget.LinearLayout(a);
            ways.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            ways.setPadding(0, s.px(6), 0, s.px(2));
            String number = android.net.Uri.encode(p[3]);
            ways.addView(contactButton(a, s, "Appeler", s.accent,
                    new Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + number))));
            ways.addView(contactButton(a, s, "SMS", s.accent,
                    new Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + number))));
            Intent wa = whatsApp(a, p[0], p[3]);
            if (wa != null) ways.addView(contactButton(a, s, "WhatsApp", 0xFF4ADE80, wa));
            texts.addView(ways);
        }
        r.addView(texts, new android.widget.LinearLayout.LayoutParams(0,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.setOnClickListener(v -> {
            s.dialog.dismiss();
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts
                        .getLookupUri(Long.parseLong(p[0]), p[1])).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) {
            }
        });
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(s.px(10), s.px(1), s.px(10), s.px(1));
        r.setLayoutParams(lp);
        return r;
    }

    /**
     * Ouvre la conversation WhatsApp du contact, par son numéro au format international.
     * null si WhatsApp n'est pas installé.
     */
    private static Intent whatsApp(Activity a, String contactId, String number) {
        String pkg = null;
        for (String candidate : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try {
                a.getPackageManager().getPackageInfo(candidate, 0);
                pkg = candidate;
                break;
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
        }
        if (pkg == null) return null;
        // Lien officiel « discuter avec ce numéro », au format international (06… devient 336…).
        String iso = "FR";
        try {
            android.telephony.TelephonyManager tm = a.getSystemService(android.telephony.TelephonyManager.class);
            String sim = tm == null ? null : tm.getSimCountryIso();
            if (sim == null || sim.isEmpty()) sim = java.util.Locale.getDefault().getCountry();
            if (sim != null && !sim.isEmpty()) iso = sim.toUpperCase(java.util.Locale.ROOT);
        } catch (RuntimeException ignored) {
        }
        String e164 = android.telephony.PhoneNumberUtils.formatNumberToE164(number, iso);
        String digits = (e164 != null ? e164 : number).replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return null;
        return new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://api.whatsapp.com/send?phone=" + digits))
                .setPackage(pkg);
    }

    private static View contactButton(Activity a, Sheet s, String label, int color, Intent intent) {
        android.widget.TextView b = s.text(label, 12.5f, color);
        b.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        b.setPadding(s.px(11), s.px(7), s.px(11), s.px(7));
        b.setBackground(pill(s, (color & 0x00FFFFFF) | 0x24000000, 0, 14));
        b.setOnClickListener(v -> {
            s.dialog.dismiss();
            try {
                a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) {
            }
        });
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = s.px(6);
        b.setLayoutParams(lp);
        return b;
    }

    /** Fond arrondi avec ondulation au toucher, liseré facultatif (0 = aucun). */
    private static android.graphics.drawable.Drawable pill(Sheet s, int color, int stroke, int radiusDp) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(s.px(radiusDp));
        bg.setColor(color);
        if (stroke != 0) bg.setStroke(Math.max(1, s.px(1)), stroke);
        android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
        mask.setCornerRadius(s.px(radiusDp));
        mask.setColor(0xFFFFFFFF);
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Sheet.RIPPLE), bg, mask);
    }

    /** Champ de recherche : loupe, saisie, croix pour effacer ; liseré d'accent. */
    private static EditText field(Activity a, Sheet s, android.widget.TextView[] clear) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        box.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Sheet.FIELD);
        bg.setCornerRadius(s.px(24));
        bg.setStroke(Math.max(1, s.px(1.2f)), (s.accent & 0x00FFFFFF) | 0x88000000);
        box.setBackground(bg);
        box.setPadding(s.px(16), 0, s.px(6), 0);
        android.widget.TextView glass = s.text("⌕", 20, s.accent);
        box.addView(glass);
        EditText e = new EditText(a);
        e.setHint("Rechercher une appli");
        e.setHintTextColor(Sheet.MUTED);
        e.setTextColor(Sheet.TEXT);
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16.5f);
        e.setSingleLine(true);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        e.setBackground(null);
        e.setPadding(s.px(12), s.px(13), s.px(8), s.px(13));
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.graphics.drawable.GradientDrawable cursor = new android.graphics.drawable.GradientDrawable();
            cursor.setColor(s.accent);
            cursor.setSize(s.px(2), s.px(20));
            e.setTextCursorDrawable(cursor);
        }
        box.addView(e, new android.widget.LinearLayout.LayoutParams(0,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.TextView x = s.text("✕", 14, Sheet.MUTED);
        x.setGravity(android.view.Gravity.CENTER);
        x.setBackground(pill(s, 0, 0, 18));
        x.setVisibility(View.INVISIBLE);
        x.setOnClickListener(v -> e.setText(""));
        box.addView(x, new android.widget.LinearLayout.LayoutParams(s.px(38), s.px(38)));
        clear[0] = x;
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(s.px(16), s.px(2), s.px(16), s.px(12));
        s.panel.addView(box, s.panel.indexOfChild((View) s.content.getParent()), lp);
        return e;
    }

    /** Le nom de l'appli avec la partie tapée en couleur d'accent. */
    private static CharSequence mark(String label, String query, int accent) {
        if (query == null || query.isEmpty()) return label;
        String folded = Sheet.fold(label);
        if (folded.length() != label.length()) return label;
        int at = folded.indexOf(query);
        // De préférence au début d'un mot.
        for (int i = folded.indexOf(query); i >= 0; i = folded.indexOf(query, i + 1)) {
            if (i == 0 || !Character.isLetterOrDigit(folded.charAt(i - 1))) {
                at = i;
                break;
            }
        }
        if (at < 0) return label;
        android.text.SpannableString sp = new android.text.SpannableString(label);
        sp.setSpan(new android.text.style.ForegroundColorSpan(accent), at, at + query.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sp.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, at + query.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    /** Ligne de la liste : icône, nom (partie tapée en couleur), « ↵ » sur celle qu'Entrée ouvre. */
    private static View listRow(Activity a, Sheet s, AppRepository.AppEntry app, String query, boolean first) {
        boolean newLeader = first && !String.valueOf(app.component).equals(leader);
        if (first) leader = String.valueOf(app.component);
        android.widget.LinearLayout r = first && Store.get(a).speedFactor() != 0f
                ? new Orbit(a, s.accent, s.dp, newLeader) : new android.widget.LinearLayout(a);
        r.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(s.px(54));
        r.setPadding(s.px(14), s.px(6), s.px(14), s.px(6));
        r.setBackground(first ? pill(s, (s.accent & 0x00FFFFFF) | 0x26000000, (s.accent & 0x00FFFFFF) | 0x55000000, 18)
                : pill(s, 0, 0, 18));
        android.widget.ImageView icon = new android.widget.ImageView(a);
        icon.setImageDrawable(Sheet.copy(app.icon));
        android.widget.LinearLayout.LayoutParams il = new android.widget.LinearLayout.LayoutParams(s.px(38), s.px(38));
        il.rightMargin = s.px(14);
        r.addView(icon, il);
        android.widget.TextView name = s.text("", 16, Sheet.TEXT);
        name.setText(mark(app.label, query, s.accent));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(name, new android.widget.LinearLayout.LayoutParams(0,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (first) r.addView(s.text("↵", 17, s.accent));
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(s.px(10), s.px(1), s.px(10), s.px(1));
        r.setLayoutParams(lp);
        return r;
    }

    /** Grille d'icônes (4 par ligne), la première mise en avant quand on a tapé quelque chose. */
    private static void grid(Activity a, Sheet s, List<AppRepository.AppEntry> apps, boolean highlightFirst,
                             String query, PanelFx fx) {
        int cols = 4;
        android.widget.LinearLayout row = null;
        for (int i = 0; i < apps.size(); i++) {
            if (i % cols == 0) {
                row = new android.widget.LinearLayout(a);
                row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                row.setPadding(s.px(10), 0, s.px(10), 0);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                s.content.addView(row);
            }
            AppRepository.AppEntry app = apps.get(i);
            boolean first = i == 0 && highlightFirst;
            boolean newLeader = first && !String.valueOf(app.component).equals(leader);
            if (first) leader = String.valueOf(app.component);
            android.widget.LinearLayout cell = first && Store.get(a).speedFactor() != 0f
                    ? new Orbit(a, s.accent, s.dp, newLeader) : new android.widget.LinearLayout(a);
            cell.setOrientation(android.widget.LinearLayout.VERTICAL);
            cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            cell.setPadding(s.px(2), s.px(8), s.px(2), s.px(8));
            cell.setBackground(first
                    ? pill(s, (s.accent & 0x00FFFFFF) | 0x2B000000, (s.accent & 0x00FFFFFF) | 0x66000000, 18)
                    : pill(s, 0, 0, 18));
            android.widget.ImageView icon = new android.widget.ImageView(a);
            icon.setImageDrawable(Sheet.copy(app.icon));
            cell.addView(icon, new android.widget.LinearLayout.LayoutParams(s.px(40), s.px(40)));
            android.widget.TextView name = s.text("", 11, Sheet.TEXT);
            name.setText(mark(app.label, query, s.accent));
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(android.view.Gravity.CENTER);
            name.setPadding(0, s.px(6), 0, 0);
            cell.addView(name, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
            cell.setTag(app); // retrouvée au lancement (PanelFx.burst)
            cell.setOnClickListener(v -> open(a, s, app, v, fx));
            cell.setOnLongClickListener(v -> place(a, s, app));
            // Chaque résultat apparaît en grandissant, l'un après l'autre.
            float f = Store.get(a).speedFactor();
            if (f != 0f) {
                cell.setScaleX(0.7f);
                cell.setScaleY(0.7f);
                cell.setAlpha(0f);
                cell.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay((long) (i * 28 * f))
                        .setDuration((long) (260 * f))
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
            }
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

    /**
     * Case de l'appli la plus proche de ce qu'on tape (celle qu'Entrée ouvre) : comme dans les
     * dossiers, un halo d'accent derrière l'icône, une onde qui jaillit quand elle prend la
     * première place et deux arcs lumineux en orbite autour d'elle.
     */
    /** L'appli en tête des résultats la dernière fois (l'onde ne rejaillit que si elle change). */
    private static String leader;

    private static final class Orbit extends android.widget.LinearLayout {
        private final int accent;
        private final float dp;
        private long born = android.os.SystemClock.uptimeMillis();

        Orbit(android.content.Context c, int accent, float dp, boolean wave) {
            super(c);
            this.accent = accent;
            this.dp = dp;
            if (!wave) born = 0;
            setWillNotDraw(false);
        }

        @Override
        protected void dispatchDraw(android.graphics.Canvas c) {
            View icon = getChildCount() > 0 ? getChildAt(0) : null;
            if (icon == null) {
                super.dispatchDraw(c);
                return;
            }
            float x = icon.getLeft() + icon.getWidth() / 2f, y = icon.getTop() + icon.getHeight() / 2f;
            // Le même halo, la même onde et la même orbite que dans les dossiers.
            Fx.hover(c, dp, x, y, icon.getWidth() / 2f, accent, 1f, Fx.ping(born), 6 * dp, true);
            super.dispatchDraw(c);
            if (isAttachedToWindow()) postInvalidateOnAnimation();
        }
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

    /** Ouvre l'appli ; touchée dans la liste, elle s'agrandit depuis son icône. */
    private static void open(Activity a, Sheet s, AppRepository.AppEntry app, View from,
                             PanelFx fx) {
        android.graphics.Rect bounds = null;
        if (from != null) {
            int[] loc = new int[2];
            from.getLocationOnScreen(loc);
            bounds = new android.graphics.Rect(loc[0], loc[1], loc[0] + from.getWidth(), loc[1] + from.getHeight());
        }
        if (fx != null) fx.burst(app);
        s.dialog.dismiss();
        View root = a.getWindow().getDecorView();
        Launcher.launch(a, app, bounds, bounds == null ? null : root);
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
