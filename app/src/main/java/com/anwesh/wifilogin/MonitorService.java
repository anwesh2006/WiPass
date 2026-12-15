package com.anwesh.wifilogin;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.net.HttpURLConnection;
import java.net.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MonitorService extends Service {
    static final String CHECK = "com.anwesh.wifilogin.CHECK";
    private static final String STOP = "com.anwesh.wifilogin.STOP";
    private static final String CHANNEL = "wifi_monitor";
    private static final int NOTIFICATION_ID = 1;

    static String status = "Monitoring is off.";
    static boolean running;
    static Runnable observer;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<Network, NetworkCapabilities> networks = new LinkedHashMap<>();
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback callback;
    private List<Profile> profiles;
    private Network selected;
    private Profile selectedProfile;
    private boolean attempted;
    private boolean validated;
    private boolean captive;
    private Future<?> task;
    private long generation;
    private boolean keepStatusOnStop;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) {
            if (CHECK.equals(action) && task == null) {
                attempted = false;
                evaluate(true);
            }
            return START_NOT_STICKY;
        }

        var notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Wi‑Fi monitoring", NotificationManager.IMPORTANCE_LOW));
        running = true;
        status = "Waiting for a saved Wi‑Fi network.";
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            profiles = new ProfileStore(this).load();
            if (profiles.isEmpty()) throw new IllegalStateException("No profiles");

            connectivity = getSystemService(ConnectivityManager.class);
            var listener = new ConnectivityManager.NetworkCallback(
                    ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                    networks.put(network, capabilities);
                    evaluate(false);
                }

                @Override public void onLost(Network network) {
                    networks.remove(network);
                    evaluate(false);
                }
            };
            var request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            connectivity.registerNetworkCallback(request, listener, main);
            callback = listener;
            notifyObserver();
        } catch (Exception failure) {
            keepStatusOnStop = true;
            publish("Could not start monitoring. Check saved profiles and precise location access.");
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void evaluate(boolean manual) {
        Network matchingNetwork = null;
        Profile matchingProfile = null;
        String matchingSsid = null;
        NetworkCapabilities caps = null;
        boolean unknownSsid = false;

        for (var entry : networks.entrySet()) {
            var info = entry.getValue().getTransportInfo();
            String ssid = info instanceof WifiInfo wifi ? wifi.getSSID() : null;
            if (ssid == null || ssid.equals("<unknown ssid>")) {
                unknownSsid = true;
                continue;
            }
            if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                ssid = ssid.substring(1, ssid.length() - 1);
            }

            Profile match = Profile.select(profiles, ssid);
            if (match == null || (matchingNetwork != null && !entry.getKey().equals(selected))) continue;
            matchingNetwork = entry.getKey();
            matchingProfile = match;
            matchingSsid = ssid;
            caps = entry.getValue();
            if (matchingNetwork.equals(selected)) break;
        }

        if (matchingNetwork == null) {
            resetAttempt();
            selected = null;
            selectedProfile = null;
            publish(unknownSsid ? "Android hid the Wi‑Fi name. Check precise location and Location settings."
                    : "Waiting for a saved Wi‑Fi network.");
            return;
        }

        boolean isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean isCaptive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL);
        if (!matchingNetwork.equals(selected) || matchingProfile != selectedProfile
                || validated != isValidated || (!captive && isCaptive)) {
            resetAttempt();
        }
        selected = matchingNetwork;
        selectedProfile = matchingProfile;
        validated = isValidated;
        captive = isCaptive;
        if (validated) {
            publish(matchingSsid + " · Internet connected.");
        } else if (!attempted && task == null) {
            if (isCaptive || manual) {
                attempt(matchingNetwork, matchingProfile, matchingSsid, isCaptive);
            } else {
                publish(matchingSsid + " · Waiting for Android to detect a sign-in portal.");
            }
        }
    }

    private void attempt(Network network, Profile profile, String ssid, boolean isCaptive) {
        attempted = true;
        long currentGeneration = generation;
        publish(ssid + " · Checking sign-in…");
        task = worker.submit(() -> {
            PortalClient.Result result = new PortalClient(uri ->
                    (HttpURLConnection) network.openConnection(uri.toURL(), Proxy.NO_PROXY))
                    .signIn(profile, isCaptive);
            main.post(() -> {
                if (generation != currentGeneration) return;
                task = null;
                publish(ssid + " · " + result.message);
            });
        });
    }

    private void resetAttempt() {
        generation++;
        if (task != null) task.cancel(true);
        task = null;
        attempted = false;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, MonitorService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_wifi)
                .setContentTitle("WiPass")
                .setContentText(status)
                .setStyle(new Notification.BigTextStyle().bigText(status))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop monitoring", stop).build())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
    }

    private void publish(String value) {
        if (value.equals(status)) return;
        status = value;
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
        notifyObserver();
    }

    private void notifyObserver() {
        if (observer != null) observer.run();
    }

    @Override public void onDestroy() {
        if (callback != null) connectivity.unregisterNetworkCallback(callback);
        resetAttempt();
        worker.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        running = false;
        if (!keepStatusOnStop) status = "Monitoring is off.";
        notifyObserver();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
