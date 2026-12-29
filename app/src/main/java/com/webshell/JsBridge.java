package com.webshell;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.util.SparseIntArray;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Native side of the bridge, exposed to the page as WebShellNative.
 * The friendly Promise API lives in webshell.js; this class only takes
 * a callback id plus a JSON intent and reports back through
 * MainActivity.deliverResult. Methods run on the JS bridge thread.
 */
public class JsBridge {
    private final MainActivity activity;
    private final SparseIntArray pendingResults = new SparseIntArray();
    private final AtomicInteger nextRequestCode = new AtomicInteger(1000);

    private final LocalServer server;

    JsBridge(final MainActivity activity) {
        this.activity = activity;
        this.server = new LocalServer(new LocalServer.RequestSink() {
            @Override
            public void onRequest(int id, JSONObject request) {
                activity.deliverRequest(id, request);
            }
        });
    }

    /** Starts the local server; returns its base URL. */
    @JavascriptInterface
    public String startServer() {
        return server.start();
    }

    @JavascriptInterface
    public void stopServer() {
        server.stop();
    }

    /** Answers a local-server request; see LocalServer.respond. */
    @JavascriptInterface
    public void respond(int id, String specJson) {
        try {
            server.respond(id, new JSONObject(specJson));
        } catch (JSONException e) {
            server.respond(id, new JSONObject());
        }
    }

    @JavascriptInterface
    public void startActivity(int id, String intentJson) {
        launch(id, intentJson, false);
    }

    @JavascriptInterface
    public void startActivityForResult(int id, String intentJson) {
        launch(id, intentJson, true);
    }

    @JavascriptInterface
    public void toast(final String message) {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void reload() {
        activity.reloadPage();
    }

    @JavascriptInterface
    public String getSharedDir() {
        return activity.sharedDir().getAbsolutePath();
    }

    private void launch(final int id, String intentJson, final boolean forResult) {
        final Intent intent;
        try {
            JSONObject spec = new JSONObject(intentJson);
            Intent built = IntentCodec.fromJson(spec);
            if (spec.has("chooser")) {
                String title = spec.optString("chooser", null);
                built = Intent.createChooser(built, title);
            }
            intent = built;
        } catch (JSONException e) {
            deliverError(id, "invalid intent: " + e.getMessage());
            return;
        }

        final int requestCode = forResult ? allocateRequestCode(id) : -1;
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (forResult) {
                        activity.startActivityForResult(intent, requestCode);
                    } else {
                        activity.startActivity(intent);
                        deliverOk(id, new JSONObject());
                    }
                } catch (ActivityNotFoundException e) {
                    forgetRequestCode(requestCode);
                    deliverError(id, "no activity found for intent: " + e.getMessage());
                } catch (RuntimeException e) {
                    forgetRequestCode(requestCode);
                    deliverError(id, String.valueOf(e.getMessage()));
                }
            }
        });
    }

    /** Called by MainActivity for every activity result. */
    void onActivityResult(int requestCode, int resultCode, Intent data) {
        int id;
        synchronized (pendingResults) {
            id = pendingResults.get(requestCode, -1);
            if (id != -1) {
                pendingResults.delete(requestCode);
            }
        }
        if (id == -1) {
            return;
        }
        try {
            deliverOk(id, IntentCodec.resultToJson(resultCode, data));
        } catch (JSONException e) {
            deliverError(id, "could not encode result: " + e.getMessage());
        }
    }

    private int allocateRequestCode(int id) {
        synchronized (pendingResults) {
            int code;
            do {
                code = nextRequestCode.getAndIncrement();
                if (code >= 60000) {
                    nextRequestCode.set(1000);
                    code = nextRequestCode.getAndIncrement();
                }
            } while (pendingResults.indexOfKey(code) >= 0);
            pendingResults.put(code, id);
            return code;
        }
    }

    private void forgetRequestCode(int requestCode) {
        if (requestCode == -1) {
            return;
        }
        synchronized (pendingResults) {
            pendingResults.delete(requestCode);
        }
    }

    private void deliverOk(int id, JSONObject value) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("ok", true);
            payload.put("value", value);
            activity.deliverResult(id, payload);
        } catch (JSONException ignored) {
            // Encoding a payload we just built cannot realistically fail.
        }
    }

    private void deliverError(int id, String message) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("ok", false);
            payload.put("error", message);
            activity.deliverResult(id, payload);
        } catch (JSONException ignored) {
        }
    }
}
