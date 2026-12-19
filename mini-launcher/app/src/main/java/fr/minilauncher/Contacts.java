package fr.minilauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.ContactsContract;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Bulle contacts : les contacts favoris (étoile dans l'appli Contacts) comme des « applis » du
 * cercle ; un contact ouvre ses actions (Appeler, SMS, WhatsApp) comme un sous-dossier.
 */
final class Contacts {

    static final String CONTACT_PKG = "fr.minilauncher.contact";
    static final String ACTION_PKG = "fr.minilauncher.action";

    private Contacts() {
    }

    static boolean isContact(ComponentName cn) {
        return cn != null && CONTACT_PKG.equals(cn.getPackageName());
    }

    static boolean isAction(ComponentName cn) {
        return cn != null && ACTION_PKG.equals(cn.getPackageName());
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Les contacts favoris qui ont un numéro (12 au plus), photo ou initiale en rond. */
    static List<AppRepository.AppEntry> favorites(Context c) {
        List<AppRepository.AppEntry> out = new ArrayList<>();
        if (!allowed(c)) return out;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER,
                            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI},
                    ContactsContract.CommonDataKinds.Phone.STARRED + "=1", null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
            Set<String> seen = new HashSet<>();
            int accent = Store.get(c).accent();
            while (cur != null && cur.moveToNext() && out.size() < 12) {
                String id = cur.getString(0), name = cur.getString(1), number = cur.getString(2);
                if (id == null || name == null || number == null || !seen.add(id)) continue;
                Drawable photo = photo(c, cur.getString(3), name, accent);
                // Le numéro voyage dans le nom de classe : « id|numéro ».
                out.add(new AppRepository.AppEntry(name, new ComponentName(CONTACT_PKG, id + "|" + number), null, photo));
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return out;
    }

    /** Les actions possibles pour un contact : Appeler, SMS, et WhatsApp s'il est installé. */
    static List<AppRepository.AppEntry> actions(Context c, AppRepository.AppEntry contact) {
        String data = contact.component.getClassName();
        String number = data.substring(data.indexOf('|') + 1);
        List<AppRepository.AppEntry> out = new ArrayList<>();
        out.add(action("Appeler", "call|" + number, 0xFF34C759, "☎"));
        out.add(action("SMS", "sms|" + number, 0xFF0A84FF, "✉"));
        for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try {
                c.getPackageManager().getPackageInfo(pkg, 0);
                out.add(action("WhatsApp", "wa|" + number, 0xFF25D366, "W"));
                break;
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static AppRepository.AppEntry action(String label, String data, int color, String glyph) {
        return new AppRepository.AppEntry(label, new ComponentName(ACTION_PKG, data), null, new Glyph(color, glyph));
    }

    /** Lance une action (Appeler ouvre le composeur, l'appel ne part pas tout seul). */
    static void run(Context c, ComponentName cn) {
        String data = cn.getClassName();
        String kind = data.substring(0, data.indexOf('|')), number = data.substring(data.indexOf('|') + 1);
        Intent i;
        if (kind.equals("call")) {
            i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)));
        } else if (kind.equals("sms")) {
            i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)));
        } else {
            String iso = "FR";
            try {
                android.telephony.TelephonyManager tm = c.getSystemService(android.telephony.TelephonyManager.class);
                String sim = tm == null ? null : tm.getSimCountryIso();
                if (sim != null && !sim.isEmpty()) iso = sim.toUpperCase(java.util.Locale.ROOT);
            } catch (RuntimeException ignored) {
            }
            String e164 = android.telephony.PhoneNumberUtils.formatNumberToE164(number, iso);
            String digits = (e164 != null ? e164 : number).replaceAll("[^0-9]", "");
            i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=" + digits));
            i.setPackage("com.whatsapp");
            if (i.resolveActivity(c.getPackageManager()) == null) i.setPackage("com.whatsapp.w4b");
        }
        try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(c, "Impossible d'ouvrir cette action", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** Photo du contact en rond, ou son initiale sur un disque. */
    private static Drawable photo(Context c, String uri, String name, int accent) {
        int size = (int) (96 * c.getResources().getDisplayMetrics().density);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bitmap src = null;
        if (uri != null) {
            try (java.io.InputStream in = c.getContentResolver().openInputStream(Uri.parse(uri))) {
                src = android.graphics.BitmapFactory.decodeStream(in);
            } catch (Exception ignored) {
            }
        }
        if (src != null) {
            Bitmap scaled = Bitmap.createScaledBitmap(src, size, size, true);
            p.setShader(new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
        } else {
            p.setColor(0xFF2C303C);
            cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
            p.setColor(accent);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(size * 0.46f);
            p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            String s = name.substring(0, 1).toUpperCase();
            Rect tb = new Rect();
            p.getTextBounds(s, 0, s.length(), tb);
            cv.drawText(s, size / 2f, size / 2f + tb.height() / 2f - tb.bottom, p);
        }
        return new BitmapDrawable(c.getResources(), out);
    }

    /** Pastille d'action : disque coloré et symbole blanc. */
    private static final class Glyph extends Drawable {
        private final int color;
        private final String glyph;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect tb = new Rect();
        private int alpha = 255;

        Glyph(int color, String glyph) {
            this.color = color;
            this.glyph = glyph;
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) / 2f;
            p.setColor(color);
            p.setAlpha(alpha);
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), r * 0.92f, p);
            p.setColor(Color.WHITE);
            p.setAlpha(alpha);
            p.setTextSize(r * 0.95f);
            p.getTextBounds(glyph, 0, glyph.length(), tb);
            c.drawText(glyph, b.exactCenterX(), b.exactCenterY() + tb.height() / 2f - tb.bottom, p);
        }

        @Override
        public void setAlpha(int a) {
            alpha = a;
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }
}
