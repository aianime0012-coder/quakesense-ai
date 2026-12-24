package com.quakesense.ai;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import org.json.JSONObject;

public class MainActivity extends Activity implements SensorEventListener, LocationListener {
    private static final String APP_URL = "file:///android_asset/index.html";
    private static final int REQ_LOC = 1001;
    private static final int REQ_FILE = 1002;

    private WebView webView;
    private SensorManager sensorManager;
    private Sensor accelerometer;
    private LocationManager locationManager;
    private ValueCallback<Uri[]> filePathCallback;
    private ToneGenerator activeToneGenerator;
    private Vibrator activeVibrator;

    private volatile double lastLat = 0.0;
    private volatile double lastLon = 0.0;
    private volatile boolean hasLocation = false;
    private volatile boolean sensorEnabled = false;
    private volatile boolean pageLoaded = false;
    private double lastPushedLat = 0.0;
    private double lastPushedLon = 0.0;
    private boolean hasPushedLocation = false;
    private boolean permissionPromptedThisSession = false;
    private long lastSensorPushMs = 0L;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1003);
        }
        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri != null && !"file".equalsIgnoreCase(uri.getScheme())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                if (hasLocation) {
                    pushLocationToJs(lastLat, lastLon);
                }
                handleAlarmIntent(getIntent());
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(
                    String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public boolean onShowFileChooser(
                    WebView webView,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams fileChooserParams) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                try {
                    startActivityForResult(intent, REQ_FILE);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);

        requestLocationAndStart(false);
        webView.loadUrl(APP_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAlarmIntent(intent);
    }

    private void handleAlarmIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(SeismicMonitorService.EXTRA_ALARM_TRIGGERED, false)) {
            final String msg = intent.getStringExtra(SeismicMonitorService.EXTRA_ALARM_MSG);
            intent.removeExtra(SeismicMonitorService.EXTRA_ALARM_TRIGGERED);
            if (webView != null) {
                final String safeMsg = (msg != null ? msg : "Earthquake shaking detected!").replace("'", "\\'");
                webView.post(new Runnable() {
                    @Override
                    public void run() {
                        if (webView != null) {
                            webView.evaluateJavascript(
                                    "if(window.triggerEmergencyUi){window.triggerEmergencyUi('EARTHQUAKE SHAKING DETECTED','" + safeMsg + "');}",
                                    null);
                        }
                    }
                });
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationAndStart(boolean userInitiated) {
        if (!hasLocationPermission()) {
            if (!userInitiated && permissionPromptedThisSession) {
                return;
            }
            permissionPromptedThisSession = true;
            requestPermissions(
                    new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    },
                    REQ_LOC
            );
            return;
        }
        startLocationUpdates();
    }

    @SuppressLint("MissingPermission")
    private void startLocationUpdates() {
        if (locationManager == null || !hasLocationPermission()) return;
        try {
            Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last == null) {
                last = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            }
            if (last == null) {
                last = locationManager.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER);
            }
            if (last != null) {
                onLocationChanged(last);
            }
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 15000L, 100f, this);
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 15000L, 200f, this);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOC && hasLocationPermission()) {
            startLocationUpdates();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasLocationPermission()) {
            startLocationUpdates();
        }
        if (SeismicMonitorService.isRunning != sensorEnabled) {
            sensorEnabled = SeismicMonitorService.isRunning;
        }
        if (sensorEnabled && sensorManager != null && accelerometer != null) {
            sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        }
        if (pageLoaded && webView != null) {
            webView.post(new Runnable() {
                @Override
                public void run() {
                    if (webView != null) {
                        webView.evaluateJavascript(
                                "if(window.syncScheduleAndSensor){window.syncScheduleAndSensor();}",
                                null);
                    }
                }
            });
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (locationManager != null) {
            locationManager.removeUpdates(this);
        }
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
    }

    @Override
    protected void onDestroy() {
        stopAlertHardware();
        if (locationManager != null) {
            locationManager.removeUpdates(this);
        }
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private void stopAlertHardware() {
        try {
            if (activeVibrator != null) {
                activeVibrator.cancel();
            }
        } catch (Exception ignored) {
        }
        try {
            if (activeToneGenerator != null) {
                activeToneGenerator.stopTone();
                activeToneGenerator.release();
            }
        } catch (Exception ignored) {
        } finally {
            activeToneGenerator = null;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!sensorEnabled || event.sensor.getType() != Sensor.TYPE_ACCELEROMETER || webView == null) return;
        final long ts = System.currentTimeMillis();
        if (ts - lastSensorPushMs < 40L) return;
        lastSensorPushMs = ts;
        final float x = event.values[0];
        final float y = event.values[1];
        final float z = event.values[2];
        webView.post(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "if(window.onNativeAccel){window.onNativeAccel(" + ts + "," + x + "," + y + "," + z + ");}",
                            null
                    );
                }
            }
        });
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    public void onLocationChanged(Location location) {
        final double lat = location.getLatitude();
        final double lon = location.getLongitude();
        lastLat = lat;
        lastLon = lon;
        hasLocation = true;

        if (!pageLoaded) return;
        if (hasPushedLocation) {
            float[] results = new float[1];
            Location.distanceBetween(lastPushedLat, lastPushedLon, lat, lon, results);
            if (results[0] < 500f) return;
        }
        pushLocationToJs(lat, lon);
    }

    private void pushLocationToJs(final double lat, final double lon) {
        lastPushedLat = lat;
        lastPushedLon = lon;
        hasPushedLocation = true;
        if (webView != null) {
            webView.post(new Runnable() {
                @Override
                public void run() {
                    if (webView != null) {
                        webView.evaluateJavascript(
                                "if(window.onNativeLocation){window.onNativeLocation(" + lat + "," + lon + ");}",
                                null
                        );
                    }
                }
            });
        }
    }

    @Override
    public void onProviderEnabled(String provider) {}

    @Override
    public void onProviderDisabled(String provider) {}

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {}

    public class AndroidBridge {
        @JavascriptInterface
        public boolean hasLocation() {
            return hasLocation;
        }

        @JavascriptInterface
        public double getLat() {
            return lastLat;
        }

        @JavascriptInterface
        public double getLon() {
            return lastLon;
        }

        @JavascriptInterface
        public boolean hasAccelerometer() {
            return accelerometer != null;
        }

        @JavascriptInterface
        public boolean isSensorServiceRunning() {
            return SeismicMonitorService.isRunning;
        }

        @JavascriptInterface
        public void setSensorSchedule(
                final boolean enabled,
                final int startHour,
                final int startMin,
                final int endHour,
                final int endMin,
                final double gravity,
                final double minG) {
            ScheduleReceiver.saveAndSchedule(
                    MainActivity.this, enabled, startHour, startMin, endHour, endMin, gravity, minG);
        }

        @JavascriptInterface
        public String getDeviceSpecs() {
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                if (am != null) {
                    am.getMemoryInfo(mi);
                }
                double ramGb = Math.round((mi.totalMem / (1024.0 * 1024.0 * 1024.0)) * 10.0) / 10.0;
                int cores = Runtime.getRuntime().availableProcessors();
                String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                        ? Build.SUPPORTED_ABIS[0] : "unknown";
                String device = Build.MANUFACTURER + " " + Build.MODEL;
                JSONObject obj = new JSONObject();
                obj.put("ramGb", ramGb);
                obj.put("cores", cores);
                obj.put("abi", abi);
                obj.put("device", device);
                return obj.toString();
            } catch (Exception e) {
                return "{\"ramGb\":4.0,\"cores\":4,\"abi\":\"arm64-v8a\",\"device\":\"Android\"}";
            }
        }

        @JavascriptInterface
        public String downloadModelFile(String urlStr, String fileName) {
            try {
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) return "DownloadManager unavailable";
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(urlStr));
                req.setTitle("QuakeSense AI: " + fileName);
                req.setDescription("Downloading local AI model...");
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                dm.enqueue(req);
                return "OK";
            } catch (Exception e) {
                return e.getMessage() != null ? e.getMessage() : "Download failed";
            }
        }

        @JavascriptInterface
        public void requestLocationNow() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    hasPushedLocation = false;
                    requestLocationAndStart(true);
                    if (hasLocation) {
                        pushLocationToJs(lastLat, lastLon);
                    }
                }
            });
        }

        @JavascriptInterface
        public void triggerEmergencyAlert() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    stopAlertHardware();
                    try {
                        activeVibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                        if (activeVibrator != null && activeVibrator.hasVibrator()) {
                            long[] pattern = new long[]{0, 400, 150, 400, 150, 600};
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                activeVibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
                            } else {
                                activeVibrator.vibrate(pattern, 0);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                    try {
                        activeToneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 90);
                        activeToneGenerator.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, -1);
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void stopEmergencyAlert() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    stopAlertHardware();
                    Intent stopAlarm = new Intent(MainActivity.this, SeismicMonitorService.class);
                    stopAlarm.setAction(SeismicMonitorService.ACTION_STOP_ALARM);
                    startService(stopAlarm);
                }
            });
        }

        @JavascriptInterface
        public void setSensorEnabled(final boolean enabled) {
            setSensorEnabledWithCal(enabled, 9.80665, 0.008);
        }

        @JavascriptInterface
        public void setSensorEnabledWithCal(final boolean enabled, final double gravity, final double minG) {
            sensorEnabled = enabled;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent svc = new Intent(MainActivity.this, SeismicMonitorService.class);
                    if (enabled) {
                        svc.setAction(SeismicMonitorService.ACTION_START);
                        svc.putExtra(SeismicMonitorService.EXTRA_GRAVITY, gravity);
                        svc.putExtra(SeismicMonitorService.EXTRA_MIN_G, minG);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(svc);
                        } else {
                            startService(svc);
                        }
                        if (sensorManager != null && accelerometer != null) {
                            sensorManager.registerListener(
                                    MainActivity.this, accelerometer, SensorManager.SENSOR_DELAY_GAME);
                        }
                    } else {
                        svc.setAction(SeismicMonitorService.ACTION_STOP);
                        startService(svc);
                        if (sensorManager != null) {
                            sensorManager.unregisterListener(MainActivity.this);
                        }
                    }
                }
            });
        }

        @JavascriptInterface
        public String httpGet(String urlStr, String apiKey) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", "QuakeSenseAI/1.0");
                if (apiKey != null && !apiKey.trim().isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                    conn.setRequestProperty("X-API-Key", apiKey.trim());
                }
                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (is != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    br.close();
                }
                JSONObject res = new JSONObject();
                res.put("ok", code >= 200 && code < 300);
                res.put("status", code);
                res.put("body", sb.toString());
                return res.toString();
            } catch (Exception e) {
                try {
                    JSONObject err = new JSONObject();
                    err.put("ok", false);
                    err.put("status", 0);
                    err.put("body", e.getMessage() != null ? e.getMessage() : "Connection failed");
                    return err.toString();
                } catch (Exception ignored) {
                    return "{\"ok\":false,\"status\":0,\"body\":\"Error\"}";
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        @JavascriptInterface
        public String httpPost(String urlStr, String headersJson, String bodyStr) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");
                if (headersJson != null && !headersJson.trim().isEmpty()) {
                    JSONObject hdrs = new JSONObject(headersJson);
                    Iterator<String> keys = hdrs.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        conn.setRequestProperty(k, hdrs.optString(k, ""));
                    }
                }
                byte[] outBytes = (bodyStr != null ? bodyStr : "{}").getBytes("UTF-8");
                OutputStream os = conn.getOutputStream();
                os.write(outBytes);
                os.flush();
                os.close();

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (is != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    br.close();
                }
                JSONObject res = new JSONObject();
                res.put("ok", code >= 200 && code < 300);
                res.put("status", code);
                res.put("body", sb.toString());
                return res.toString();
            } catch (Exception e) {
                try {
                    JSONObject err = new JSONObject();
                    err.put("ok", false);
                    err.put("status", 0);
                    err.put("body", e.getMessage() != null ? e.getMessage() : "Connection failed");
                    return err.toString();
                } catch (Exception ignored) {
                    return "{\"ok\":false,\"status\":0,\"body\":\"Error\"}";
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
    }
}
