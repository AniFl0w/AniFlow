package com.aniflow.app;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.*;
import android.widget.Toast;
import java.io.*;
import java.net.*;

public class MainActivity extends Activity {
    private static final String URL_APP = "__APP_URL__";
    private WebView web;
    private ValueCallback<Uri[]> picker;
    private OutputStream out;
    private Uri outUri;

    // Saves blob downloads through the native bridge
    private static final String SHIM = "<script>(function(){var m={},c=URL.createObjectURL.bind(URL);"
        + "URL.createObjectURL=function(b){var u=c(b);m[u]=b;return u};"
        + "function save(a){var b=m[a.href];if(!b||!a.hasAttribute('download'))return false;"
        + "var n=a.download||'aniflow',p=0;AndroidSave.begin(n,b.type||'application/octet-stream');"
        + "(function next(){if(p>=b.size){AndroidSave.end();return}var r=new FileReader();"
        + "r.onload=function(){AndroidSave.chunk(r.result.split(',')[1]);p+=524288;next()};"
        + "r.readAsDataURL(b.slice(p,p+524288))})();return true}"
        + "var k=HTMLAnchorElement.prototype.click;"
        + "HTMLAnchorElement.prototype.click=function(){if(!save(this))k.call(this)};"
        + "document.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a[download]');"
        + "if(a&&save(a))e.preventDefault()},true)})();</script>";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(0xFF05010F);
        web.setFitsSystemWindows(true);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(this, "AndroidSave");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (r.getUrl().toString().contains("mp4-muxer")) {
                    try {
                        return new WebResourceResponse("application/javascript", "utf-8",
                            getAssets().open("mp4-muxer.js"));
                    } catch (IOException ignored) { }
                }
                return null;
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); }
                catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                startActivityForResult(i, 1);
                return true;
            }
        });
        load();
        new Thread(this::update).start();
    }

    private File saved() { return new File(getFilesDir(), "index.html"); }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in; ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            byte[] b = new byte[65536];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    private void load() {
        try {
            InputStream in = saved().exists() ? new FileInputStream(saved()) : getAssets().open("index.html");
            String html = new String(readAll(in), "UTF-8").replaceFirst("<head>", "<head>" + java.util.regex.Matcher.quoteReplacement(SHIM));
            web.loadDataWithBaseURL(URL_APP, html, "text/html", "utf-8", URL_APP);
        } catch (IOException e) { toast("Не удалось открыть приложение"); }
    }

    private void update() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(URL_APP + "index.html?t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) return;
            byte[] fresh = readAll(c.getInputStream());
            if (!new String(fresh, "UTF-8").trim().endsWith("</html>")) return;
            byte[] old = readAll(saved().exists() ? new FileInputStream(saved()) : getAssets().open("index.html"));
            if (java.util.Arrays.equals(fresh, old)) return;
            File tmp = new File(getFilesDir(), "new.html");
            try (FileOutputStream f = new FileOutputStream(tmp)) { f.write(fresh); }
            if (tmp.renameTo(saved())) toast("Обновление загружено. Перезапустите приложение");
        } catch (IOException ignored) { }
    }

    private void toast(String t) { runOnUiThread(() -> Toast.makeText(this, t, Toast.LENGTH_LONG).show()); }

    @JavascriptInterface
    public void begin(String name, String mime) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, mime.split(";")[0]);
            outUri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            out = getContentResolver().openOutputStream(outUri);
        } catch (Exception e) { out = null; toast("Не удалось сохранить файл"); }
    }

    @JavascriptInterface
    public void chunk(String data) {
        try { if (out != null) out.write(Base64.decode(data, Base64.DEFAULT)); }
        catch (IOException e) { out = null; toast("Не удалось сохранить файл"); }
    }

    @JavascriptInterface
    public void end() {
        try { if (out != null) { out.close(); out = null; toast("Сохранено в папку Загрузки"); } }
        catch (IOException e) { toast("Не удалось сохранить файл"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != 1 || picker == null) return;
        Uri[] r = null;
        if (res == RESULT_OK && data != null) {
            ClipData cd = data.getClipData();
            if (cd != null) {
                r = new Uri[cd.getItemCount()];
                for (int i = 0; i < r.length; i++) r[i] = cd.getItemAt(i).getUri();
            } else if (data.getData() != null) r = new Uri[]{data.getData()};
        }
        picker.onReceiveValue(r);
        picker = null;
    }
}
