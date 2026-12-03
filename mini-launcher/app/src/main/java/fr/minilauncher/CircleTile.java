package fr.minilauncher;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.service.quicksettings.TileService;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;

/**
 * « Entourer pour chercher », version Mini Launcher : la tuile des réglages rapides capture
 * l'écran (Android demande l'accord à chaque fois), on entoure ce qu'on cherche du doigt, et la
 * zone part dans Google Lens.
 */
public final class CircleTile extends TileService {

    /** Capture prise par le service, en attente d'être entourée. */
    private static Bitmap shot;

    /** Lance la capture (depuis la tuile, un geste ou les réglages). */
    static void begin(Context c) {
        c.startActivity(new Intent(c, Capture.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onClick() {
        Intent i = new Intent(this, Capture.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                o.setPendingIntentCreatorBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT, o.toBundle()));
            } else {
                startActivityAndCollapse(i);
            }
        } catch (RuntimeException e) {
            Toast.makeText(this, "Impossible de lancer la capture", Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------ 1. accord et capture

    /**
     * Écran transparent : demande l'accord de capture, attend l'image du service, puis ouvre
     * l'écran où l'on entoure.
     */
    public static final class Capture extends Activity {
        private static final int REQ = 41;
        static Capture current;

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            overridePendingTransition(0, 0);
            current = this;
            MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
            Intent ask;
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                // Tout l'écran d'office (pas de choix « une seule appli »).
                ask = mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig
                        .createConfigForDefaultDisplay());
            } else {
                ask = mpm.createScreenCaptureIntent();
            }
            try {
                startActivityForResult(ask, REQ);
            } catch (RuntimeException e) {
                Toast.makeText(this, "La capture d'écran n'est pas disponible", Toast.LENGTH_LONG).show();
                finish();
            }
        }

        @Override
        protected void onActivityResult(int request, int result, Intent data) {
            super.onActivityResult(request, result, data);
            if (request != REQ || result != RESULT_OK || data == null) {
                finish();
                overridePendingTransition(0, 0);
                return;
            }
            Intent svc = new Intent(this, Grabber.class).putExtra("code", result).putExtra("data", data);
            try {
                startForegroundService(svc);
            } catch (RuntimeException e) {
                Toast.makeText(this, "Capture refusée par Android", Toast.LENGTH_LONG).show();
                finish();
            }
        }

        /** Appelé par le service : l'image est prête (ou null si la capture a échoué). */
        void onShot(Bitmap b) {
            if (b == null) {
                Toast.makeText(this, "La capture a échoué", Toast.LENGTH_LONG).show();
            } else {
                shot = b;
                startActivity(new Intent(this, Circle.class));
                overridePendingTransition(0, 0);
            }
            finish();
            overridePendingTransition(0, 0);
        }

        @Override
        protected void onDestroy() {
            if (current == this) current = null;
            super.onDestroy();
        }
    }

    /** Service de premier plan imposé par Android pour capturer l'écran ; s'arrête aussitôt. */
    public static final class Grabber extends Service {
        private static final String CHANNEL = "capture";
        private MediaProjection projection;
        private VirtualDisplay display;
        private ImageReader reader;
        private final Handler main = new Handler(Looper.getMainLooper());
        private boolean done;

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }

        @Override
        @SuppressWarnings("deprecation")
        public int onStartCommand(Intent intent, int flags, int startId) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Capture pour Entourer pour chercher",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
            Notification n = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_circle_search)
                    .setContentTitle("Capture de l'écran…")
                    .build();
            try {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    startForeground(7, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
                } else {
                    startForeground(7, n);
                }
                Intent data = intent.getParcelableExtra("data");
                int code = intent.getIntExtra("code", 0);
                projection = getSystemService(MediaProjectionManager.class).getMediaProjection(code, data);
                projection.registerCallback(new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        finish(null);
                    }
                }, main);
            } catch (RuntimeException e) {
                finish(null);
                return START_NOT_STICKY;
            }
            // Le temps que la fenêtre d'accord disparaisse, puis on prend l'image.
            main.postDelayed(this::grab, 450);
            main.postDelayed(() -> finish(null), 4000);
            return START_NOT_STICKY;
        }

        @SuppressWarnings("deprecation")
        private void grab() {
            if (done) return;
            DisplayMetrics m = new DisplayMetrics();
            getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
            int w = m.widthPixels, h = m.heightPixels;
            try {
                reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
                long start = SystemClock.uptimeMillis();
                reader.setOnImageAvailableListener(r -> {
                    Image img = null;
                    try {
                        img = r.acquireLatestImage();
                        // Les toutes premières images peuvent encore montrer la fenêtre d'accord.
                        if (img == null || SystemClock.uptimeMillis() - start < 120) return;
                        Image.Plane p = img.getPlanes()[0];
                        ByteBuffer buf = p.getBuffer();
                        int pixel = p.getPixelStride(), row = p.getRowStride();
                        Bitmap wide = Bitmap.createBitmap(row / pixel, h, Bitmap.Config.ARGB_8888);
                        wide.copyPixelsFromBuffer(buf);
                        Bitmap b = Bitmap.createBitmap(wide, 0, 0, w, h);
                        finish(b);
                    } catch (RuntimeException e) {
                        finish(null);
                    } finally {
                        if (img != null) img.close();
                    }
                }, main);
                display = projection.createVirtualDisplay("entourer", w, h, m.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
            } catch (RuntimeException e) {
                finish(null);
            }
        }

        private void finish(Bitmap b) {
            if (done) return;
            done = true;
            try {
                if (display != null) display.release();
                if (reader != null) reader.close();
                if (projection != null) projection.stop();
            } catch (RuntimeException ignored) {
            }
            if (Capture.current != null) Capture.current.onShot(b);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    // ------------------------------------------------------------ 2. entourer

    /** La capture en plein écran : le doigt entoure la zone, qui part dans Google Lens. */
    public static final class Circle extends Activity {
        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            if (shot == null) {
                finish();
                return;
            }
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            setContentView(new Board(this, shot));
        }

        @Override
        protected void onDestroy() {
            super.onDestroy();
            if (isFinishing()) shot = null;
        }

        /** Envoie la zone choisie à Google Lens (ou au choix d'une appli). */
        void search(Bitmap crop) {
            Uri uri;
            try {
                File dir = new File(getCacheDir(), "shots");
                dir.mkdirs();
                File f = new File(dir, "zone.png");
                try (FileOutputStream out = new FileOutputStream(f)) {
                    crop.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                uri = Uri.parse("content://" + getPackageName() + ".shots/zone.png");
            } catch (Exception e) {
                Toast.makeText(this, "Impossible de préparer l'image", Toast.LENGTH_LONG).show();
                return;
            }
            String[] targets = {"com.google.android.googlequicksearchbox", "com.google.ar.lens"};
            for (String pkg : targets) {
                Intent i = send(uri).setPackage(pkg);
                if (i.resolveActivity(getPackageManager()) == null) continue;
                try {
                    startActivity(i);
                    finish();
                    return;
                } catch (RuntimeException ignored) {
                }
            }
            try {
                startActivity(Intent.createChooser(send(uri), "Chercher avec…")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                finish();
            } catch (RuntimeException e) {
                Toast.makeText(this, "Aucune appli pour chercher une image", Toast.LENGTH_LONG).show();
            }
        }

        private static Intent send(Uri uri) {
            Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            i.setClipData(android.content.ClipData.newRawUri("zone", uri));
            return i;
        }
    }

    /** La surface où l'on entoure : capture assombrie, trait lumineux, zone éclairée au lâcher. */
    private static final class Board extends View {
        private final Circle host;
        private final Bitmap img;
        private final float dp;
        private final Path path = new Path();
        private final RectF bounds = new RectF();
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint veil = new Paint();
        private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Rect src = new android.graphics.Rect();
        private final RectF dst = new RectF();
        private final int accent;
        private boolean drawing, sent;
        private long openedAt = SystemClock.uptimeMillis();
        private float lastX, lastY;

        Board(Circle host, Bitmap img) {
            super(host);
            this.host = host;
            this.img = img;
            dp = getResources().getDisplayMetrics().density;
            accent = Store.get(host).accent();
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(5 * dp);
            stroke.setColor(Color.WHITE);
            glow.set(stroke);
            glow.setStrokeWidth(16 * dp);
            glow.setColor((accent & 0x00FFFFFF) | 0x77000000);
            glow.setMaskFilter(new android.graphics.BlurMaskFilter(8 * dp, android.graphics.BlurMaskFilter.Blur.NORMAL));
            setLayerType(LAYER_TYPE_SOFTWARE, null); // le flou du trait
            veil.setColor(0x73000000);
            pill.setColor(0xE61B1D26);
            text.setColor(Color.WHITE);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(15 * getResources().getDisplayMetrics().scaledDensity);
            text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas c) {
            dst.set(0, 0, getWidth(), getHeight());
            c.drawBitmap(img, null, dst, null);
            // Entrée : un léger voile qui s'installe en douceur.
            float t = Math.min(1f, (SystemClock.uptimeMillis() - openedAt) / 220f);
            veil.setAlpha((int) (0x73 * t));
            if (!sent || bounds.isEmpty()) {
                c.drawRect(0, 0, getWidth(), getHeight(), veil);
            } else {
                // Zone choisie : elle reste claire, le reste s'assombrit.
                c.save();
                c.clipOutRect(bounds);
                c.drawRect(0, 0, getWidth(), getHeight(), veil);
                c.restore();
                Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
                frame.setStyle(Paint.Style.STROKE);
                frame.setStrokeWidth(3 * dp);
                frame.setColor(Color.WHITE);
                c.drawRoundRect(bounds, 18 * dp, 18 * dp, frame);
            }
            if (!path.isEmpty() && !sent) {
                c.drawPath(path, glow);
                c.drawPath(path, stroke);
            }
            if (!drawing && !sent) {
                String hint = "Entoure ce que tu cherches";
                float w = text.measureText(hint) + 40 * dp, y = 64 * dp;
                c.drawRoundRect(getWidth() / 2f - w / 2, y - 26 * dp, getWidth() / 2f + w / 2, y + 14 * dp,
                        20 * dp, 20 * dp, pill);
                c.drawText(hint, getWidth() / 2f, y, text);
                String close = "Toucher sans entourer : fermer";
                Paint small = new Paint(text);
                small.setTextSize(12 * getResources().getDisplayMetrics().scaledDensity);
                small.setColor(0xCCFFFFFF);
                c.drawText(close, getWidth() / 2f, getHeight() - 48 * dp, small);
            }
            if (t < 1f) postInvalidateOnAnimation();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (sent) return true;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    path.reset();
                    path.moveTo(x, y);
                    bounds.set(x, y, x, y);
                    drawing = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    path.quadTo(lastX, lastY, (x + lastX) / 2, (y + lastY) / 2);
                    bounds.union(x, y);
                    break;
                case MotionEvent.ACTION_UP:
                    drawing = false;
                    if (bounds.width() < 24 * dp && bounds.height() < 24 * dp) {
                        host.finish(); // un simple toucher : on ferme
                        return true;
                    }
                    // Un trait plutôt qu'une boucle (souligner un mot) : on donne un peu d'épaisseur.
                    float pad = 14 * dp;
                    bounds.inset(-pad, -pad);
                    if (bounds.height() < 56 * dp) bounds.inset(0, -(56 * dp - bounds.height()) / 2f);
                    bounds.intersect(0, 0, getWidth(), getHeight());
                    sent = true;
                    invalidate();
                    float sx = img.getWidth() / (float) getWidth(), sy = img.getHeight() / (float) getHeight();
                    src.set((int) (bounds.left * sx), (int) (bounds.top * sy),
                            (int) (bounds.right * sx), (int) (bounds.bottom * sy));
                    Bitmap crop = Bitmap.createBitmap(img, src.left, src.top,
                            Math.max(1, src.width()), Math.max(1, src.height()));
                    postDelayed(() -> host.search(crop), 260); // le temps de voir la zone s'éclairer
                    break;
                default:
                    break;
            }
            lastX = x;
            lastY = y;
            invalidate();
            return true;
        }
    }

    // ------------------------------------------------------------ 3. partage de l'image

    /** Donne à Google Lens l'accès à l'image découpée (et à rien d'autre). */
    public static final class Shots extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        private File file(Uri uri) {
            String name = uri.getLastPathSegment();
            if (name == null || !name.matches("[a-z]+\\.png")) return null;
            return new File(new File(getContext().getCacheDir(), "shots"), name);
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
            File f = file(uri);
            if (f == null || !f.exists()) throw new java.io.FileNotFoundException();
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override
        public String getType(Uri uri) {
            return "image/png";
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String sel, String[] args, String order) {
            File f = file(uri);
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            if (f != null && f.exists()) c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String sel, String[] args) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String sel, String[] args) {
            return 0;
        }
    }
}
