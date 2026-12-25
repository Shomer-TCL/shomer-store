package com.shomer.test;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/**
 * One small app under several names for the emulator check of parental controls. It counts how often it was opened
 * (so lost data shows), puts up a notification and uses a little data. Asked with "page", it asks Settings for that
 * app's page, and with "sms" it opens that link inside its own task, as Contacts does. Under the Car app's name it also asks the Store what Car asks.
 */
public class Main extends Activity {
    private static final Uri STORE = Uri.parse("content://com.shomer.store.parental");
    private static final Binder TOKEN = new Binder();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SharedPreferences saved = getSharedPreferences("count", MODE_PRIVATE);
        int opened = saved.getInt("opened", 0) + 1;
        saved.edit().putInt("opened", opened).commit();
        TextView text = new TextView(this);
        text.setText(getPackageName() + " opened " + opened);
        setContentView(text);
        NotificationManager notes = getSystemService(NotificationManager.class);
        notes.createNotificationChannel(new NotificationChannel("test", "Test", NotificationManager.IMPORTANCE_DEFAULT));
        notes.notify(1, new Notification.Builder(this, "test").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Note from " + getPackageName()).build());
        Log.i("ShomerTest", getPackageName() + " opened " + opened);
        useData();
        car(getIntent());
        page(getIntent());
        sms(getIntent());
    }

    private void sms(Intent intent) {
        String link = intent.getStringExtra("sms");
        if (link == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse(link)));
            Log.i("ShomerTest", "sms link asked");
        } catch (Exception e) {
            Log.i("ShomerTest", "sms link: " + e);
        }
    }

    /** About 200 kB to the emulator's host, where nobody listens: enough for a row in Settings' Data usage. */
    private static void useData() {
        new Thread(() -> {
            try (java.net.DatagramSocket out = new java.net.DatagramSocket()) {
                java.net.InetAddress host = java.net.InetAddress.getByName("10.0.2.2");
                for (int i = 0; i < 200; i++) out.send(new java.net.DatagramPacket(new byte[1000], 1000, host, 9));
                Log.i("ShomerTest", "data sent");
            } catch (Exception e) {
                Log.i("ShomerTest", "no data sent: " + e);
            }
        }).start();
    }

    private void page(Intent intent) {
        String app = intent.getStringExtra("page");
        if (app != null) startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app, null)).setPackage("com.shomer.settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        car(intent);
        page(intent);
        sms(intent);
    }

    private void car(Intent intent) {
        String method = intent.getStringExtra("method");
        if (method == null) return;
        String app = intent.getStringExtra("app");
        String answer;
        try {
            Bundle extras = new Bundle();
            extras.putBinder("token", TOKEN);
            Bundle got = getContentResolver().call(STORE, method, app, extras);
            if (got != null) got.size();
            answer = String.valueOf(got);
            if ("car_open".equals(method)) {
                Intent open = getPackageManager().getLaunchIntentForPackage(app);
                answer += " start=" + (open != null);
                if (open != null) startActivity(open);
            }
        } catch (Exception e) {
            answer = e.toString();
        }
        Log.i("ShomerTest", "car " + intent.getStringExtra("id") + " " + method + " " + answer);
    }
}
