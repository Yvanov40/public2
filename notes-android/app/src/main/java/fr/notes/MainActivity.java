package fr.notes;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * L'appli Notes : la même interface que la version web (dossier notes/ du dépôt, copié
 * dans les assets), affichée plein écran. Le pont « Android » donne à la page ce que
 * le navigateur ne sait pas faire : copie de sécurité des notes dans un fichier,
 * rappels en notification, sauvegarde vers un fichier choisi, partage reçu.
 */
public class MainActivity extends Activity {
    private static final int REQ_FICHIER = 1, REQ_EXPORT = 2, REQ_NOTIF = 3;
    private WebView web;
    private ValueCallback<Uri[]> fichierCb;
    private String exportEnAttente;
    private String jsEnAttente;
    private boolean pageChargee;

    @Override
    protected void onCreate(Bundle etat) {
        super.onCreate(etat);
        boolean nuit = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int fond = nuit ? 0xFF141518 : 0xFFF6F5F2;
        if (!nuit && Build.VERSION.SDK_INT >= 27) {
            getWindow().getDecorView().setSystemUiVisibility(
                    android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        web = new WebView(this);
        web.setBackgroundColor(fond);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setDatabaseEnabled(true);

        web.addJavascriptInterface(new Pont(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                // liens, numéros (tel:) et e-mails (mailto:) s'ouvrent dans l'appli prévue
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
                catch (ActivityNotFoundException e) { Toast.makeText(MainActivity.this, "Aucune appli pour ouvrir ce lien", Toast.LENGTH_SHORT).show(); }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pageChargee = true;
                if (jsEnAttente != null) { web.evaluateJavascript(jsEnAttente, null); jsEnAttente = null; }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fichierCb != null) fichierCb.onReceiveValue(null);
                fichierCb = cb;
                try { startActivityForResult(p.createIntent(), REQ_FICHIER); }
                catch (ActivityNotFoundException e) { fichierCb = null; return false; }
                return true;
            }
        });

        lireIntent(getIntent());
        web.loadUrl("file:///android_asset/index.html");
        Rappels.programmer(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        lireIntent(intent);
    }

    /** Partage reçu d'une autre appli, ou toucher sur la notification d'un rappel. */
    private void lireIntent(Intent i) {
        if (i == null) return;
        String js = null;
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            String sujet = i.getStringExtra(Intent.EXTRA_SUBJECT), texte = i.getStringExtra(Intent.EXTRA_TEXT);
            String tout = (sujet != null && texte != null && !texte.contains(sujet)) ? sujet + "\n" + texte : (texte != null ? texte : sujet);
            if (tout != null) js = "window.receiveShare(" + JSONObject.quote(tout) + ")";
        } else if (i.hasExtra("note")) {
            js = "window.openNote(" + JSONObject.quote(i.getStringExtra("note")) + ")";
        }
        setIntent(new Intent(this, MainActivity.class));
        if (js == null) return;
        if (pageChargee) web.evaluateJavascript(js, null); else jsEnAttente = js;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FICHIER && fichierCb != null) {
            fichierCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fichierCb = null;
        } else if (req == REQ_EXPORT) {
            if (res == RESULT_OK && data != null && data.getData() != null && exportEnAttente != null) {
                try (OutputStream o = getContentResolver().openOutputStream(data.getData(), "wt")) {
                    o.write(exportEnAttente.getBytes(StandardCharsets.UTF_8));
                    Toast.makeText(this, "Sauvegarde enregistrée", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(this, "Échec de la sauvegarde", Toast.LENGTH_LONG).show();
                }
            }
            exportEnAttente = null;
        }
    }

    private void versLaPage(JSONObject etat) {
        String js = "window.onUpdate && window.onUpdate(" + etat + ")";
        runOnUiThread(() -> { if (pageChargee) web.evaluateJavascript(js, null); });
    }

    private File fichierNotes() { return new File(getFilesDir(), "notes.json"); }

    /** Ce que la page peut demander à l'appli. */
    private class Pont {
        /** Copie de sécurité de toutes les notes (en plus du stockage de la page). */
        @JavascriptInterface
        public void save(String json) {
            try {
                File tmp = new File(getFilesDir(), "notes.json.tmp");
                try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(json.getBytes(StandardCharsets.UTF_8)); o.getFD().sync(); }
                if (!tmp.renameTo(fichierNotes())) Files.copy(tmp.toPath(), fichierNotes().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public String load() {
            try { return new String(Files.readAllBytes(fichierNotes().toPath()), StandardCharsets.UTF_8); }
            catch (Exception e) { return ""; }
        }

        /** Liste des rappels à venir : [{id, at, title, text}]. */
        @JavascriptInterface
        public void schedule(String json) {
            Rappels.enregistrer(MainActivity.this, json);
            if (Build.VERSION.SDK_INT >= 33 && json.length() > 2
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    && !getPreferences(MODE_PRIVATE).getBoolean("notifDemandee", false)) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("notifDemandee", true).apply();
                runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF));
            }
        }

        @JavascriptInterface
        public int version() { return MiseAJour.versionActuelle(MainActivity.this); }

        /** Vérifie la dernière version publiée ; réponse dans window.onUpdate(…). */
        @JavascriptInterface
        public void checkUpdate() {
            new Thread(() -> {
                JSONObject r;
                try { r = MiseAJour.verifier(MainActivity.this); }
                catch (Exception e) {
                    r = new JSONObject();
                    try { r.put("state", "error").put("msg", "Impossible de vérifier (" + e.getMessage() + ")"); } catch (Exception ignored) { }
                }
                versLaPage(r);
            }).start();
        }

        @JavascriptInterface
        public void installUpdate(String url) {
            runOnUiThread(() -> MiseAJour.installer(MainActivity.this, url, MainActivity.this::versLaPage));
        }

        @JavascriptInterface
        public void exportFile(String nom, String contenu) {
            runOnUiThread(() -> {
                exportEnAttente = contenu;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, nom);
                try { startActivityForResult(i, REQ_EXPORT); }
                catch (ActivityNotFoundException e) { exportEnAttente = null; }
            });
        }
    }
}
