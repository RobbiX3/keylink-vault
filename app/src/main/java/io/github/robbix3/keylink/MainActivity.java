package io.github.robbix3.keylink;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_CREATE_BACKUP = 2001;
    private static final int REQ_OPEN_BACKUP = 2002;
    private static final int REQ_INSTALL_PERM = 2003;
    private static final String VAULT_FILE = "vault_data.json";
    private static final String GITHUB_RELEASES_API = "https://api.github.com/repos/RobbiX3/keylink-vault/releases/latest";

    private WebView webView;
    private byte[] pendingExportBytes;
    private File pendingUpdateApk;
    private boolean updateCheckedOnce = false;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureSystemBars(false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F5F4EF"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#F5F4EF"));
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);

        webView.addJavascriptInterface(new KeyLinkBridge(), "KeyLinkNative");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url != null && url.startsWith("file:///android_asset/")) {
                    return false;
                }
                openExternalUrl(url);
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient());

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl("file:///android_asset/index.html");
        }

        webView.postDelayed(() -> {
            if (!updateCheckedOnce) {
                updateCheckedOnce = true;
                checkForUpdatesAsync(false);
            }
        }, 1800);
    }

    private void configureSystemBars(boolean dark) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Window window = getWindow();
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(Color.parseColor(dark ? "#0F1716" : "#165B56"));
            window.setNavigationBarColor(Color.parseColor(dark ? "#111A19" : "#F5F4EF"));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                View decor = window.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (dark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    private void openExternalUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        String url = raw.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://" + url;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Impossibile aprire il link", Toast.LENGTH_SHORT).show();
        }
    }

    private File vaultFile() {
        return new File(getFilesDir(), VAULT_FILE);
    }

    private boolean isNetworkAvailable() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network net = cm.getActiveNetwork();
                if (net == null) return false;
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            } else {
                NetworkInfo info = cm.getActiveNetworkInfo();
                return info != null && info.isConnected();
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private String getInstalledVersionName() {
        try {
            PackageInfo pInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pInfo.versionName != null ? pInfo.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private static String normalizeVersion(String v) {
        if (v == null) return "0";
        String clean = v.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) clean = clean.substring(1);
        int dash = clean.indexOf('-');
        if (dash >= 0) clean = clean.substring(0, dash);
        return clean;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static int compareVersions(String remote, String current) {
        String[] a = normalizeVersion(remote).split("\\.");
        String[] b = normalizeVersion(current).split("\\.");
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int ai = i < a.length ? parseIntSafe(a[i]) : 0;
            int bi = i < b.length ? parseIntSafe(b[i]) : 0;
            if (ai != bi) return Integer.compare(ai, bi);
        }
        return 0;
    }

    private static String httpGetText(String urlStr) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("User-Agent", "KeyLink-Android");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new Exception("HTTP " + code);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        } finally {
            conn.disconnect();
        }
        return sb.toString();
    }

    private void checkForUpdatesAsync(final boolean manual) {
        if (!isNetworkAvailable()) {
            if (manual) {
                runOnUiThread(() -> Toast.makeText(this, "Sei offline: riprova quando hai Internet", Toast.LENGTH_SHORT).show());
            }
            return;
        }
        new Thread(() -> {
            String remoteVer = null;
            String apkUrl = null;
            String notes = "";
            try {
                String json = httpGetText(GITHUB_RELEASES_API);
                JSONObject obj = new JSONObject(json);
                remoteVer = obj.optString("tag_name", "");
                notes = obj.optString("body", "");
                JSONArray assets = obj.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name", "");
                        if (name.toLowerCase(Locale.US).endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
            }

            final String currentVer = getInstalledVersionName();
            if (remoteVer != null && !remoteVer.isEmpty() && apkUrl != null && !apkUrl.isEmpty()
                    && compareVersions(remoteVer, currentVer) > 0) {
                final String fVer = normalizeVersion(remoteVer);
                final String fUrl = apkUrl;
                final String fNotes = notes != null ? notes.trim() : "";
                runOnUiThread(() -> promptInstallUpdate(fVer, currentVer, fUrl, fNotes));
            } else if (manual) {
                runOnUiThread(() -> Toast.makeText(
                        MainActivity.this,
                        "KeyLink è già aggiornato (v" + currentVer + ")",
                        Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void promptInstallUpdate(final String newVer, String currentVer, final String apkUrl, String notes) {
        if (isFinishing()) return;
        StringBuilder msg = new StringBuilder();
        msg.append("È disponibile KeyLink v").append(newVer)
                .append(" (hai la v").append(currentVer).append(").");
        if (!notes.isEmpty()) {
            String clipped = notes.length() > 260 ? notes.substring(0, 260) + "…" : notes;
            msg.append("\n\n").append(clipped);
        }
        new AlertDialog.Builder(this)
                .setTitle("Aggiornamento disponibile")
                .setMessage(msg.toString())
                .setPositiveButton("Aggiorna ora", (d, w) -> downloadAndInstallApk(apkUrl, newVer))
                .setNegativeButton("Più tardi", null)
                .show();
    }

    @SuppressWarnings("deprecation")
    private void downloadAndInstallApk(final String apkUrl, final String version) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("Scaricamento KeyLink v" + version);
        pd.setMessage("Download da GitHub in corso…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setIndeterminate(false);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String currentUrl = apkUrl;
                int redirects = 0;
                while (true) {
                    URL url = new URL(currentUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(20000);
                    conn.setInstanceFollowRedirects(false);
                    conn.setRequestProperty("User-Agent", "KeyLink-Android");
                    int code = conn.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = conn.getHeaderField("Location");
                        conn.disconnect();
                        if (loc == null || redirects++ >= 5) {
                            throw new Exception("Troppi reindirizzamenti");
                        }
                        currentUrl = new URL(url, loc).toString();
                        continue;
                    }
                    if (code < 200 || code >= 300) {
                        throw new Exception("HTTP " + code);
                    }
                    break;
                }

                int total = conn.getContentLength();
                File dir = new File(getCacheDir(), "updates");
                if (!dir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                }
                File apkFile = new File(dir, "KeyLink-v" + version + ".apk");
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buf = new byte[16384];
                    long downloaded = 0;
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        out.write(buf, 0, read);
                        downloaded += read;
                        if (total > 0) {
                            final int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            runOnUiThread(() -> pd.setProgress(pct));
                        }
                    }
                }
                conn.disconnect();
                runOnUiThread(() -> {
                    pd.dismiss();
                    triggerApkInstall(apkFile);
                });
            } catch (Exception e) {
                if (conn != null) conn.disconnect();
                runOnUiThread(() -> {
                    pd.dismiss();
                    Toast.makeText(MainActivity.this,
                            "Errore download aggiornamento: " + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void triggerApkInstall(File apkFile) {
        if (apkFile == null || !apkFile.exists()) return;
        pendingUpdateApk = apkFile;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("Autorizza installazione")
                    .setMessage("Per installare l'aggiornamento, attiva 'Consenti da questa origine' per KeyLink nelle impostazioni.")
                    .setPositiveButton("Apri impostazioni", (d, w) -> {
                        Intent permIntent = new Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        startActivityForResult(permIntent, REQ_INSTALL_PERM);
                    })
                    .setNegativeButton("Annulla", null)
                    .show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getString(R.string.provider_authority), apkFile);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
        } catch (Exception e) {
            Toast.makeText(this, "Impossibile avviare l'installazione", Toast.LENGTH_LONG).show();
        }
    }

    private class KeyLinkBridge {

        @JavascriptInterface
        public String getVersionName() {
            return getInstalledVersionName();
        }

        @JavascriptInterface
        public void checkForUpdates(final boolean manual) {
            checkForUpdatesAsync(manual);
        }

        @JavascriptInterface
        public String loadVault() {
            File f = vaultFile();
            if (!f.exists()) return "";
            try (FileInputStream fis = new FileInputStream(f);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
                return new String(bos.toByteArray(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean saveVault(String json) {
            if (json == null) return false;
            try {
                File tmp = new File(getFilesDir(), VAULT_FILE + ".tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(json.getBytes(StandardCharsets.UTF_8));
                    fos.getFD().sync();
                }
                File target = vaultFile();
                if (target.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                }
                return tmp.renameTo(target);
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void copyText(final String label, final String text, final boolean sensitive) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm == null) return;
                    ClipData clip = ClipData.newPlainText(label != null ? label : "KeyLink", text != null ? text : "");
                    if (sensitive && Build.VERSION.SDK_INT >= 33) {
                        PersistableBundle extras = new PersistableBundle();
                        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                        clip.getDescription().setExtras(extras);
                    }
                    cm.setPrimaryClip(clip);
                    Toast.makeText(MainActivity.this,
                            sensitive ? "Password copiata negli appunti" : "Copiato negli appunti",
                            Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Errore copia negli appunti", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            runOnUiThread(() -> openExternalUrl(url));
        }

        @JavascriptInterface
        public void shareText(final String title, final String text) {
            runOnUiThread(() -> {
                try {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_SUBJECT, title != null ? title : "KeyLink");
                    send.putExtra(Intent.EXTRA_TEXT, text != null ? text : "");
                    startActivity(Intent.createChooser(send, "Condividi"));
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void setTheme(final boolean dark) {
            runOnUiThread(() -> configureSystemBars(dark));
        }

        @JavascriptInterface
        public void exportBackup(final String jsonPayload, final String password, final boolean shareInstead) {
            new Thread(() -> {
                try {
                    String content;
                    String ext;
                    if (password != null && !password.isEmpty()) {
                        content = VaultCrypto.encryptWithPassword(jsonPayload, password);
                        ext = ".klvault";
                    } else {
                        content = jsonPayload;
                        ext = ".json";
                    }
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
                    final String fileName = "KeyLink-Backup-" + stamp + ext;
                    final byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

                    runOnUiThread(() -> {
                        if (shareInstead) {
                            shareBackupFile(fileName, bytes);
                        } else {
                            pendingExportBytes = bytes;
                            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("application/octet-stream");
                            intent.putExtra(Intent.EXTRA_TITLE, fileName);
                            try {
                                startActivityForResult(intent, REQ_CREATE_BACKUP);
                            } catch (Exception e) {
                                shareBackupFile(fileName, bytes);
                            }
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(
                            MainActivity.this,
                            "Errore creazione backup: " + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }).start();
        }

        @JavascriptInterface
        public void pickBackupToImport() {
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                try {
                    startActivityForResult(intent, REQ_OPEN_BACKUP);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Impossibile aprire il selettore file", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String decryptBackup(String envelope, String password) {
            JSONObject res = new JSONObject();
            try {
                String plain = VaultCrypto.decryptWithPassword(envelope, password);
                res.put("ok", true);
                res.put("data", plain);
            } catch (Exception e) {
                try {
                    res.put("ok", false);
                    res.put("error", "Password errata o file non valido");
                } catch (Exception ignored) {
                }
            }
            return res.toString();
        }
    }

    private void shareBackupFile(String fileName, byte[] bytes) {
        try {
            File dir = new File(getCacheDir(), "backups");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File out = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
            }
            Uri uri = FileProvider.getUriForFile(this, getString(R.string.provider_authority), out);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("*/*");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "Salva o invia su Google Drive / altrove"));
        } catch (Exception e) {
            Toast.makeText(this, "Errore condivisione backup", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_INSTALL_PERM) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && getPackageManager().canRequestPackageInstalls()
                    && pendingUpdateApk != null) {
                triggerApkInstall(pendingUpdateApk);
            }
            return;
        }
        if (requestCode == REQ_CREATE_BACKUP) {
            byte[] bytes = pendingExportBytes;
            pendingExportBytes = null;
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null && bytes != null) {
                try (OutputStream os = getContentResolver().openOutputStream(data.getData())) {
                    if (os != null) {
                        os.write(bytes);
                        os.flush();
                        Toast.makeText(this, "Backup salvato!", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(this, "Errore salvataggio file", Toast.LENGTH_SHORT).show();
                }
            }
        } else if (requestCode == REQ_OPEN_BACKUP && requestCode == 2002 && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (InputStream is = getContentResolver().openInputStream(uri);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                if (is == null) return;
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                String text = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                String b64 = android.util.Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT && webView != null) {
                    webView.post(() -> webView.evaluateJavascript(
                            "window.__onKeyLinkBackupLoaded && window.__onKeyLinkBackupLoaded('" + b64 + "');",
                            null));
                }
            } catch (Exception e) {
                Toast.makeText(this, "Errore lettura file di backup", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                webView.evaluateJavascript("window.__onAndroidBack ? window.__onAndroidBack() : false;", val -> {
                    if (!"true".equals(val)) {
                        super.onBackPressed();
                    }
                });
                return;
            }
        }
        super.onBackPressed();
    }
}
