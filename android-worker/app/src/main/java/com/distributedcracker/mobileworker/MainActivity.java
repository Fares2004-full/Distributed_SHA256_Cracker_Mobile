package com.distributedcracker.mobileworker;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    private EditText hostInput, portInput, threadsInput;
    private TextView statusText;
    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String message = intent.getStringExtra(WorkerService.EXTRA_STATUS);
            if (message != null) statusText.setText(message);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        buildScreen();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(WorkerService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(statusReceiver, filter);
    }

    @Override protected void onStop() {
        try { unregisterReceiver(statusReceiver); } catch (IllegalArgumentException ignored) { }
        super.onStop();
    }

    private void buildScreen() {
        int pad = dp(20);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, pad, pad, pad);
        content.setBackgroundColor(0xFFF4F6FA);

        TextView title = new TextView(this);
        title.setText("Distributed SHA-256\nAndroid Worker");
        title.setTextSize(25);
        title.setTextColor(0xFF17233B);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(0, 0, 0, dp(18));
        content.addView(title);

        content.addView(label("Coordinator IP address"));
        hostInput = field("Example: 192.168.1.20");
        content.addView(hostInput);
        content.addView(label("TCP port"));
        portInput = field("5000");
        portInput.setText("5000");
        content.addView(portInput);
        content.addView(label("CPU threads"));
        threadsInput = field("1");
        threadsInput.setText("1");
        content.addView(threadsInput);

        TextView hint = new TextView(this);
        hint.setText("Connect both phones to the same Wi-Fi as the Coordinator. Give each phone a different worker connection; no password or target hash is entered here—the Coordinator sends each task.");
        hint.setTextSize(14);
        hint.setTextColor(0xFF53627A);
        hint.setPadding(0, dp(12), 0, dp(16));
        content.addView(hint);

        Button start = new Button(this);
        start.setText("CONNECT AS WORKER");
        start.setOnClickListener(v -> startWorker());
        content.addView(start);

        Button stop = new Button(this);
        stop.setText("STOP WORKER");
        stop.setOnClickListener(v -> stopWorker());
        content.addView(stop);

        statusText = new TextView(this);
        statusText.setText("Status: disconnected");
        statusText.setTextSize(16);
        statusText.setTextColor(0xFF17233B);
        statusText.setPadding(0, dp(20), 0, 0);
        content.addView(statusText);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        setContentView(scroll);
    }

    private void startWorker() {
        String host = hostInput.getText().toString().trim();
        String portText = portInput.getText().toString().trim();
        String threadsText = threadsInput.getText().toString().trim();
        try {
            if (host.isEmpty()) throw new IllegalArgumentException("Enter the Coordinator IP address.");
            int port = Integer.parseInt(portText);
            int threads = Integer.parseInt(threadsText);
            if (port < 1 || port > 65535 || threads < 1 || threads > 16)
                throw new IllegalArgumentException("Port must be 1–65535 and threads must be 1–16.");
            Intent intent = new Intent(this, WorkerService.class);
            intent.setAction(WorkerService.ACTION_START);
            intent.putExtra(WorkerService.EXTRA_HOST, host);
            intent.putExtra(WorkerService.EXTRA_PORT, port);
            intent.putExtra(WorkerService.EXTRA_THREADS, threads);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
            statusText.setText("Status: starting connection to " + host + ":" + port);
        } catch (NumberFormatException ex) {
            statusText.setText("Enter a valid numeric port and thread count.");
        } catch (IllegalArgumentException ex) {
            statusText.setText(ex.getMessage());
        }
    }

    private void stopWorker() {
        Intent intent = new Intent(this, WorkerService.class);
        intent.setAction(WorkerService.ACTION_STOP);
        startService(intent);
        statusText.setText("Status: stop requested");
    }

    private TextView label(String value) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(14); t.setTextColor(0xFF33415C);
        t.setPadding(0, dp(8), 0, dp(4)); return t;
    }
    private EditText field(String hint) {
        EditText e = new EditText(this); e.setSingleLine(true); e.setTextSize(16); e.setHint(hint);
        e.setPadding(dp(12), dp(8), dp(12), dp(8)); return e;
    }
    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density + 0.5f); }
}
