package de.ibiscontroll.itcs;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.view.View;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.core.content.FileProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ITCS-App für Android: lädt die Web-Seite (Terminal bzw. Zub-App) in einer WebView
 * und stellt die Schnittstelle window.ITCSApp bereit (Version, Helligkeit, Sprachausgabe, Beenden).
 */
public class MainActivity extends Activity {
    private static final int RQ_START = 1, RQ_WEB = 2, RQ_GEO = 3, RQ_DATEI = 4;
    private static final String HOST = "ibis-controll.de";

    private WebView web;
    private TextToSpeech tts;
    private boolean ttsOk = false;

    private PermissionRequest offeneWebAnfrage;
    private GeolocationPermissions.Callback geoCb;
    private String geoOrigin;
    private ValueCallback<Uri[]> dateiCb;
    private Uri fotoUri;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        FrameLayout f = new FrameLayout(this);
        f.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(f);
        if (BuildConfig.TERMINAL) vollbild();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(s.getUserAgentString() + " ITCSApp/" + BuildConfig.VERSION_NAME + " ITCS-Android/" + BuildConfig.VERSION_NAME);

        web.addJavascriptInterface(new Bruecke(), "ITCSApp");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((url, ua, cd, mime, len) -> extern(Uri.parse(url)));

        tts = new TextToSpeech(this, st -> {
            ttsOk = st == TextToSpeech.SUCCESS;
            if (ttsOk) tts.setLanguage(Locale.GERMANY);
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { ttsFertig(id); }
            @Override public void onError(String id) { ttsFertig(id); }
        });

        // Standort gleich beim Start erfragen (Terminal und Zub brauchen GPS)
        List<String> p = new ArrayList<>();
        if (!hat(Manifest.permission.ACCESS_FINE_LOCATION)) p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33 && !hat(Manifest.permission.POST_NOTIFICATIONS)) p.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!p.isEmpty()) requestPermissions(p.toArray(new String[0]), RQ_START);

        if (b != null) web.restoreState(b);
        else web.loadUrl(BuildConfig.START_URL);
    }

    private void vollbild() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override public void onWindowFocusChanged(boolean fokus) { super.onWindowFocusChanged(fokus); if (fokus && BuildConfig.TERMINAL) vollbild(); }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
    @Override protected void onResume() { super.onResume(); web.onResume(); }
    @Override protected void onPause() { web.onPause(); super.onPause(); }
    @Override protected void onDestroy() { if (tts != null) tts.shutdown(); web.destroy(); super.onDestroy(); }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else if (!BuildConfig.TERMINAL) super.onBackPressed();   // Terminal: Zurück-Taste schließt die App nicht versehentlich
    }

    private boolean hat(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void extern(Uri u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) { }
    }

    private void ttsFertig(String id) {
        if (id == null) return;
        final String js = "window.dispatchEvent(new CustomEvent('itcs-native-tts',{detail:{id:" + jsStr(id) + "}}))";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    private static String jsStr(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ") + "'";
    }

    // ------------------------------------------------------------------ window.ITCSApp
    private class Bruecke {
        @JavascriptInterface public String version() { return BuildConfig.VERSION_NAME; }
        @JavascriptInterface public boolean isApp() { return true; }
        @JavascriptInterface public String platform() { return "android"; }

        @JavascriptInterface public void setBrightness(final float v) {
            runOnUiThread(() -> {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = v < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : Math.max(0.02f, Math.min(1f, v));
                getWindow().setAttributes(lp);
            });
        }

        @JavascriptInterface public void quit() { runOnUiThread(MainActivity.this::finishAndRemoveTask); }

        @JavascriptInterface public void reload() { runOnUiThread(() -> web.reload()); }

        @JavascriptInterface public boolean speak(String text, double vol, String id) { return sprechen(text, vol, id, "de"); }

        @JavascriptInterface public boolean speakLang(String text, double vol, String id, String lang) { return sprechen(text, vol, id, lang); }

        @JavascriptInterface public void stopSpeak() { if (tts != null) tts.stop(); }

        @JavascriptInterface public String ttsInfo() {
            if (!ttsOk) return "⚠ Sprachausgabe des Geräts nicht bereit";
            try { Voice v = tts.getVoice(); return v != null ? "Android: " + v.getName() : "Android-Sprachausgabe"; } catch (Exception e) { return "Android-Sprachausgabe"; }
        }
    }

    private boolean sprechen(String text, double vol, String id, String lang) {
        if (!ttsOk || text == null) return false;
        Locale l = "en".equals(lang) ? Locale.UK : "fr".equals(lang) ? Locale.FRANCE : "nl".equals(lang) ? new Locale("nl", "NL") : Locale.GERMANY;
        int r = tts.setLanguage(l);
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { if (!"de".equals(lang)) tts.setLanguage(Locale.GERMANY); else return false; }
        Bundle p = new Bundle();
        p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, (float) Math.max(0, Math.min(1, vol)));
        return tts.speak(text, TextToSpeech.QUEUE_FLUSH, p, id == null ? "x" : id) == TextToSpeech.SUCCESS;
    }

    // ------------------------------------------------------------------ Seiten laden
    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String sch = u.getScheme() == null ? "" : u.getScheme();
            if ((sch.equals("https") || sch.equals("http")) && u.getHost() != null && u.getHost().endsWith(HOST)) return false;
            extern(u);   // tel:, mailto:, fremde Seiten → passende App bzw. Browser
            return true;
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (!r.isForMainFrame()) return;
            String html = "<html><body style='background:#111;color:#eee;font-family:sans-serif;text-align:center;padding-top:30vh'>"
                    + "<h2>Keine Verbindung</h2><p>" + getString(R.string.app_name) + " erreicht den Server gerade nicht.</p>"
                    + "<button style='font-size:20px;padding:12px 28px' onclick='location.href=" + jsStr(BuildConfig.START_URL) + "'>Neu laden</button></body></html>";
            v.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        }
    }

    // ------------------------------------------------------------------ Standort, Kamera, Mikrofon, Datei-Auswahl
    private class Chrome extends WebChromeClient {
        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
            if (hat(Manifest.permission.ACCESS_FINE_LOCATION) || hat(Manifest.permission.ACCESS_COARSE_LOCATION)) { cb.invoke(origin, true, false); return; }
            geoCb = cb; geoOrigin = origin;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, RQ_GEO);
        }

        @Override
        public void onPermissionRequest(final PermissionRequest req) {
            runOnUiThread(() -> {
                List<String> fehlt = new ArrayList<>();
                for (String r : req.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && !hat(Manifest.permission.CAMERA)) fehlt.add(Manifest.permission.CAMERA);
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && !hat(Manifest.permission.RECORD_AUDIO)) fehlt.add(Manifest.permission.RECORD_AUDIO);
                }
                if (fehlt.isEmpty()) { req.grant(req.getResources()); return; }
                offeneWebAnfrage = req;
                requestPermissions(fehlt.toArray(new String[0]), RQ_WEB);
            });
        }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams fp) {
            if (dateiCb != null) dateiCb.onReceiveValue(null);
            dateiCb = cb;
            Intent auswahl = fp.createIntent();
            Intent chooser = Intent.createChooser(auswahl, "Datei wählen");
            boolean bild = false;
            for (String t : fp.getAcceptTypes()) if (t != null && t.startsWith("image")) bild = true;
            if (bild && hat(Manifest.permission.CAMERA)) {
                try {
                    File d = new File(getCacheDir(), "fotos"); d.mkdirs();
                    File foto = File.createTempFile("foto", ".jpg", d);
                    fotoUri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".dateien", foto);
                    Intent kam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                    kam.putExtra(MediaStore.EXTRA_OUTPUT, fotoUri);
                    kam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{kam});
                } catch (Exception e) { fotoUri = null; }
            } else fotoUri = null;
            try { startActivityForResult(chooser, RQ_DATEI); } catch (ActivityNotFoundException e) { dateiCb = null; return false; }
            return true;
        }
    }

    @Override
    protected void onActivityResult(int rq, int res, Intent data) {
        super.onActivityResult(rq, res, data);
        if (rq != RQ_DATEI || dateiCb == null) return;
        Uri[] r = null;
        if (res == RESULT_OK) {
            if (data != null && data.getData() != null) r = new Uri[]{data.getData()};
            else if (data != null && data.getClipData() != null) {
                r = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < r.length; i++) r[i] = data.getClipData().getItemAt(i).getUri();
            } else if (fotoUri != null) r = new Uri[]{fotoUri};
        }
        dateiCb.onReceiveValue(r);
        dateiCb = null;
    }

    @Override
    public void onRequestPermissionsResult(int rq, String[] perms, int[] res) {
        super.onRequestPermissionsResult(rq, perms, res);
        if (rq == RQ_GEO && geoCb != null) {
            boolean ok = hat(Manifest.permission.ACCESS_FINE_LOCATION) || hat(Manifest.permission.ACCESS_COARSE_LOCATION);
            geoCb.invoke(geoOrigin, ok, false); geoCb = null;
        }
        if (rq == RQ_WEB && offeneWebAnfrage != null) {
            List<String> ok = new ArrayList<>();
            for (String r : offeneWebAnfrage.getResources()) {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && hat(Manifest.permission.CAMERA)) ok.add(r);
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && hat(Manifest.permission.RECORD_AUDIO)) ok.add(r);
            }
            if (ok.isEmpty()) offeneWebAnfrage.deny(); else offeneWebAnfrage.grant(ok.toArray(new String[0]));
            offeneWebAnfrage = null;
        }
    }
}
