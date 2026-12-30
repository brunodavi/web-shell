package com.webshell;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Empty Android shell: one full-screen WebView loading an editable
 * index.html from the shared folder, plus a JS bridge (see JsBridge)
 * that lets that page fire Android intents.
 */
public class MainActivity extends Activity {
    private WebView webView;
    private File sharedDir;
    private JsBridge bridge;
    private ValueCallback<Uri[]> fileChooserCallback;
    private static final int FILE_CHOOSER_REQUEST = 0xF11E;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sharedDir = resolveSharedDir();
        ensureSharedFiles();

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        // The local page is the user's own code, so let it fetch remote
        // sources without CORS and read sibling files. Never load
        // untrusted HTML in this shell: it would get the same power.
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        bridge = new JsBridge(this);
        webView.addJavascriptInterface(bridge, "WebShellNative");
        webView.setWebViewClient(new ShellWebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (fileChooserCallback != null) {
                    fileChooserCallback.onReceiveValue(null);
                }
                fileChooserCallback = callback;
                try {
                    startActivityForResult(params.createIntent(),
                            FILE_CHOOSER_REQUEST);
                } catch (Exception e) {
                    fileChooserCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d("WebShell", message.message()
                        + " (" + message.sourceId() + ":" + message.lineNumber() + ")");
                return true;
            }
        });
        setContentView(webView);

        File index = new File(sharedDir, "index.html");
        if (index.isFile()) {
            webView.loadUrl(Uri.fromFile(index).toString());
        } else {
            webView.loadUrl("file:///android_asset/index.html");
        }
    }

    /**
     * Android/media/<package>/ on shared storage: this app reads and
     * writes it with no storage permission, and the user can edit the
     * files there from Termux or a file manager. Falls back to the
     * app-specific files dir if external storage is unavailable.
     */
    private File resolveSharedDir() {
        File[] mediaDirs = getExternalMediaDirs();
        if (mediaDirs != null && mediaDirs.length > 0 && mediaDirs[0] != null) {
            return mediaDirs[0];
        }
        File filesDir = getExternalFilesDir(null);
        return filesDir != null ? filesDir : getFilesDir();
    }

    /** Seed the example page on first run; never overwrite user files. */
    private void ensureSharedFiles() {
        if (!sharedDir.exists() && !sharedDir.mkdirs()) {
            Log.w("WebShell", "could not create shared dir " + sharedDir);
            return;
        }
        copyAssetIfMissing("index.html");
        copyAssetIfMissing("webshell.js");
        File nomedia = new File(sharedDir, ".nomedia");
        if (!nomedia.exists()) {
            try {
                nomedia.createNewFile();
            } catch (IOException e) {
                Log.w("WebShell", "could not create .nomedia", e);
            }
        }
    }

    private void copyAssetIfMissing(String name) {
        File target = new File(sharedDir, name);
        if (target.exists()) {
            return;
        }
        InputStream in = null;
        OutputStream out = null;
        try {
            in = getAssets().open(name);
            out = new FileOutputStream(target);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        } catch (IOException e) {
            Log.w("WebShell", "could not seed " + name, e);
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
            }
        }
    }

    File sharedDir() {
        return sharedDir;
    }

    /** Drop WebView HTTP cache, history, cookies and web storage. */
    void clearWebViewData() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                webView.clearCache(true);
                webView.clearHistory();
                webView.clearFormData();
                CookieManager.getInstance().removeAllCookies(null);
                CookieManager.getInstance().flush();
                WebStorage.getInstance().deleteAllData();
            }
        });
    }

    /** Recreate the activity: fresh WebView, bridge and server. */
    void restartApp() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                recreate();
            }
        });
    }

    void reloadPage() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                webView.reload();
            }
        });
    }

    /** Deliver a bridge callback to the page's WebShell._onResult. */
    void deliverResult(final int id, final JSONObject payload) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                String script = "window.WebShell&&WebShell._onResult("
                        + id + "," + payload.toString() + ")";
                webView.evaluateJavascript(script, null);
            }
        });
    }

    /** Deliver a local-server request to WebShell._onRequest. */
    void deliverRequest(final int id, final JSONObject request) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                String script = "window.WebShell&&WebShell._onRequest("
                        + id + "," + request.toString() + ")";
                webView.evaluateJavascript(script, null);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (fileChooserCallback != null) {
                fileChooserCallback.onReceiveValue(
                        WebChromeClient.FileChooserParams
                                .parseResult(resultCode, data));
                fileChooserCallback = null;
            }
            return;
        }
        takePersistableGrant(data);
        bridge.onActivityResult(requestCode, resultCode, data);
    }

    /** Keep URI grants the picker offered as persistable (e.g. OPEN_DOCUMENT). */
    private void takePersistableGrant(Intent data) {
        if (data == null || data.getData() == null) {
            return;
        }
        int flags = data.getFlags();
        if ((flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) == 0) {
            return;
        }
        int mode = flags & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            getContentResolver().takePersistableUriPermission(data.getData(), mode);
        } catch (SecurityException e) {
            Log.w("WebShell", "persistable URI grant refused", e);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    /**
     * The WebView only navigates local pages. http/https links open in
     * the external browser, so a remote site never sees the bridge.
     * Subresource loads (fetch, img, video) are not navigation and are
     * unaffected.
     */
    private class ShellWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return handleNavigation(request.getUrl());
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return handleNavigation(Uri.parse(url));
        }

        private boolean handleNavigation(Uri uri) {
            String scheme = uri.getScheme();
            if (scheme == null
                    || "file".equals(scheme)
                    || "data".equals(scheme)
                    || "blob".equals(scheme)
                    || "about".equals(scheme)) {
                return false;
            }
            try {
                Intent intent;
                if ("intent".equals(scheme)) {
                    intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME);
                } else {
                    intent = new Intent(Intent.ACTION_VIEW, uri);
                }
                startActivity(intent);
            } catch (Exception e) {
                Log.w("WebShell", "no app handles " + uri, e);
            }
            return true;
        }
    }
}
