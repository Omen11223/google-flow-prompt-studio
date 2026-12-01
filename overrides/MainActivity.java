package com.mmproduction.flowstudio;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URI;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private ValueCallback<Uri[]> filePathCallback;
    private WebView webView;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new WorkerBridge(), "AndroidBridge");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (MainActivity.this.filePathCallback != null) MainActivity.this.filePathCallback.onReceiveValue(null);
                MainActivity.this.filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                try {
                    startActivityForResult(Intent.createChooser(intent, "Pilih foto produk"), FILE_CHOOSER_REQUEST);
                } catch (Exception e) {
                    MainActivity.this.filePathCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });
        setContentView(webView);
        loadBundledPageWithHttpsOrigin();
    }

    // Jalankan jaringan di thread latar belakang agar layar aplikasi tidak membeku.
    public class WorkerBridge {
        @JavascriptInterface
        public void requestAsync(String requestJson) {
            new Thread(() -> {
                String result;
                String address = "";
                String method = "POST";
                String body = "{}";
                String callbackId = "";
                String apiKey = "";
                try {
                    JSONObject request = new JSONObject(requestJson);
                    address = request.optString("address", "");
                    method = request.optString("method", "POST");
                    body = request.optString("body", "{}");
                    callbackId = request.optString("callbackId", "");
                    apiKey = request.optString("apiKey", "");
                    result = performRequest(address, method, body, apiKey);
                } catch (Exception e) {
                    try { JSONObject error = new JSONObject(); error.put("transportError", e.getMessage()); result = error.toString(); }
                    catch (Exception ignored) { result = "{\"transportError\":\"Permintaan Android tidak valid\"}"; }
                }
                final String callbackIdFinal = callbackId;
                final String resultFinal = result;
                WebView target = webView;
                if (target != null) {
                    target.post(() -> {
                        if (webView != null) {
                            String script = "window.onAndroidWorkerResponse("
                                    + JSONObject.quote(callbackIdFinal) + ","
                                    + JSONObject.quote(resultFinal) + ");";
                            webView.evaluateJavascript(script, null);
                        }
                    });
                }
            }).start();
        }
    }

    private String performRequest(String address, String method, String body, String apiKey) {
        HttpURLConnection connection = null;
        String stage = "menyiapkan alamat layanan";
        try {
            URI uri = new URI(address);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !("generativelanguage.googleapis.com".equalsIgnoreCase(uri.getHost())
                    || "google-flow-gemini-api.masbroow53.workers.dev".equalsIgnoreCase(uri.getHost()))) {
                throw new Exception("Alamat layanan Gemini tidak diizinkan.");
            }
            if (!"GET".equals(method) && !"POST".equals(method)) throw new Exception("Metode permintaan tidak diizinkan.");
            stage = "membuka koneksi ke Google";
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(70000);
            connection.setRequestProperty("Accept", "application/json");
            if ("generativelanguage.googleapis.com".equalsIgnoreCase(uri.getHost())) {
                connection.setRequestProperty("Api-Revision", "2026-05-20");
            }
            if ("generativelanguage.googleapis.com".equalsIgnoreCase(uri.getHost())) {
                if (apiKey == null || apiKey.trim().isEmpty()) throw new Exception("API Key Gemini belum diisi.");
                connection.setRequestProperty("x-goog-api-key", apiKey.trim());
            }
            if ("POST".equals(method)) {
                stage = "mengirim data permintaan";
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] data = (body == null ? "{}" : body).getBytes("UTF-8");
                connection.getOutputStream().write(data);
                connection.getOutputStream().close();
            }
            stage = "menunggu balasan server Google";
            int status = connection.getResponseCode();
            stage = "membaca balasan server Google (HTTP " + status + ")";
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            StringBuilder response = new StringBuilder();
            if (stream != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
                String line;
                while ((line = reader.readLine()) != null) response.append(line);
                reader.close();
            }
            JSONObject result = new JSONObject();
            result.put("status", status);
            result.put("body", response.toString());
            return result.toString();
        } catch (Exception e) {
            try {
                JSONObject result = new JSONObject();
                result.put("transportError", "Gagal saat " + stage + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                return result.toString();
            } catch (Exception ignored) {
                return "{\"transportError\":\"Kesalahan jaringan Android\"}";
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void loadBundledPageWithHttpsOrigin() {
        try (InputStream input = getAssets().open("index.html");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            String html = output.toString("UTF-8");
            webView.loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "UTF-8", null);
        } catch (Exception e) {
            webView.loadData("<html><body style='font-family:sans-serif;padding:24px'>Gagal membuka aplikasi: "
                    + e.getMessage() + "</body></html>", "text/html", "UTF-8");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (filePathCallback != null) {
                Uri[] results = null;
                if (resultCode == Activity.RESULT_OK && data != null) {
                    if (data.getClipData() != null) {
                        int count = data.getClipData().getItemCount();
                        results = new Uri[count];
                        for (int i = 0; i < count; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                    } else if (data.getData() != null) results = new Uri[]{data.getData()};
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}