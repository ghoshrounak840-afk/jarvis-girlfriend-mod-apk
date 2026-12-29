package com.jarvis.girlfriend;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity implements TextToSpeech.OnInitListener {
    private static final int REQ_AUDIO = 1001;
    private static final int REQ_CAMERA = 1002;

    private WebView webView;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SpeechRecognizer speechRecognizer;
    private CameraManager cameraManager;
    private String torchCameraId = null;
    private boolean torchOn = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private String pendingSttLang = "bn-IN";
    private boolean pendingTorchOn = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        if (w != null) {
            w.setStatusBarColor(0xFF030B14);
            w.setNavigationBarColor(0xFF030B14);
        }

        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        findTorchCamera();

        tts = new TextToSpeech(this, this);

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF030B14);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String scheme = uri.getScheme();
                if (scheme == null) return false;
                if ("file".equalsIgnoreCase(scheme) || "about".equalsIgnoreCase(scheme)) {
                    return false;
                }
                openExternalUrl(uri.toString());
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                mainHandler.post(() -> {
                    try {
                        request.grant(request.getResources());
                    } catch (Exception ignored) {
                        request.deny();
                    }
                });
            }
        });

        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
    }

    private void findTorchCamera() {
        try {
            if (cameraManager == null) return;
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics cc = cameraManager.getCameraCharacteristics(id);
                Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(hasFlash) && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchCameraId = id;
                    return;
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true;
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    callJs("window.__jTtsStart && window.__jTtsStart();");
                }

                @Override
                public void onDone(String utteranceId) {
                    callJs("window.__jTtsEnd && window.__jTtsEnd();");
                }

                @Override
                public void onError(String utteranceId) {
                    callJs("window.__jTtsEnd && window.__jTtsEnd();");
                }
            });
        }
    }

    private void callJs(final String js) {
        mainHandler.post(() -> {
            if (webView != null) {
                webView.evaluateJavascript(js, null);
            }
        });
    }

    private String escapeJs(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("'", "\\'");
    }

    private void pickBestVoice(String lang, float pitch) {
        if (!ttsReady || tts == null) return;
        try {
            Locale target = "bn-IN".equals(lang) ? new Locale("bn", "IN") : new Locale("en", "IN");
            int avail = tts.isLanguageAvailable(target);
            if (avail == TextToSpeech.LANG_MISSING_DATA || avail == TextToSpeech.LANG_NOT_SUPPORTED) {
                if ("bn-IN".equals(lang)) {
                    Locale bnBd = new Locale("bn", "BD");
                    if (tts.isLanguageAvailable(bnBd) >= TextToSpeech.LANG_AVAILABLE) {
                        target = bnBd;
                    } else {
                        Locale hiIn = new Locale("hi", "IN");
                        if (tts.isLanguageAvailable(hiIn) >= TextToSpeech.LANG_AVAILABLE) {
                            target = hiIn;
                        } else {
                            target = new Locale("en", "IN");
                        }
                    }
                } else {
                    target = Locale.US;
                }
            }
            tts.setLanguage(target);

            // Try to pick a female-sounding voice when pitch >= 1.12 (Girlfriend Mode!)
            boolean preferFemale = pitch >= 1.12f;
            Set<Voice> voices = tts.getVoices();
            if (voices != null && !voices.isEmpty()) {
                Voice fallback = null;
                for (Voice v : voices) {
                    if (v.getLocale() == null) continue;
                    if (!v.getLocale().getLanguage().equalsIgnoreCase(target.getLanguage())) continue;
                    if (fallback == null) fallback = v;
                    String name = v.getName() == null ? "" : v.getName().toLowerCase(Locale.ROOT);
                    if (preferFemale && (name.contains("female") || name.contains("-b") || name.contains("-c") || name.contains("sfg") || name.contains("bnf") || name.contains("bng"))) {
                        tts.setVoice(v);
                        return;
                    }
                    if (!preferFemale && (name.contains("male") || name.contains("-d") || name.contains("bnm"))) {
                        tts.setVoice(v);
                        return;
                    }
                }
                if (fallback != null) {
                    tts.setVoice(fallback);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void openExternalUrl(String url) {
        if (url == null || url.trim().isEmpty()) return;
        mainHandler.post(() -> {
            try {
                Intent intent;
                if (url.startsWith("tel:")) {
                    intent = new Intent(Intent.ACTION_DIAL, Uri.parse(url));
                } else if (url.startsWith("mailto:")) {
                    intent = new Intent(Intent.ACTION_SENDTO, Uri.parse(url));
                } else {
                    intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "অ্যাপটি খোলা যাচ্ছে না", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private boolean applyTorch(boolean on) {
        if (cameraManager == null || torchCameraId == null) {
            findTorchCamera();
            if (torchCameraId == null) return false;
        }
        try {
            cameraManager.setTorchMode(torchCameraId, on);
            torchOn = on;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void beginListening(String lang) {
        mainHandler.post(() -> {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                callJs("window.__jSttError && window.__jSttError('unavailable');");
                return;
            }
            if (speechRecognizer != null) {
                try {
                    speechRecognizer.destroy();
                } catch (Exception ignored) {
                }
                speechRecognizer = null;
            }
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {}

                @Override
                public void onBeginningOfSpeech() {}

                @Override
                public void onRmsChanged(float rmsdB) {}

                @Override
                public void onBufferReceived(byte[] buffer) {}

                @Override
                public void onEndOfSpeech() {}

                @Override
                public void onError(int error) {
                    callJs("window.__jSttError && window.__jSttError('err_" + error + "');");
                }

                @Override
                public void onResults(Bundle results) {
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = (list != null && !list.isEmpty()) ? list.get(0) : "";
                    callJs("window.__jSttFinal && window.__jSttFinal(\"" + escapeJs(text) + "\");");
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = (list != null && !list.isEmpty()) ? list.get(0) : "";
                    if (!text.isEmpty()) {
                        callJs("window.__jSttInterim && window.__jSttInterim(\"" + escapeJs(text) + "\");");
                    }
                }

                @Override
                public void onEvent(int eventType, Bundle params) {}
            });

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, (lang != null && !lang.isEmpty()) ? lang : "bn-IN");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);

            try {
                speechRecognizer.startListening(intent);
            } catch (Exception e) {
                callJs("window.__jSttError && window.__jSttError('start_fail');");
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                beginListening(pendingSttLang);
            } else {
                callJs("window.__jSttError && window.__jSttError('perm');");
            }
        } else if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                applyTorch(pendingTorchOn);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (torchOn) {
            applyTorch(false);
        }
        if (speechRecognizer != null) {
            try {
                speechRecognizer.destroy();
            } catch (Exception ignored) {
            }
            speechRecognizer = null;
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    public class AndroidBridge {
        @JavascriptInterface
        public void speak(final String text, final String lang, final float pitch, final float rate, final float volume) {
            mainHandler.post(() -> {
                if (!ttsReady || tts == null || text == null || text.trim().isEmpty()) {
                    callJs("window.__jTtsEnd && window.__jTtsEnd();");
                    return;
                }
                try {
                    pickBestVoice(lang, pitch);
                    float safePitch = Math.max(0.35f, Math.min(2.0f, pitch));
                    float safeRate = Math.max(0.45f, Math.min(2.0f, rate));
                    tts.setPitch(safePitch);
                    tts.setSpeechRate(safeRate);
                    Bundle params = new Bundle();
                    params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, Math.max(0f, Math.min(1f, volume)));
                    String uid = UUID.randomUUID().toString();
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, uid);
                } catch (Exception e) {
                    callJs("window.__jTtsEnd && window.__jTtsEnd();");
                }
            });
        }

        @JavascriptInterface
        public void stopSpeak() {
            mainHandler.post(() -> {
                if (tts != null) {
                    try {
                        tts.stop();
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void startListening(final String lang) {
            pendingSttLang = (lang != null && !lang.isEmpty()) ? lang : "bn-IN";
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                mainHandler.post(() -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO));
                return;
            }
            beginListening(pendingSttLang);
        }

        @JavascriptInterface
        public void stopListening() {
            mainHandler.post(() -> {
                if (speechRecognizer != null) {
                    try {
                        speechRecognizer.stopListening();
                        speechRecognizer.cancel();
                    } catch (Exception ignored) {
                    }
                }
                callJs("window.__jSttEnd && window.__jSttEnd();");
            });
        }

        @JavascriptInterface
        public boolean setTorch(final boolean on) {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                pendingTorchOn = on;
                mainHandler.post(() -> requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA));
                return false;
            }
            return applyTorch(on);
        }

        @JavascriptInterface
        public void vibrate(final String patternJson) {
            mainHandler.post(() -> {
                try {
                    Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                    if (v == null || !v.hasVibrator()) return;
                    JSONArray arr = new JSONArray(patternJson);
                    long[] timings = new long[arr.length() + 1];
                    timings[0] = 0;
                    for (int i = 0; i < arr.length(); i++) {
                        timings[i + 1] = Math.max(20L, arr.optLong(i, 150L));
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        v.vibrate(VibrationEffect.createWaveform(timings, -1));
                    } else {
                        v.vibrate(timings, -1);
                    }
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public String getBattery() {
            try {
                IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                Intent batteryStatus = registerReceiver(null, filter);
                if (batteryStatus == null) return "{\"level\":-1,\"charging\":false}";
                int level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                int status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                int pct = (level >= 0 && scale > 0) ? Math.round((level * 100f) / scale) : -1;
                JSONObject obj = new JSONObject();
                obj.put("level", pct);
                obj.put("charging", charging);
                return obj.toString();
            } catch (Exception e) {
                return "{\"level\":-1,\"charging\":false}";
            }
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            openExternalUrl(url);
        }
    }
}
