package fr.minilauncher;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.TrafficStats;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** La deuxième série de widgets : agenda, santé, téléphone, plaisir et jeux. Même verre, même vie. */
final class MiniMore extends MiniView {

    private static final Set<String> MINE = new HashSet<>(Arrays.asList("agenda", "alarm", "holidays", "steps", "water",
            "habit", "breath", "screen", "net", "photo", "planets", "proverb", "pet", "dice", "coin", "ttt", "counter"));

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "widgets");
        t.setDaemon(true);
        return t;
    });
    private static final Random LUCK = new Random();
    private static final int GREEN = 0xFF7EE0A1, GOLD = 0xFFFFD166, DARK = 0xFF12141B, PINK = 0xFFFF8FA3;

    private MiniMore(Context c, String key, boolean demo) {
        super(c, key, demo);
    }

    /** La vue d'un widget, quelle que soit sa série. */
    static MiniView make(Context c, String key, boolean demo) {
        return MINE.contains(Minis.type(key)) ? new MiniMore(c, key, demo) : new MiniView(c, key, demo);
    }

    // ------------------------------------------------------------ vie

    @Override
    void woke() {
        switch (type) {
            case "agenda": readAgenda(getContext(), false); break;
            case "steps": Steps.listen(getContext()); break;
            case "screen": readScreen(getContext(), false); break;
            case "photo": readPhoto(); break;
            default: break;
        }
    }

    @Override
    long pace(long calm) {
        switch (type) {
            case "net":
                return 1000;
            case "breath":
                return breathing() ? 25 : calm;
            default:
                return calm;
        }
    }

    @Override
    void more(Canvas c) {
        switch (type) {
            case "agenda": agenda(c); break;
            case "alarm": alarm(c); break;
            case "holidays": holidays(c); break;
            case "steps": steps(c); break;
            case "water": water(c); break;
            case "habit": habit(c); break;
            case "breath": breath(c); break;
            case "screen": screen(c); break;
            case "net": net(c); break;
            case "photo": photo(c); break;
            case "planets": planets(c); break;
            case "proverb": proverb(c); break;
            case "pet": pet(c); break;
            case "dice": dice(c); break;
            case "coin": coin(c); break;
            case "ttt": ttt(c); break;
            case "counter": counter(c); break;
            default: break;
        }
    }

    @Override
    void press(Activity a, float x, float y) {
        switch (type) {
            case "agenda":
                agendaTap(a, y);
                break;
            case "alarm":
                Minis.open(a, new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS));
                break;
            case "holidays":
                calendar(a);
                break;
            case "steps":
                if (!Steps.allowed(a)) permission(a, "android.permission.ACTIVITY_RECOGNITION");
                else wokeAt = tapAt;
                break;
            case "water":
                put("n", glasses() + 1);
                put("day", today());
                if (glasses() == goal(8)) Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
                break;
            case "habit":
                flipDay(st, key, today());
                break;
            case "breath":
                breathAt = breathing() ? 0 : tapAt;
                break;
            case "screen":
                if (!Recents.hasUsageAccess(a)) Minis.open(a, new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                else {
                    readScreen(a, true);
                    wokeAt = tapAt;
                }
                break;
            case "net":
                Minis.open(a, new Intent(Build.VERSION.SDK_INT >= 28 ? Settings.ACTION_DATA_USAGE_SETTINGS : Settings.ACTION_WIRELESS_SETTINGS));
                break;
            case "photo":
                if (picture == null) Minis.pickPhoto(a, key);
                else wokeAt = tapAt;
                break;
            case "planets":
                planetTap(x, y);
                break;
            case "proverb":
                put("skip", num("skip") + 1);
                turnedAt = tapAt;
                break;
            case "pet":
                pats++;
                break;
            case "dice":
                rolled = new int[]{1 + LUCK.nextInt(6), 1 + LUCK.nextInt(6)};
                put("roll", rolled[0] * 10 + rolled[1]);
                break;
            case "coin":
                boolean heads = LUCK.nextBoolean();
                put("side", heads ? 1 : 2);
                put(heads ? "heads" : "tails", num(heads ? "heads" : "tails") + 1);
                break;
            case "ttt":
                play(x, y);
                break;
            case "counter":
                put("n", num("n") + (x < cx ? -1 : 1));
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------ outils

    /** Jour civil en cours, compté depuis 1970. */
    static long today() {
        long t = System.currentTimeMillis();
        return Math.floorDiv(t + TimeZone.getDefault().getOffset(t), 86400000L);
    }

    private static long dayOf(int y, int m, int d) {
        Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        u.clear();
        u.set(y, m, d);
        return Math.floorDiv(u.getTimeInMillis(), 86400000L);
    }

    private static Calendar date(long day) {
        Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        u.setTimeInMillis(day * 86400000L);
        return u;
    }

    private int goal(int usual) {
        long g = num("goal");
        return g <= 0 ? usual : (int) g;
    }

    private static int count(Store st, String k) {
        try {
            String v = st.text(k);
            return v == null ? 0 : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Demande une autorisation ; déjà refusée pour de bon : ouvre la fiche de l'appli. */
    private void permission(Activity a, String name) {
        if (st.flag("asked:" + name, false) && !a.shouldShowRequestPermissionRationale(name)) {
            Minis.open(a, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName())));
            return;
        }
        st.setFlag("asked:" + name, true);
        a.requestPermissions(new String[]{name}, 89);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    /** Temps depuis le toucher, de 0 à 1 en ms ; 1 = fini, ou animations coupées. */
    private float since(long at, float ms) {
        return at == 0 || st.speedFactor() == 0f ? 1f : clamp((now - at) / ms);
    }

    private void fill(int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    // ------------------------------------------------------------ agenda

    private static final class Event {
        long id, begin, end;
        String title;
        int color;
        boolean allDay;
    }

    private static List<Event> events;
    private static long eventsAt;

    private static boolean mayReadAgenda(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /** Les rendez-vous des 14 prochains jours, lus à part. */
    private static void readAgenda(Context c, boolean force) {
        long at = SystemClock.elapsedRealtime();
        if (!mayReadAgenda(c) || (!force && eventsAt > 0 && at - eventsAt < 15_000)) return;
        eventsAt = at;
        Context app = c.getApplicationContext();
        READER.execute(() -> {
            List<Event> out = new ArrayList<>();
            long from = System.currentTimeMillis();
            Uri.Builder u = CalendarContract.Instances.CONTENT_URI.buildUpon();
            ContentUris.appendId(u, from);
            ContentUris.appendId(u, from + 14 * 86400000L);
            try (Cursor q = app.getContentResolver().query(u.build(), new String[]{CalendarContract.Instances.EVENT_ID,
                            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR},
                    CalendarContract.Instances.VISIBLE + "=1", null, CalendarContract.Instances.BEGIN + " ASC")) {
                while (q != null && q.moveToNext() && out.size() < 20) {
                    Event e = new Event();
                    e.id = q.getLong(0);
                    e.title = q.getString(1);
                    if (e.title == null || e.title.trim().isEmpty()) e.title = "Sans titre";
                    e.begin = q.getLong(2);
                    e.end = q.getLong(3);
                    e.allDay = q.getInt(4) == 1;
                    e.color = q.getInt(5) | 0xFF000000;
                    if (e.allDay) { // jours entiers : donnés à minuit UTC, ramenés au jour d'ici
                        e.begin -= TimeZone.getDefault().getOffset(e.begin);
                        e.end -= TimeZone.getDefault().getOffset(e.end);
                    }
                    if (e.end > from) out.add(e);
                }
            } catch (RuntimeException ignored) {
            }
            out.sort((x, y) -> Long.compare(x.begin, y.begin));
            MAIN.post(() -> {
                events = out;
                wakeAll("agenda");
            });
        });
    }

    private final List<Event> agendaShown = new ArrayList<>();
    private float agendaRow = 1;

    private void agenda(Canvas c) {
        agendaShown.clear();
        if (!demo && !mayReadAgenda(getContext())) {
            ask(c, "Agenda", "Touche pour autoriser l'accès");
            return;
        }
        List<Event> all = new ArrayList<>();
        if (demo) {
            String[] t = {"Dentiste", "Anniversaire de Léa", "Réunion d'équipe"};
            int[] k = {0xFF6FD3FF, PINK, GREEN};
            for (int i = 0; i < 3; i++) {
                Event e = new Event();
                e.title = t[i];
                e.color = k[i];
                e.allDay = i == 1;
                Calendar d = (Calendar) cal.clone();
                d.set(Calendar.HOUR_OF_DAY, i == 1 ? 0 : 14 + i);
                d.set(Calendar.MINUTE, 30);
                d.add(Calendar.DAY_OF_YEAR, i);
                e.begin = d.getTimeInMillis();
                e.end = e.begin + 3600_000L;
                all.add(e);
            }
        } else if (events != null) {
            long t = System.currentTimeMillis();
            for (Event e : events) if (e.end > t) all.add(e);
        }
        if (all.isEmpty()) {
            ask(c, events == null && !demo ? "Lecture de l'agenda…" : "Rien de prévu", events == null && !demo ? "" : "dans les 14 prochains jours");
            return;
        }
        int fit = Math.max(1, Math.min(6, (int) (H / (36 * dp)))), n = Math.min(fit, all.size());
        agendaRow = Math.min(H / n, 60 * dp);
        long t = System.currentTimeMillis();
        for (int i = 0; i < n; i++) {
            Event e = all.get(i);
            agendaShown.add(e);
            float k = Fx.easeOut(clamp(grow * 1.7f - i * 0.2f)), y = T + agendaRow * (i + 0.5f), z = Math.min(agendaRow * 0.36f, 16 * dp);
            float x = L + (1f - k) * 24 * dp;
            line(c, L + 2 * dp, y - agendaRow * 0.32f * k, L + 2 * dp, y + agendaRow * 0.32f * k, 4 * dp, e.color);
            boolean live = !e.allDay && e.begin <= t;
            if (live) spark(c, L + 2 * dp, y + agendaRow * 0.3f * (float) Math.sin(anim * 2), 2 * dp, e.color);
            text(c, e.title, x + 13 * dp, y - z * 0.12f, z, ink, -1, BOLD, W - 13 * dp);
            text(c, when(e, t), x + 13 * dp, y + z * 1.02f, z * 0.8f, live ? accent : soft, -1, MEDIUM, W - 13 * dp);
        }
    }

    private String when(Event e, long t) {
        Calendar d = Calendar.getInstance(), n = Calendar.getInstance();
        d.setTimeInMillis(Math.max(e.begin, e.allDay ? t : e.begin));
        n.setTimeInMillis(t);
        if (!e.allDay && e.begin <= t) return "En ce moment, jusqu'à " + hour(e.end);
        long gap = dayOf(d.get(Calendar.YEAR), d.get(Calendar.MONTH), d.get(Calendar.DAY_OF_MONTH))
                - dayOf(n.get(Calendar.YEAR), n.get(Calendar.MONTH), n.get(Calendar.DAY_OF_MONTH));
        String day = gap == 0 ? "Aujourd'hui" : gap == 1 ? "Demain" : cap(name(d, gap < 7 ? "EEEE" : "EEE d MMM"));
        if (e.allDay) return day + ", toute la journée";
        long left = (e.begin - t) / 60000;
        return day + " à " + hour(e.begin) + (left < 60 ? " · dans " + Math.max(1, left) + " min" : "");
    }

    private static String hour(long ms) {
        Calendar d = Calendar.getInstance();
        d.setTimeInMillis(ms);
        return d.get(Calendar.HOUR_OF_DAY) + ":" + two(d.get(Calendar.MINUTE));
    }

    private void agendaTap(Activity a, float y) {
        if (!mayReadAgenda(a)) {
            permission(a, Manifest.permission.READ_CALENDAR);
            return;
        }
        int i = (int) Math.floor((y - T) / agendaRow);
        if (i < 0 || i >= agendaShown.size()) {
            calendar(a);
            return;
        }
        Event e = agendaShown.get(i);
        Minis.open(a, new Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end));
    }

    // ------------------------------------------------------------ prochain réveil

    private void alarm(Canvas c) {
        long at = 0;
        if (demo) {
            Calendar d = (Calendar) cal.clone();
            d.add(Calendar.DAY_OF_YEAR, 1);
            d.set(Calendar.HOUR_OF_DAY, 7);
            d.set(Calendar.MINUTE, 15);
            at = d.getTimeInMillis();
        } else {
            AlarmManager am = getContext().getSystemService(AlarmManager.class);
            AlarmManager.AlarmClockInfo i = am == null ? null : am.getNextAlarmClock();
            if (i != null) at = i.getTriggerTime();
        }
        boolean wide = W > H * 1.6f;
        float h = wide ? s * 0.62f : s * 0.36f, x = wide ? L + h * 0.62f : cx, y = wide ? cy : T + h * 0.55f;
        bell(c, x, y, h, at == 0 ? soft : accent, at != 0);
        float tx = wide ? x + h * 0.62f + 14 * dp : cx, room = wide ? R - tx : W;
        int al = wide ? -1 : 0;
        float z = Math.min(s * (wide ? 0.2f : 0.11f), 15 * dp);
        if (at == 0) {
            text(c, "Aucun réveil", tx, wide ? cy - z * 0.2f : cy + s * 0.18f, z * 1.25f, ink, al, BOLD, room);
            text(c, "Touche pour en régler", tx, wide ? cy + z * 1.2f : cy + s * 0.34f, z * 0.9f, soft, al, MEDIUM, room);
            return;
        }
        Calendar d = Calendar.getInstance();
        d.setTimeInMillis(at);
        long left = Math.max(0, at - System.currentTimeMillis());
        big(c, hour(at), tx, wide ? cy - s * 0.14f : cy + s * 0.12f, s * (wide ? 0.46f : 0.3f), al, room);
        text(c, left > 86400000L ? cap(name(d, "EEEE d MMMM")) : "dans " + span(left), tx, wide ? cy + s * 0.34f : cy + s * 0.41f, z, soft, al, MEDIUM, room);
    }

    private void bell(Canvas c, float x, float y, float h, int col, boolean rings) {
        float swing = rings ? (float) (Math.sin(anim * 9) * 11 * Math.max(0, Math.sin(anim * 1.3))) : 0;
        c.save();
        c.rotate(swing, x, y - h * 0.45f);
        path.reset();
        path.moveTo(x - h * 0.42f, y + h * 0.26f);
        path.cubicTo(x - h * 0.24f, y + h * 0.08f, x - h * 0.34f, y - h * 0.4f, x, y - h * 0.4f);
        path.cubicTo(x + h * 0.34f, y - h * 0.4f, x + h * 0.24f, y + h * 0.08f, x + h * 0.42f, y + h * 0.26f);
        path.close();
        p.setShader(new LinearGradient(x, y - h * 0.4f, x, y + h * 0.3f, Tools.blend(col, Color.WHITE, 0.45f), col, Shader.TileMode.CLAMP));
        fill(Color.WHITE);
        p.setAlpha(Color.alpha(col));
        c.drawPath(path, p);
        p.setShader(null);
        line(c, x - h * 0.4f, y + h * 0.27f, x + h * 0.4f, y + h * 0.27f, h * 0.07f, col);
        dot(c, x, y - h * 0.43f, h * 0.06f, col);
        dot(c, x + swing * h * 0.006f, y + h * 0.4f, h * 0.085f, col);
        c.restore();
    }

    // ------------------------------------------------------------ jours fériés (France)

    /** Dimanche de Pâques, en jours depuis 1970. */
    static long easter(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451, n = h + l - 7 * m + 114;
        return dayOf(y, n / 31 - 1, n % 31 + 1);
    }

    /** Les prochains jours fériés {jour, nom}, aujourd'hui compris. */
    static List<Object[]> nextHolidays(long from, int max) {
        List<Object[]> out = new ArrayList<>();
        int y = date(from).get(Calendar.YEAR);
        for (int k = y; k <= y + 1; k++) {
            long e = easter(k);
            Object[][] all = {{dayOf(k, 0, 1), "Jour de l'An"}, {e + 1, "Lundi de Pâques"}, {dayOf(k, 4, 1), "Fête du Travail"},
                    {dayOf(k, 4, 8), "Victoire 1945"}, {e + 39, "Ascension"}, {e + 50, "Lundi de Pentecôte"},
                    {dayOf(k, 6, 14), "Fête nationale"}, {dayOf(k, 7, 15), "Assomption"}, {dayOf(k, 10, 1), "Toussaint"},
                    {dayOf(k, 10, 11), "Armistice 1918"}, {dayOf(k, 11, 25), "Noël"}};
            for (Object[] o : all) if ((Long) o[0] >= from) out.add(o);
        }
        out.sort((a, b) -> Long.compare((Long) a[0], (Long) b[0]));
        return out.subList(0, Math.min(max, out.size()));
    }

    /** « 1 janvier » s'écrit 1er janvier. */
    private static String first(String t) {
        return cap(t.replace(" 1 ", " 1er "));
    }

    private void holidays(Canvas c) {
        long t = today();
        List<Object[]> next = nextHolidays(t, 4);
        long day = (Long) next.get(0)[0], left = day - t;
        boolean wide = W > H * 1.3f;
        float q = wide ? Math.min(H, W * 0.42f) : s * 0.72f, x = wide ? L + q / 2f : cx, y = wide ? cy : T + q / 2f;
        float rad = q / 2f - 5 * dp;
        ring(c, x, y, rad, Math.max(3.5f * dp, q * 0.05f), (1f - Math.min(90, left) / 90f) * Fx.easeOut(grow), accent);
        big(c, left == 0 ? "Férié" : String.valueOf(left), x, y - (left == 0 ? 0 : q * 0.05f), q * (left == 0 ? 0.24f : 0.36f), 0, rad * 1.5f);
        if (left > 0) text(c, left == 1 ? "jour" : "jours", x, y + q * 0.24f, q * 0.11f, soft, 0, MEDIUM, rad * 1.3f);
        if (!wide) {
            text(c, (String) next.get(0)[1], cx, B - s * 0.1f, s * 0.1f, ink, 0, BOLD, W);
            text(c, first(name(date(day), "EEEE d MMMM")), cx, B + s * 0.02f, s * 0.082f, soft, 0, MEDIUM, W);
            return;
        }
        float tx = x + q / 2f + 12 * dp, room = R - tx;
        int rows = Math.max(1, Math.min(3, (int) (H / (34 * dp))));
        float row = Math.min(H / rows, 46 * dp), top = cy - row * rows / 2f;
        for (int i = 0; i < rows; i++) {
            float yy = top + row * (i + 0.5f), z = Math.min(row * 0.36f, 14 * dp), k = (1f - Fx.easeOut(clamp(grow * 1.6f - i * 0.2f))) * 20 * dp;
            text(c, (String) next.get(i)[1], tx + k, yy - z * 0.1f, z, i == 0 ? ink : Tools.withAlpha(ink, 0xB0), -1, i == 0 ? BOLD : MEDIUM, room);
            text(c, first(name(date((Long) next.get(i)[0]), "EEE d MMMM")), tx + k, yy + z * 0.98f, z * 0.8f, i == 0 ? accent : soft, -1, MEDIUM, room);
        }
    }

    // ------------------------------------------------------------ pas

    /**
     * Le podomètre du téléphone donne un total depuis son démarrage : on en déduit les pas du jour.
     * L'écoute reste ouverte (elle ne coûte presque rien) pour que le compteur ne s'arrête pas.
     */
    static final class Steps implements SensorEventListener {
        private static Steps me;
        static boolean missing;
        private final Store st;
        private long last, day;
        int count;
        private long savedAt;

        private Steps(Store st) {
            this.st = st;
            String[] v = String.valueOf(st.text("miniSteps")).split(",");
            try {
                day = Long.parseLong(v[0]);
                last = Long.parseLong(v[1]);
                count = Integer.parseInt(v[2]);
            } catch (RuntimeException e) {
                last = -1;
            }
        }

        static boolean allowed(Context c) {
            return Build.VERSION.SDK_INT < 29 || c.checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED;
        }

        static void listen(Context c) {
            if (!allowed(c)) return;
            SensorManager sm = c.getApplicationContext().getSystemService(SensorManager.class);
            if (sm == null) return;
            if (me != null) {
                sm.flush(me); // les pas gardés par le capteur arrivent tout de suite
                return;
            }
            Sensor q = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            missing = q == null;
            if (q == null) return;
            Steps n = new Steps(Store.get(c));
            if (sm.registerListener(n, q, SensorManager.SENSOR_DELAY_NORMAL, 60_000_000)) me = n;
        }

        static int count(Store st) {
            Steps s = me != null ? me : new Steps(st);
            return s.day == MiniMore.today() ? s.count : 0;
        }

        /** Nouveau total du capteur. */
        void total(long v, long today, long at) {
            long more = last < 0 ? 0 : v >= last ? v - last : v; // plus petit : le téléphone a redémarré
            if (day != today) {
                if (last >= 0 && today - day > 1) more = 0; // plusieurs jours sans mesure : on repart de zéro
                count = 0;
                day = today;
            }
            count += (int) more;
            last = v;
            if (more == 0 && savedAt > 0) return;
            if (savedAt == 0 || at - savedAt > 30_000) { // perdu entre-temps, l'écart se rattrape tout seul
                savedAt = Math.max(1, at);
                st.setText("miniSteps", day + "," + last + "," + count);
            }
        }

        static Steps fresh(Store st) {
            return new Steps(st);
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            total((long) e.values[0], MiniMore.today(), SystemClock.elapsedRealtime());
            if (!Sheet.typing) wakeAll("steps");
        }

        @Override
        public void onAccuracyChanged(Sensor s, int a) {
        }
    }

    private void steps(Canvas c) {
        if (!demo && !Steps.allowed(getContext())) {
            ask(c, "Pas du jour", "Touche pour autoriser");
            return;
        }
        if (!demo && Steps.missing) {
            ask(c, "Pas du jour", "Ce téléphone n'a pas de podomètre");
            return;
        }
        int n = demo ? 6240 : Steps.count(st), goal = goal(8000);
        boolean wide = W > H * 1.6f, won = n >= goal;
        int col = won ? GREEN : accent;
        float rad = s / 2f - 6 * dp, x = wide ? L + s / 2f : cx;
        ring(c, x, cy, rad, Math.max(4 * dp, s * 0.06f), n / (float) goal * Fx.easeOut(grow), col);
        for (int i = 0; i < 6; i++) { // des empreintes marchent dans l'anneau
            double a = Math.toRadians(anim * 26 + i * 60);
            float k = rad * (0.8f + (i % 2 == 0 ? 0.045f : -0.045f)), fx = x + (float) Math.cos(a) * k, fy = cy + (float) Math.sin(a) * k;
            c.save();
            c.rotate((float) Math.toDegrees(a) + 180, fx, fy);
            float q = s * 0.017f;
            fill(Tools.withAlpha(col, 50 + 25 * i));
            c.drawOval(fx - q, fy - q * 1.9f, fx + q, fy + q * 0.9f, p);
            c.drawCircle(fx, fy + q * 2f, q * 0.72f, p);
            c.restore();
        }
        String t = String.format(java.util.Locale.FRENCH, "%,d", Math.round(n * Fx.easeOut(grow))).replace('\u202F', ' ').replace('\u00A0', ' ');
        String sub = won ? "Objectif atteint !" : "sur " + goal;
        if (wide) {
            text(c, Math.round(n * 100f / goal) + " %", x, cy + s * 0.055f, s * 0.17f, col, 0, BOLD, rad * 1.1f);
            float tx = x + s / 2f + 14 * dp;
            big(c, t, tx, cy - s * 0.12f, s * 0.36f, -1, R - tx);
            text(c, "pas " + (won ? "· objectif atteint !" : sub), tx, cy + s * 0.27f, Math.min(s * 0.14f, 15 * dp), soft, -1, MEDIUM, R - tx);
        } else {
            big(c, t, cx, cy - s * 0.04f, s * 0.25f, 0, s * 0.6f);
            text(c, won ? "pas, bravo !" : "pas " + sub, cx, cy + s * 0.16f, s * 0.082f, won ? col : soft, 0, MEDIUM, s * 0.52f);
        }
    }

    // ------------------------------------------------------------ verres d'eau

    private int glasses() {
        return demo ? 5 : num("day") == today() ? (int) num("n") : 0;
    }

    private void water(Canvas c) {
        int n = glasses(), goal = goal(8), blue = st.num(key + ":col", 0) == 0 ? 0xFF4FC3FF : accent;
        float before = Math.max(0, n - 1) / (float) goal, to = n / (float) goal, t = Fx.easeOut(since(tapAt, 700));
        float part = Math.min(1f, before + (to - before) * t) * Fx.easeOut(grow);
        float y = liquid(c, part, blue);
        c.save();
        c.clipPath(clip);
        for (int i = 0; i < 6 && part > 0.05f; i++) {
            float k = (anim * (0.16f + i % 3 * 0.05f) + i * 0.29f) % 1f;
            dot(c, box.left + box.width() * ((i * 0.41f + 0.15f) % 1f), box.bottom - (box.bottom - y) * k, (1.2f + i % 3) * dp, Tools.withAlpha(Color.WHITE, (int) (110 * (1f - k))));
        }
        c.restore();
        float drop = since(tapAt, 420);
        if (drop < 1f && n > 0) drop(c, cx, box.top + (y - box.top) * drop * drop, s * 0.05f, blue); // la goutte tombe
        big(c, String.valueOf(n), cx, cy - s * 0.1f, s * 0.42f, 0, W);
        text(c, n >= goal ? "Objectif atteint !" : "sur " + goal + " verres", cx, cy + s * 0.22f, Math.min(s * 0.115f, 16 * dp), ink, 0, MEDIUM, W);
        for (int i = 0; i < Math.min(goal, 12); i++) {
            float w = Math.min(W / Math.min(goal, 12), s * 0.11f);
            drop(c, cx + (i - (Math.min(goal, 12) - 1) / 2f) * w, B - s * 0.05f, w * 0.27f, i < n ? Color.WHITE : 0x40FFFFFF);
        }
    }

    private void drop(Canvas c, float x, float y, float h, int col) {
        path.reset();
        path.moveTo(x, y - h * 1.5f);
        path.cubicTo(x + h * 0.4f, y - h * 0.6f, x + h, y - h * 0.2f, x + h, y + h * 0.35f);
        path.cubicTo(x + h, y + h * 1.25f, x - h, y + h * 1.25f, x - h, y + h * 0.35f);
        path.cubicTo(x - h, y - h * 0.2f, x - h * 0.4f, y - h * 0.6f, x, y - h * 1.5f);
        path.close();
        fill(col);
        c.drawPath(path, p);
    }

    // ------------------------------------------------------------ habitude

    static Set<Long> days(Store st, String key) {
        Set<Long> out = new HashSet<>();
        String raw = st.text(key + ":days");
        if (raw != null) {
            for (String d : raw.split(",")) {
                try {
                    out.add(Long.parseLong(d));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return out;
    }

    static void flipDay(Store st, String key, long day) {
        Set<Long> all = days(st, key);
        if (!all.remove(day)) all.add(day);
        List<Long> keep = new ArrayList<>(all);
        java.util.Collections.sort(keep);
        if (keep.size() > 400) keep = keep.subList(keep.size() - 400, keep.size());
        st.setText(key + ":days", TextUtils.join(",", keep));
    }

    /** Jours d'affilée jusqu'à aujourd'hui (ou hier, si aujourd'hui n'est pas encore coché). */
    static int streak(Set<Long> all, long today) {
        long d = all.contains(today) ? today : today - 1;
        int n = 0;
        while (all.contains(d - n)) n++;
        return n;
    }

    private void habit(Canvas c) {
        long t = today();
        Set<Long> all = demo ? new HashSet<>() : days(st, key);
        if (demo) for (int i = 0; i < 26; i++) if (i % 9 != 7) all.add(t - i);
        String name = demo ? "Sport" : data("name");
        int run = streak(all, t);
        float z = Math.min(H * 0.17f, 16 * dp);
        String days = run + (run > 1 ? " jours" : " jour");
        float w = text(c, days, R, T + z * 0.85f, z * 0.9f, run > 0 ? accent : soft, 1, BOLD, W * 0.45f);
        if (run > 0) flame(c, R - w - z * 0.75f, T + z * 0.45f, z * 0.62f);
        text(c, name == null ? "Mon habitude" : name, L, T + z * 0.85f, z, ink, -1, BOLD, W - w - z * 2f);
        int back = (int) ((date(t).get(Calendar.DAY_OF_WEEK) + 5) % 7); // lundi = 0
        float top = T + z * 1.5f, room = B - top;
        int rows = Math.max(1, Math.min(6, Math.round(room / (W / 7f))));
        float cw = W / 7f, rh = Math.min(room / rows, cw * 1.15f), q = Math.min(cw, rh) * 0.4f;
        top += (room - rh * rows) / 2f;
        for (int row = 0; row < rows; row++) {
            for (int d = 0; d < 7; d++) {
                long day = t - back + d - (rows - 1 - row) * 7L;
                float x = L + cw * (d + 0.5f), y = top + rh * (row + 0.5f), in = clamp(grow * 2f - (d + row) * 0.09f);
                boolean done = all.contains(day);
                r.set(x - q * in, y - q * in, x + q * in, y + q * in);
                fill(done ? Tools.blend(accent, Color.WHITE, 0.06f * (d % 3)) : Tools.withAlpha(ink, day > t ? 0x0C : 0x20));
                c.drawRoundRect(r, q * 0.55f, q * 0.55f, p);
                if (day != t) continue;
                float pop = since(tapAt, 450);
                if (done && pop < 1f) dot(c, x, y, q * (1f + 1.6f * pop), Tools.withAlpha(accent, (int) (120 * (1f - pop))));
                r.inset(-2.5f * dp, -2.5f * dp);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.6f * dp);
                p.setColor(Tools.withAlpha(ink, 150 + (int) (90 * Math.sin(anim * 3))));
                c.drawRoundRect(r, q * 0.7f, q * 0.7f, p);
                if (done) {
                    line(c, x - q * 0.42f, y + q * 0.02f, x - q * 0.1f, y + q * 0.34f, 2 * dp, DARK);
                    line(c, x - q * 0.1f, y + q * 0.34f, x + q * 0.45f, y - q * 0.32f, 2 * dp, DARK);
                }
            }
        }
    }

    private void flame(Canvas c, float x, float y, float h) {
        for (int k = 0; k < 2; k++) {
            float q = k == 0 ? h : h * 0.55f, sway = (float) Math.sin(anim * 6 + k) * q * 0.14f, b = y + h * 0.8f;
            path.reset();
            path.moveTo(x + sway, b - q * 1.8f);
            path.cubicTo(x + q * 0.2f, b - q * 1.1f, x + q * 0.75f, b - q * 0.95f, x + q * 0.6f, b - q * 0.35f);
            path.cubicTo(x + q * 0.45f, b + q * 0.05f, x - q * 0.45f, b + q * 0.05f, x - q * 0.6f, b - q * 0.35f);
            path.cubicTo(x - q * 0.7f, b - q * 0.85f, x - q * 0.2f, b - q * 1.1f, x + sway, b - q * 1.8f);
            path.close();
            fill(k == 0 ? 0xFFFF7A45 : GOLD);
            c.drawPath(path, p);
        }
    }

    // ------------------------------------------------------------ respiration

    private long breathAt;
    private static final int IN = 4000, HOLD = 4000, OUT = 6000, ROUND = IN + HOLD + OUT, ROUNDS = 8;

    private boolean breathing() {
        return breathAt > 0 && SystemClock.uptimeMillis() - breathAt < (long) ROUND * ROUNDS;
    }

    private void breath(Canvas c) {
        boolean on = breathing();
        long t = on ? (now - breathAt) % ROUND : 0;
        float open;
        String word;
        int left;
        if (!on) {
            open = 0.8f + 0.06f * (float) Math.sin(anim * 1.2);
            word = "Respirer";
            left = 0;
        } else if (t < IN) {
            open = 0.35f + 0.65f * ease(t / (float) IN);
            word = "Inspire";
            left = (int) (IN - t);
        } else if (t < IN + HOLD) {
            open = 1f;
            word = "Garde";
            left = (int) (IN + HOLD - t);
        } else {
            open = 1f - 0.65f * ease((t - IN - HOLD) / (float) OUT);
            word = "Souffle";
            left = (int) (ROUND - t);
        }
        open *= Fx.easeOut(grow);
        float rad = s * 0.26f * open;
        for (int i = 0; i < 8; i++) { // huit pétales qui s'ouvrent
            double a = i * Math.PI / 4 + (st.speedFactor() == 0f ? 0 : anim * 0.18);
            fill(Tools.withAlpha(Tools.blend(accent, i % 2 == 0 ? 0xFF6FE3D6 : 0xFFC9A7FF, 0.45f), 0x48));
            c.drawCircle(cx + (float) Math.cos(a) * rad * 0.82f, cy + (float) Math.sin(a) * rad * 0.82f, rad * 0.98f, p);
        }
        if (on) {
            float part = (now - breathAt) / (float) (ROUND * ROUNDS);
            ring(c, cx, cy, s / 2f - 3 * dp, 2.4f * dp, part, accent);
        }
        text(c, word, cx, cy + (on ? s * 0.0f : s * 0.035f), s * 0.115f, Color.WHITE, 0, BOLD, W);
        if (on) text(c, String.valueOf((left + 999) / 1000), cx, cy + s * 0.14f, s * 0.12f, Color.WHITE, 0, MEDIUM, W);
        else text(c, "2 min", cx, cy + s * 0.13f, s * 0.075f, 0xC8FFFFFF, 0, MEDIUM, W);
    }

    private static float ease(float t) {
        return (float) (0.5 - 0.5 * Math.cos(Math.PI * clamp(t)));
    }

    // ------------------------------------------------------------ temps d'écran

    private static final class Used {
        String name;
        long ms;
    }

    private static List<Used> used;
    private static long usedAll, usedAt;

    /** Durée au premier plan de chaque appli depuis {@code from} : {type, paquet, heure} dans l'ordre. */
    static Map<String, Long> durations(List<Object[]> log, long from, long to) {
        Map<String, Long> out = new HashMap<>();
        String cur = null;
        long at = from;
        for (Object[] e : log) {
            int kind = (Integer) e[0];
            long t = (Long) e[2];
            boolean starts = kind == 1, stops = kind == 2 && e[1].equals(cur) || kind == 16;
            if ((starts || stops) && cur != null) out.merge(cur, Math.max(0, t - at), Long::sum);
            if (starts) {
                cur = (String) e[1];
                at = t;
            } else if (stops) {
                cur = null;
            }
        }
        if (cur != null) out.merge(cur, Math.max(0, to - at), Long::sum);
        return out;
    }

    private static void readScreen(Context c, boolean force) {
        long at = SystemClock.elapsedRealtime();
        if ((!force && usedAt > 0 && at - usedAt < 60_000) || !Recents.hasUsageAccess(c)) return;
        usedAt = at;
        Context app = c.getApplicationContext();
        List<AppRepository.AppEntry> apps = AppRepository.get(app).cached();
        READER.execute(() -> {
            Calendar d = Calendar.getInstance();
            long to = d.getTimeInMillis();
            d.set(Calendar.HOUR_OF_DAY, 0);
            d.set(Calendar.MINUTE, 0);
            d.set(Calendar.SECOND, 0);
            d.set(Calendar.MILLISECOND, 0);
            List<Object[]> log = new ArrayList<>();
            try {
                UsageStatsManager usm = app.getSystemService(UsageStatsManager.class);
                UsageEvents ev = usm == null ? null : usm.queryEvents(d.getTimeInMillis(), to);
                UsageEvents.Event e = new UsageEvents.Event();
                while (ev != null && ev.hasNextEvent()) {
                    ev.getNextEvent(e);
                    int k = e.getEventType();
                    if (k == 1 || k == 2 || k == 16) log.add(new Object[]{k, String.valueOf(e.getPackageName()), e.getTimeStamp()});
                }
            } catch (RuntimeException ignored) {
            }
            Map<String, Long> sum = durations(log, d.getTimeInMillis(), to);
            Map<String, String> names = new HashMap<>();
            for (AppRepository.AppEntry a : apps) names.putIfAbsent(a.component.getPackageName(), a.label);
            sum.remove(app.getPackageName()); // l'accueil n'est pas une appli
            List<Used> out = new ArrayList<>();
            long all = 0;
            for (Map.Entry<String, Long> m : sum.entrySet()) {
                String n = names.get(m.getKey());
                if (n == null) continue;
                Used u = new Used();
                u.name = n;
                u.ms = m.getValue();
                all += u.ms;
                out.add(u);
            }
            out.sort((x, y) -> Long.compare(y.ms, x.ms));
            long total = all;
            MAIN.post(() -> {
                used = out;
                usedAll = total;
                wakeAll("screen");
            });
        });
    }

    private void screen(Canvas c) {
        if (!demo && !Recents.hasUsageAccess(getContext())) {
            ask(c, "Temps d'écran", "Touche pour autoriser l'accès");
            return;
        }
        List<Used> list = used;
        long all = usedAll;
        if (demo) {
            list = new ArrayList<>();
            String[] n = {"YouTube", "Messages", "Chrome"};
            long[] m = {74, 41, 26};
            all = 168 * 60000L;
            for (int i = 0; i < 3; i++) {
                Used u = new Used();
                u.name = n[i];
                u.ms = m[i] * 60000L;
                list.add(u);
            }
        }
        if (list == null) {
            ask(c, "Temps d'écran", "Calcul en cours…");
            return;
        }
        float z = Math.min(H * 0.13f, 13 * dp), hs = Math.min(H * 0.34f, 34 * dp);
        float bw = big(c, all < 60000 ? "0 min" : span(all), L, T + hs * 0.45f, hs, -1, W);
        if (W - bw > 66 * dp) text(c, "Aujourd'hui", R, T + hs * 0.62f, z, soft, 1, MEDIUM, W - bw - 8 * dp);
        float top = T + hs * 1.12f;
        int rows = Math.min(list.size(), Math.max(0, (int) ((B - top) / (22 * dp))));
        rows = Math.min(rows, 5);
        if (list.isEmpty()) text(c, "Rien encore aujourd'hui", L, top + z * 1.4f, z, soft, -1, MEDIUM, W);
        float row = rows == 0 ? 0 : Math.min((B - top) / rows, 34 * dp);
        long max = list.isEmpty() ? 1 : Math.max(1, list.get(0).ms);
        for (int i = 0; i < rows; i++) {
            Used u = list.get(i);
            float y = top + row * i, q = Math.min(row * 0.46f, 13 * dp), k = Fx.easeOut(clamp(grow * 1.7f - i * 0.2f));
            int col = Tools.blend(accent, Store.GROUP_COLORS[i % Store.GROUP_COLORS.length], i == 0 ? 0 : 0.6f);
            float w = text(c, span(u.ms), R, y + q, q * 0.92f, col, 1, BOLD, W * 0.4f);
            text(c, u.name, L, y + q, q, ink, -1, MEDIUM, W - w - 8 * dp);
            bar(c, L + 2 * dp, R - 2 * dp, y + q + row * 0.24f, Math.min(4 * dp, row * 0.12f), u.ms / (float) max * k, col);
        }
    }

    // ------------------------------------------------------------ débit Internet

    private static final int SPAN = 40;
    private static final float[] DOWN = new float[SPAN], UP = new float[SPAN];
    private static long netAt, netIn, netOut;

    private static void sampleNet() {
        long at = SystemClock.elapsedRealtime();
        if (at - netAt < 950) return;
        long in = TrafficStats.getTotalRxBytes(), out = TrafficStats.getTotalTxBytes();
        float dt = (at - netAt) / 1000f;
        boolean good = netAt > 0 && dt < 5f && in >= netIn && out >= netOut;
        System.arraycopy(DOWN, 1, DOWN, 0, SPAN - 1);
        System.arraycopy(UP, 1, UP, 0, SPAN - 1);
        DOWN[SPAN - 1] = good ? (in - netIn) / dt : 0;
        UP[SPAN - 1] = good ? (out - netOut) / dt : 0;
        netAt = at;
        netIn = in;
        netOut = out;
    }

    static String speed(float b) {
        if (b < 1000) return Math.round(b) + " o/s";
        if (b < 1_000_000) return Math.round(b / 1000) + " ko/s";
        return String.format(java.util.Locale.FRENCH, "%.1f Mo/s", b / 1_000_000);
    }

    private void net(Canvas c) {
        float[] dn = DOWN, up = UP;
        if (demo) {
            dn = new float[SPAN];
            up = new float[SPAN];
            for (int i = 0; i < SPAN; i++) {
                dn[i] = 2_400_000f * (0.58f + 0.3f * (float) Math.sin(i * 0.45) + 0.12f * (float) Math.sin(i * 1.3));
                up[i] = 500_000f * (0.6f + 0.4f * (float) Math.sin(i * 0.6 + 1));
            }
        } else {
            sampleNet();
        }
        int second = Tools.blend(accent, PINK, 0.7f);
        float max = 20_000;
        for (int i = 0; i < SPAN; i++) max = Math.max(max, Math.max(dn[i], up[i]));
        float z = Math.min(H * 0.17f, 17 * dp), top = T + z * 1.7f;
        c.save();
        c.clipPath(clip);
        curve(c, up, max, top, second);
        curve(c, dn, max, top, accent);
        c.restore();
        arrow(c, L + z * 0.35f, T + z * 0.5f, z * 0.42f, 1, accent);
        text(c, speed(dn[SPAN - 1]), L + z, T + z * 0.86f, z, ink, -1, BOLD, W / 2f - z);
        float w = text(c, speed(up[SPAN - 1]), R, T + z * 0.86f, z * 0.88f, soft, 1, BOLD, W / 2f - z);
        arrow(c, R - w - z * 0.6f, T + z * 0.5f, z * 0.36f, -1, second);
    }

    private void arrow(Canvas c, float x, float y, float h, int down, int col) {
        line(c, x, y - h, x, y + h, h * 0.36f, col);
        line(c, x, y + h * down, x - h * 0.65f, y + h * 0.35f * down, h * 0.36f, col);
        line(c, x, y + h * down, x + h * 0.65f, y + h * 0.35f * down, h * 0.36f, col);
    }

    private void curve(Canvas c, float[] v, float max, float top, int col) {
        float step = box.width() / (SPAN - 1), low = B - 2 * dp, h = (low - top) * Fx.easeOut(grow);
        path.reset();
        float py = low - h * (float) Math.sqrt(v[0] / max);
        path.moveTo(box.left, py);
        for (int i = 1; i < SPAN; i++) {
            float x = box.left + step * i, y = low - h * (float) Math.sqrt(v[i] / max); // racine : les petits débits se voient aussi
            path.cubicTo(x - step / 2f, py, x - step / 2f, y, x, y);
            py = y;
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5 * dp);
        p.setColor(Tools.withAlpha(col, 0x30));
        c.drawPath(path, p);
        p.setStrokeWidth(1.8f * dp);
        p.setColor(col);
        c.drawPath(path, p);
        path.lineTo(box.right, box.bottom);
        path.lineTo(box.left, box.bottom);
        path.close();
        fill(Color.WHITE);
        p.setShader(new LinearGradient(0, top, 0, box.bottom, Tools.withAlpha(col, 0x66), Tools.withAlpha(col, 0x04), Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
        spark(c, box.right - 2 * dp, py, 2.2f * dp, col);
    }

    // ------------------------------------------------------------ photo

    private Bitmap picture;
    private long pictureStamp;
    private final Matrix fit = new Matrix();
    private final Paint soften = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);

    static File photoFile(Context c, String key) {
        return new File(c.getFilesDir(), "widget_" + key.replaceAll("[^a-z0-9]", "_") + ".jpg");
    }

    private void readPhoto() {
        File f = photoFile(getContext(), key);
        long stamp = f.lastModified();
        if (stamp == pictureStamp) return;
        pictureStamp = stamp;
        READER.execute(() -> {
            Bitmap b = stamp == 0 ? null : BitmapFactory.decodeFile(f.getPath());
            post(() -> {
                picture = b;
                wokeAt = SystemClock.uptimeMillis();
                invalidate();
            });
        });
    }

    private void photo(Canvas c) {
        if (demo) {
            landscape(c);
            return;
        }
        if (picture == null) {
            ask(c, "Photo", "Touche pour en choisir une");
            return;
        }
        // Lent zoom arrière tant que le widget est éveillé.
        float t = st.speedFactor() == 0f ? 1f : clamp((now - wokeAt) / (float) AWAKE), zoom = 1.14f - 0.14f * Fx.easeOut(t);
        float bw = picture.getWidth(), bh = picture.getHeight(), k = Math.max(box.width() / bw, box.height() / bh) * zoom;
        fit.setScale(k, k);
        fit.postTranslate(box.centerX() - bw * k / 2f, box.centerY() - bh * k / 2f);
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(fit);
        soften.setShader(sh);
        c.drawPath(clip, soften);
        frame(c);
    }

    /** Reflet qui traverse la photo à l'arrivée, puis le liseré. */
    private void frame(Canvas c) {
        if (grow < 1f) {
            float x = box.left + box.width() * (grow * 1.8f - 0.4f), w = box.width() * 0.3f;
            p.setShader(new LinearGradient(x - w, box.top, x + w, box.top + w, new int[]{0, 0x66FFFFFF, 0}, null, Shader.TileMode.CLAMP));
            fill(Color.WHITE);
            c.drawPath(clip, p);
            p.setShader(null);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.4f * dp);
        p.setColor(0x66FFFFFF);
        c.drawPath(clip, p);
    }

    private void landscape(Canvas c) {
        c.save();
        c.clipPath(clip);
        p.setShader(new LinearGradient(0, box.top, 0, box.bottom, new int[]{0xFF3B2F6B, 0xFFE0708A, 0xFFFFC07A}, null, Shader.TileMode.CLAMP));
        fill(Color.WHITE);
        c.drawRect(box, p);
        p.setShader(null);
        dot(c, box.centerX() + box.width() * 0.16f, box.top + box.height() * 0.52f, s * 0.15f, 0xFFFFE9B0);
        int[] col = {0xFF7A4A7D, 0xFF4A3566, 0xFF231E40};
        for (int k = 0; k < 3; k++) {
            path.reset();
            path.moveTo(box.left, box.bottom);
            for (int i = 0; i <= 30; i++) {
                float x = i / 30f, y = 0.58f + k * 0.13f - 0.09f * (float) Math.abs(Math.sin(x * (5 - k) + k * 1.7)) - 0.02f * (float) Math.sin(x * 23 + k);
                path.lineTo(box.left + box.width() * x, box.top + box.height() * y);
            }
            path.lineTo(box.right, box.bottom);
            path.close();
            fill(col[k]);
            c.drawPath(path, p);
        }
        c.restore();
        frame(c);
    }

    // ------------------------------------------------------------ système solaire

    /** Nom, longitude moyenne au 1er janvier 2000 à midi (°), degrés par jour, taille, couleur, tour complet. */
    private static final Object[][] PLANETS = {
            {"Mercure", 252.25, 4.092334, 0.55f, 0xFFB9AFA5, "88 jours"}, {"Vénus", 181.98, 1.602131, 0.8f, 0xFFF3D9A0, "225 jours"},
            {"Terre", 100.46, 0.985609, 0.85f, 0xFF6FB6FF, "1 an"}, {"Mars", 355.45, 0.524033, 0.65f, 0xFFFF7F5C, "687 jours"},
            {"Jupiter", 34.40, 0.083086, 1.5f, 0xFFE8B98A, "12 ans"}, {"Saturne", 49.94, 0.033444, 1.25f, 0xFFF0D79A, "29 ans"},
            {"Uranus", 313.23, 0.011728, 1f, 0xFF9BE8E6, "84 ans"}, {"Neptune", 304.88, 0.005981, 1f, 0xFF7C96FF, "165 ans"}};
    private final float[] planetX = new float[8], planetY = new float[8];
    private int planet = -1;

    /** Direction de la planète autour du Soleil, en degrés. */
    static double longitude(int i, long ms) {
        double d = ms / 86400000.0 - 10957.5;
        return ((((Double) PLANETS[i][1]) + ((Double) PLANETS[i][2]) * d) % 360 + 360) % 360;
    }

    private void planets(Canvas c) {
        boolean wide = W > H * 1.35f;
        float rad = s / 2f - 3 * dp, x = wide ? L + s / 2f : cx, open = Fx.easeOut(grow), unit = s * 0.022f;
        if (planet >= 0 && !wide) {
            rad -= s * 0.05f;
        }
        float y = planet >= 0 && !wide ? cy - s * 0.05f : cy;
        for (int i = 0; i < 24; i++) { // étoiles
            float a = i * 2.4f, k = s * 0.5f * (0.3f + 0.7f * ((i * 0.618f) % 1f));
            dot(c, x + (float) Math.cos(a) * k, y + (float) Math.sin(a) * k, 0.7f * dp, Tools.withAlpha(Color.WHITE, 40 + (int) (50 * Math.abs(Math.sin(anim + i)))));
        }
        dot(c, x, y, rad * (0.13f + 0.008f * (float) Math.sin(anim * 2)), 0x40FFC24D);
        dot(c, x, y, rad * 0.085f, 0xFFFFC24D);
        for (int i = 0; i < 8; i++) {
            float q = rad * (0.2f + 0.8f * i / 7f) * open;
            // À l'arrivée elles tournent jusqu'à leur vraie place ; sens inverse des aiguilles, vu du nord.
            double turn = (1f - open) * (260 - 22 * i), a = -Math.toRadians(longitude(i, cal.getTimeInMillis()) - turn);
            int col = (Integer) PLANETS[i][4];
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(0.8f * dp);
            p.setColor(Tools.withAlpha(ink, i == planet ? 0x70 : 0x1C));
            c.drawCircle(x, y, q, p);
            r.set(x - q, y - q, x + q, y + q);
            for (int k = 0; k < 5; k++) { // la traînée
                p.setStrokeWidth(Math.max(1f, unit * (Float) PLANETS[i][3] * (0.9f - k * 0.15f)));
                p.setColor(Tools.withAlpha(col, 110 - k * 21));
                c.drawArc(r, (float) Math.toDegrees(a) + k * 9, 9.5f, false, p);
            }
            float px = planetX[i] = x + (float) Math.cos(a) * q, py = planetY[i] = y + (float) Math.sin(a) * q, z = unit * (Float) PLANETS[i][3] * (i == planet ? 1.5f : 1f);
            dot(c, px, py, z * 1.9f, Tools.withAlpha(col, 0x38));
            if (i == 5) {
                c.save();
                c.rotate(-20, px, py);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, z * 0.3f));
                p.setColor(0xFFD9C08A);
                c.drawOval(px - z * 1.8f, py - z * 0.6f, px + z * 1.8f, py + z * 0.6f, p);
                c.restore();
            }
            dot(c, px, py, z, col);
        }
        int show = planet < 0 ? 2 : planet;
        if (wide) {
            float tx = x + s / 2f + 14 * dp, room = R - tx, z = Math.min(H * 0.14f, 20 * dp);
            text(c, (String) PLANETS[show][0], tx, cy - z * 0.2f, z, (Integer) PLANETS[show][4], -1, BOLD, room);
            text(c, "Un tour en " + PLANETS[show][5], tx, cy + z * 0.95f, z * 0.68f, soft, -1, MEDIUM, room);
        } else if (planet >= 0) {
            text(c, PLANETS[show][0] + " · un tour en " + PLANETS[show][5], cx, B + 1 * dp, Math.min(s * 0.07f, 13 * dp), (Integer) PLANETS[show][4], 0, MEDIUM, W);
        }
    }

    private void planetTap(float x, float y) {
        int best = -1;
        double near = Math.max(22 * dp, s * 0.1f);
        for (int i = 0; i < 8; i++) {
            double d = Math.hypot(x - planetX[i], y - planetY[i]);
            if (d < near) {
                near = d;
                best = i;
            }
        }
        if (best < 0) wokeAt = tapAt;
        planet = best == planet ? -1 : best;
    }

    // ------------------------------------------------------------ proverbe du jour

    private static final String[] PROVERBS = {
            "Petit à petit, l'oiseau fait son nid.", "Après la pluie, le beau temps.", "Qui ne tente rien n'a rien.",
            "C'est en forgeant qu'on devient forgeron.", "Mieux vaut tard que jamais.", "Rien ne sert de courir, il faut partir à point.",
            "L'union fait la force.", "Les petits ruisseaux font les grandes rivières.", "Chaque chose en son temps.",
            "Vouloir, c'est pouvoir.", "La nuit porte conseil.", "Aide-toi, le ciel t'aidera.", "À cœur vaillant, rien d'impossible.",
            "Il n'y a pas de fumée sans feu.", "Qui vivra verra.", "Paris ne s'est pas fait en un jour.", "L'habit ne fait pas le moine.",
            "Tout vient à point à qui sait attendre.", "Pierre qui roule n'amasse pas mousse.", "Un tiens vaut mieux que deux tu l'auras.",
            "Qui sème le vent récolte la tempête.", "Les bons comptes font les bons amis.", "Il faut battre le fer tant qu'il est chaud.",
            "La fortune sourit aux audacieux.", "Loin des yeux, loin du cœur.", "Plus on est de fous, plus on rit.",
            "À chaque jour suffit sa peine.", "Patience et longueur de temps font plus que force ni que rage.",
            "L'appétit vient en mangeant.", "Mieux vaut prévenir que guérir.", "Tout est bien qui finit bien.",
            "Une hirondelle ne fait pas le printemps.", "Quand on veut, on peut.", "On a souvent besoin d'un plus petit que soi.",
            "Le mieux est l'ennemi du bien.", "Qui va lentement va sûrement.", "L'avenir appartient à ceux qui se lèvent tôt.",
            "À vaincre sans péril, on triomphe sans gloire.", "Il n'est jamais trop tard pour bien faire.", "Contre mauvaise fortune, bon cœur."};
    private long turnedAt;

    private void proverb(Canvas c) {
        int n = PROVERBS.length;
        String t = PROVERBS[(int) (((today() * 7 + num("skip")) % n + n) % n)];
        float k = Fx.easeOut(turnedAt > 0 ? since(turnedAt, 420) : clamp(grow * 1.3f - 0.2f)), q = Math.min(H * 0.34f, 34 * dp);
        text(c, "«", L, T + q * 0.72f, q * 1.3f, Tools.withAlpha(accent, 0x90), -1, BOLD, W);
        text(c, "»", R, B - q * 0.02f, q * 1.3f, Tools.withAlpha(accent, 0x90), 1, BOLD, W);
        float w = W - q * 1.7f, size = Math.min(24 * dp, H * 0.4f);
        StaticLayout sl;
        tp.setTypeface(MEDIUM);
        tp.setTextAlign(Paint.Align.LEFT);
        while (true) {
            tp.setTextSize(size);
            sl = StaticLayout.Builder.obtain(t, 0, t.length(), tp, Math.max(1, (int) w)).setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(size * 0.12f, 1f).build();
            if (sl.getHeight() <= H || size < 9 * dp) break;
            size *= 0.92f;
        }
        tp.setColor(Tools.withAlpha(ink, (int) (255 * k)));
        c.save();
        c.translate(cx - w / 2f, cy - sl.getHeight() / 2f + (1f - k) * 14 * dp);
        sl.draw(c);
        c.restore();
    }

    // ------------------------------------------------------------ compagnon

    private int pats;

    private void pet(Canvas c) {
        readBattery();
        int h = cal.get(Calendar.HOUR_OF_DAY);
        float hop = since(tapAt, 650);
        boolean touched = pats > 0 && now - tapAt < 2600, night = !demo && (h >= 23 || h < 7), sleeps = night && !touched;
        boolean tired = !demo && level <= 15 && !charging;
        String[] joy = {"Hihi !", "Encore !", "Coucou !", "Ça chatouille", "On joue ?"};
        String say = touched ? joy[pats % joy.length] : sleeps ? "Il dort…" : tired ? "J'ai faim de courant" : !demo && charging ? "Miam, du courant" : h < 11 ? "Bonne journée !" : h < 18 ? "Tout va bien" : "Bonne soirée !";
        float size = s * 0.29f, jump = hop < 1f ? (float) Math.sin(Math.PI * hop) : 0f;
        float squash = 1f + 0.035f * (float) Math.sin(anim * (sleeps ? 1.4 : 2.6)) - (hop < 1f ? 0.16f * (float) Math.cos(Math.PI * 2 * hop) * (1f - hop) : 0f);
        float open = Fx.easeOut(grow), gy = cy + s * 0.27f, y = gy - size * squash * 0.92f - jump * s * 0.2f, x = cx + (sleeps ? 0 : (float) Math.sin(anim * 0.8) * s * 0.02f);
        int body = tired ? Tools.blend(accent, 0xFF8A8F9C, 0.6f) : accent, dark = 0xFF1B1D26;
        fill(Tools.withAlpha(Color.BLACK, (int) (90 * (1f - jump * 0.6f))));
        c.drawOval(cx - size * (1f - jump * 0.3f), gy - size * 0.1f, cx + size * (1f - jump * 0.3f), gy + size * 0.12f, p);
        c.save();
        c.scale(open, open, cx, gy);
        for (int i = -1; i < 2; i += 2) { // pieds et antennes
            fill(Tools.blend(body, dark, 0.35f));
            c.drawOval(x + i * size * 0.42f - size * 0.24f, y + size * squash * 0.76f, x + i * size * 0.42f + size * 0.24f, y + size * squash * 0.98f, p);
            float ax = x + i * size * 0.55f + (float) Math.sin(anim * 3 + i) * size * 0.06f, ay = y - size * squash * (sleeps || tired ? 1.02f : 1.32f);
            line(c, x + i * size * 0.3f, y - size * squash * 0.8f, ax, ay, size * 0.07f, Tools.blend(body, dark, 0.25f));
            spark(c, ax, ay, size * 0.075f, body);
        }
        r.set(x - size / squash, y - size * squash, x + size / squash, y + size * squash * 0.9f);
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, Tools.blend(body, Color.WHITE, 0.4f), Tools.blend(body, dark, 0.22f), Shader.TileMode.CLAMP));
        fill(Color.WHITE);
        c.drawRoundRect(r, size * 0.92f, size * 0.86f, p);
        p.setShader(null);
        fill(0x40FFFFFF); // reflet
        c.drawOval(x - size * 0.62f, y - size * 0.76f, x - size * 0.12f, y - size * 0.5f, p);
        float blink = (anim + 1.2f) % 3.4f < 0.13f ? 0.12f : 1f, look = (float) Math.sin(anim * 0.7) * size * 0.05f;
        for (int i = -1; i < 2; i += 2) {
            float ex = x + i * size * 0.38f, ey = y - size * 0.1f, e = size * 0.2f;
            if (sleeps || (touched && hop >= 0.15f)) { // yeux fermés : vers le bas s'il dort, en sourire s'il rit
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(size * 0.075f);
                p.setColor(dark);
                r.set(ex - e * 0.8f, ey - e * 0.6f, ex + e * 0.8f, ey + e * 0.6f);
                c.drawArc(r, sleeps ? 20 : 200, 140, false, p);
            } else {
                fill(dark);
                float lid = tired ? 0.5f : blink;
                c.drawOval(ex - e * 0.8f, ey - e * lid, ex + e * 0.8f, ey + e * lid, p);
                if (lid > 0.3f) dot(c, ex + look + e * 0.2f, ey - e * 0.35f * lid, e * 0.28f, Color.WHITE);
            }
            fill(Tools.withAlpha(0xFFFF6F91, 0x70));
            c.drawOval(x + i * size * 0.66f - size * 0.13f, y + size * 0.13f, x + i * size * 0.66f + size * 0.13f, y + size * 0.27f, p);
        }
        r.set(x - size * 0.17f, y + (tired ? size * 0.22f : 0), x + size * 0.17f, y + size * (tired ? 0.44f : 0.28f));
        if (touched) {
            fill(dark);
            c.drawArc(r, 0, 180, true, p);
        } else {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(size * 0.06f);
            p.setColor(dark);
            c.drawArc(r, tired ? 200 : 25, tired ? 140 : 130, false, p);
        }
        c.restore();
        if (touched) { // des cœurs s'envolent
            float t = clamp((now - tapAt) / 1500f);
            for (int i = 0; i < 4 && t < 1f; i++) {
                float a = (i - 1.5f) * 0.5f;
                heart(c, cx + a * s * 0.5f * (0.5f + t), gy - size * 1.7f - t * s * (0.16f + 0.05f * (i % 2)), s * 0.035f * (1f + 0.3f * (i % 2)), Tools.withAlpha(0xFFFF6F91, (int) (255 * (1f - t))));
            }
        } else if (sleeps) {
            for (int i = 0; i < 3; i++) {
                float t = (anim * 0.35f + i / 3f) % 1f;
                text(c, "z", cx + size * (0.7f + 0.5f * t), gy - size * 1.6f - t * s * 0.16f, s * (0.06f + 0.05f * t), Tools.withAlpha(ink, (int) (200 * Math.sin(Math.PI * t))), 0, BOLD, W);
            }
        } else if (!demo && charging) {
            bolt(c, cx + size * 1.25f, gy - size * 1.4f + (float) Math.sin(anim * 4) * 2 * dp, s * 0.13f, GOLD);
        }
        text(c, say, cx, B - s * 0.015f, Math.min(s * 0.095f, 15 * dp), soft, 0, MEDIUM, W);
    }

    private void heart(Canvas c, float x, float y, float h, int col) {
        path.reset();
        path.moveTo(x, y + h);
        path.cubicTo(x - h * 1.9f, y - h * 0.3f, x - h * 0.8f, y - h * 1.4f, x, y - h * 0.45f);
        path.cubicTo(x + h * 0.8f, y - h * 1.4f, x + h * 1.9f, y - h * 0.3f, x, y + h);
        path.close();
        fill(col);
        c.drawPath(path, p);
    }

    // ------------------------------------------------------------ dés

    private int[] rolled;

    private void dice(Canvas c) {
        if (rolled == null) {
            int v = (int) num("roll");
            rolled = v == 0 ? new int[]{5, 3} : new int[]{Math.max(1, Math.min(6, v / 10)), Math.max(1, Math.min(6, v % 10))};
        }
        boolean wide = W > H * 1.6f;
        float t = since(tapAt, 690), q = wide ? Math.min(H * 0.8f, W * 0.36f) : s * 0.43f;
        for (int i = 0; i < 2; i++) {
            float x = wide ? cx + (i - 0.5f) * q * 1.35f : cx + (i - 0.5f) * q * 1.12f, y = wide ? cy : cy - s * 0.09f + (i - 0.5f) * q * 0.35f;
            int face = t < 0.8f ? 1 + (int) ((now / 70 + i * 3) % 6) : rolled[i];
            float back = 1f - Fx.easeOut(t), hop = (float) Math.abs(Math.sin(t * Math.PI * 2.5)) * (1f - t);
            die(c, x + (i == 0 ? -1 : 1) * back * q * 0.2f, y - hop * q * 0.35f, q * Fx.easeOut(grow), (i == 0 ? -9 : 11) + back * (i == 0 ? -420 : 380), face, i == 0 ? Color.WHITE : accent);
        }
        if (!wide) text(c, t < 1f ? "…" : "Total " + (rolled[0] + rolled[1]), cx, B - s * 0.02f, s * 0.11f, soft, 0, BOLD, W);
    }

    private void die(Canvas c, float x, float y, float q, float turn, int face, int col) {
        float h = q / 2f;
        c.save();
        c.rotate(turn, x, y);
        r.set(x - h, y - h + q * 0.07f, x + h, y + h + q * 0.07f);
        fill(0x50000000);
        c.drawRoundRect(r, q * 0.22f, q * 0.22f, p);
        r.offset(0, -q * 0.07f);
        p.setShader(new LinearGradient(x - h, y - h, x + h, y + h, Tools.blend(col, Color.WHITE, 0.5f), Tools.blend(col, 0xFF2A2D3A, 0.22f), Shader.TileMode.CLAMP));
        fill(Color.WHITE);
        c.drawRoundRect(r, q * 0.22f, q * 0.22f, p);
        p.setShader(null);
        float g = q * 0.26f, d = q * 0.088f;
        if (face % 2 == 1) dot(c, x, y, d * (face == 1 ? 1.35f : 1f), face == 1 ? 0xFFE5405E : DARK);
        if (face > 1) {
            dot(c, x - g, y - g, d, DARK);
            dot(c, x + g, y + g, d, DARK);
        }
        if (face > 3) {
            dot(c, x + g, y - g, d, DARK);
            dot(c, x - g, y + g, d, DARK);
        }
        if (face == 6) {
            dot(c, x - g, y, d, DARK);
            dot(c, x + g, y, d, DARK);
        }
        c.restore();
    }

    // ------------------------------------------------------------ pile ou face

    private void coin(Canvas c) {
        long side = demo ? 1 : num("side");
        float t = since(tapAt, 690), rad = s * 0.31f * Fx.easeOut(grow);
        boolean spin = t < 1f;
        float turn = spin ? (float) Math.cos(Fx.easeOut(t) * Math.PI * 8) : 1f, y = cy - s * 0.1f - (spin ? (float) Math.sin(Math.PI * t) * s * 0.07f : 0);
        boolean heads = spin && turn < 0 ? side != 1 : side != 2;
        float k = Math.max(0.06f, Math.abs(turn));
        fill(0x46000000);
        c.drawOval(cx - rad * 0.8f, cy + s * 0.215f, cx + rad * 0.8f, cy + s * 0.265f, p);
        c.save();
        c.scale(1f, k, cx, y);
        dot(c, cx, y + rad * 0.07f / k, rad, 0xFF9C6B16); // tranche
        p.setShader(new LinearGradient(cx - rad, y - rad, cx + rad, y + rad, new int[]{0xFFFFF0B8, 0xFFFFC94D, 0xFFD18E1C}, null, Shader.TileMode.CLAMP));
        fill(Color.WHITE);
        c.drawCircle(cx, y, rad, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(rad * 0.06f);
        p.setColor(0x90A86F10);
        c.drawCircle(cx, y, rad * 0.82f, p);
        if (heads) { // pile : une étoile ; face : un visage
            path.reset();
            for (int i = 0; i < 10; i++) {
                double a = Math.toRadians(i * 36 - 90);
                float q = rad * (i % 2 == 0 ? 0.56f : 0.24f), px = cx + (float) Math.cos(a) * q, py = y + (float) Math.sin(a) * q;
                if (i == 0) path.moveTo(px, py);
                else path.lineTo(px, py);
            }
            path.close();
            fill(0xFFA86F10);
            c.drawPath(path, p);
        } else {
            dot(c, cx - rad * 0.26f, y - rad * 0.16f, rad * 0.09f, 0xFFA86F10);
            dot(c, cx + rad * 0.26f, y - rad * 0.16f, rad * 0.09f, 0xFFA86F10);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(rad * 0.1f);
            p.setColor(0xFFA86F10);
            r.set(cx - rad * 0.38f, y - rad * 0.3f, cx + rad * 0.38f, y + rad * 0.4f);
            c.drawArc(r, 25, 130, false, p);
        }
        c.restore();
        long h = demo ? 3 : num("heads"), f = demo ? 2 : num("tails");
        text(c, spin ? "…" : side == 0 ? "Pile ou face ?" : side == 1 ? "Pile !" : "Face !", cx, B - s * 0.115f, s * 0.12f, ink, 0, BOLD, W);
        text(c, h + f == 0 ? "Touche pour lancer" : "Pile " + h + " · Face " + f, cx, B, s * 0.075f, soft, 0, MEDIUM, W);
    }

    // ------------------------------------------------------------ morpion

    private static final int[][] LINES = {{0, 1, 2}, {3, 4, 5}, {6, 7, 8}, {0, 3, 6}, {1, 4, 7}, {2, 5, 8}, {0, 4, 8}, {2, 4, 6}};
    private float boardX, boardY, boardCell = 1;

    private char[] board() {
        String b = demo ? "xo..x..o." : data("board");
        return b == null || b.length() != 9 ? ".........".toCharArray() : b.toCharArray();
    }

    /** Alignement gagnant, ou -1. */
    static int winner(char[] b) {
        for (int i = 0; i < 8; i++) {
            int[] l = LINES[i];
            if (b[l[0]] != '.' && b[l[0]] == b[l[1]] && b[l[1]] == b[l[2]]) return i;
        }
        return -1;
    }

    private static boolean full(char[] b) {
        for (char k : b) if (k == '.') return false;
        return true;
    }

    /** Coup du launcher : gagner, sinon bloquer, sinon au hasard ; distrait une fois sur cinq. */
    static int answer(char[] b, Random luck) {
        if (luck.nextInt(5) > 0) {
            for (char who : new char[]{'o', 'x'}) {
                for (int i = 0; i < 9; i++) {
                    if (b[i] != '.') continue;
                    b[i] = who;
                    boolean wins = winner(b) >= 0;
                    b[i] = '.';
                    if (wins) return i;
                }
            }
            if (b[4] == '.') return 4;
        }
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < 9; i++) if (b[i] == '.') free.add(i);
        return free.isEmpty() ? -1 : free.get(luck.nextInt(free.size()));
    }

    private void play(float x, float y) {
        char[] b = board();
        if (winner(b) >= 0 || full(b)) {
            st.setText(key + ":board", ".........");
            put("last", 0);
            return;
        }
        int col = (int) Math.floor((x - boardX) / boardCell), row = (int) Math.floor((y - boardY) / boardCell);
        if (col < 0 || col > 2 || row < 0 || row > 2 || b[row * 3 + col] != '.') return;
        b[row * 3 + col] = 'x';
        int reply = -1;
        if (winner(b) >= 0) put("won", num("won") + 1);
        else if (!full(b)) {
            reply = answer(b, LUCK);
            b[reply] = 'o';
            if (winner(b) >= 0) put("lost", num("lost") + 1);
        }
        put("last", (row * 3 + col) * 10 + reply + 1);
        st.setText(key + ":board", new String(b));
    }

    private void ttt(Canvas c) {
        char[] b = board();
        int win = winner(b), last = (int) num("last");
        boolean over = win >= 0 || full(b), wide = W > H * 1.35f;
        float z = Math.min(s * 0.09f, 14 * dp), side = wide ? H : Math.min(W, H - z * 1.7f);
        boardCell = side / 3f;
        boardX = wide ? L : cx - side / 2f;
        boardY = T;
        int mine = accent, his = PINK;
        float open = Fx.easeOut(grow);
        for (int i = 1; i < 3; i++) {
            float k = side * 0.47f * open, mx = boardX + side / 2f, my = boardY + side / 2f;
            line(c, boardX + boardCell * i, my - k, boardX + boardCell * i, my + k, 2 * dp, Tools.withAlpha(ink, 0x38));
            line(c, mx - k, boardY + boardCell * i, mx + k, boardY + boardCell * i, 2 * dp, Tools.withAlpha(ink, 0x38));
        }
        for (int i = 0; i < 9; i++) {
            if (b[i] == '.') continue;
            boolean x = b[i] == 'x';
            float t = 1f;
            if (last > 0 && x && i == last / 10) t = since(tapAt, 220);
            if (last > 0 && !x && i == last % 10 - 1) t = st.speedFactor() == 0f ? 1f : clamp((now - tapAt - 300) / 260f);
            if (t <= 0f) continue;
            float px = boardX + boardCell * (i % 3 + 0.5f), py = boardY + boardCell * (i / 3 + 0.5f), q = boardCell * 0.25f, w = Math.max(3 * dp, boardCell * 0.1f);
            for (int pass = 0; pass < 2; pass++) {
                float ww = pass == 0 ? w * 2.2f : w;
                int col = pass == 0 ? Tools.withAlpha(x ? mine : his, 0x2C) : x ? mine : his;
                if (x) {
                    float t1 = Math.min(1f, t * 2), t2 = Math.max(0f, t * 2 - 1);
                    line(c, px - q, py - q, px - q + 2 * q * t1, py - q + 2 * q * t1, ww, col);
                    if (t2 > 0) line(c, px + q, py - q, px + q - 2 * q * t2, py - q + 2 * q * t2, ww, col);
                } else {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(ww);
                    p.setColor(col);
                    r.set(px - q * 1.05f, py - q * 1.05f, px + q * 1.05f, py + q * 1.05f);
                    c.drawArc(r, -90, 360 * t, false, p);
                }
            }
        }
        float strike = win < 0 ? 0 : st.speedFactor() == 0f || tapAt == 0 ? 1f : clamp((now - tapAt - 400) / 280f);
        if (strike > 0) {
            int i = LINES[win][0], j = LINES[win][2];
            float x1 = boardX + boardCell * (i % 3 + 0.5f), y1 = boardY + boardCell * (i / 3 + 0.5f), x2 = boardX + boardCell * (j % 3 + 0.5f), y2 = boardY + boardCell * (j / 3 + 0.5f);
            float ex = x1 + (x2 - x1) * strike, ey = y1 + (y2 - y1) * strike;
            line(c, x1, y1, ex, ey, 10 * dp, 0x40FFFFFF);
            line(c, x1, y1, ex, ey, 3 * dp, Color.WHITE);
        }
        String say = !over ? "À toi" : win < 0 ? "Égalité" : b[LINES[win][0]] == 'x' ? "Gagné !" : "Perdu…";
        String score = "Toi " + (demo ? 3 : num("won")) + " · Lui " + (demo ? 2 : num("lost"));
        if (wide) {
            float tx = boardX + side + 16 * dp, room = R - tx, q = Math.min(H * 0.16f, 20 * dp);
            text(c, say, tx, cy - q * 0.1f, q, ink, -1, BOLD, room);
            text(c, score, tx, cy + q * 1.1f, q * 0.72f, soft, -1, MEDIUM, room);
            if (over) text(c, "Touche pour rejouer", tx, cy + q * 2.1f, q * 0.62f, accent, -1, MEDIUM, room);
        } else {
            text(c, over ? say + " Rejouer ?" : say, L + 2 * dp, B, z, over ? accent : ink, -1, BOLD, W * 0.55f);
            text(c, score, R - 2 * dp, B, z * 0.88f, soft, 1, MEDIUM, W * 0.43f);
        }
    }

    // ------------------------------------------------------------ compteur

    private void counter(Canvas c) {
        String name = demo ? "Points" : data("name");
        boolean wide = W > H * 1.7f;
        float t = since(tapAt, 260), side = s * (wide ? 0.32f : 0.1f), y = wide ? cy : B - side * 1.05f, room = wide ? W - side * 5f : W;
        text(c, name == null ? "Compteur" : name, cx, T + s * (wide ? 0.2f : 0.09f), Math.min(s * (wide ? 0.2f : 0.1f), 15 * dp), soft, 0, MEDIUM, room);
        big(c, String.valueOf(demo ? 12 : num("n")), cx, cy + s * (wide ? 0.16f : -0.05f) - (float) Math.sin(Math.PI * t) * s * 0.04f, s * (wide ? 0.62f : 0.4f), 0, room * 0.92f);
        for (int i = -1; i < 2; i += 2) {
            float x = wide ? cx + i * (W / 2f - side) : cx + i * Math.min(W * 0.27f, s * 0.6f), half = side * (wide ? 1f : 1.7f);
            boolean hit = t < 1f && (tapX < cx) == (i < 0);
            r.set(x - half, y - side, x + half, y + side);
            fill(hit ? accent : Tools.withAlpha(i > 0 ? accent : ink, i > 0 ? 0x48 : 0x1E));
            c.drawRoundRect(r, side, side, p);
            int col = hit ? DARK : ink;
            line(c, x - side * 0.42f, y, x + side * 0.42f, y, 2.4f * dp, col);
            if (i > 0) line(c, x, y - side * 0.42f, x, y + side * 0.42f, 2.4f * dp, col);
        }
    }
}
