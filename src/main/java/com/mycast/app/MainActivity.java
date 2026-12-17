package com.mycast.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public class MainActivity extends Activity {
    private static final int REQUEST_MEDIA_PROJECTION = 1;
    private MediaProjectionManager projectionManager;
    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(60, 100, 60, 60);

        statusText = new TextView(this);
        statusText.setTextSize(18);
        statusText.setText("1. Turn ON Hotspot\n2. Connect Tablet to Hotspot\n3. Press Start below\n\nLink: http://" + getLocalIpAddress() + ":8080");

        Button startBtn = new Button(this);
        startBtn.setText("Start Screen & Audio Cast");
        startBtn.setOnClickListener(v -> startCasting());

        Button stopBtn = new Button(this);
        stopBtn.setText("Stop Cast");
        stopBtn.setOnClickListener(v -> {
            stopService(new Intent(this, CastService.class));
            statusText.setText("Casting Stopped.");
        });

        layout.addView(statusText);
        layout.addView(startBtn);
        layout.addView(stopBtn);
        setContentView(layout);

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 100);
        }

        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
    }

    private void startCasting() {
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_MEDIA_PROJECTION && resultCode == RESULT_OK) {
            Intent serviceIntent = new Intent(this, CastService.class);
            serviceIntent.putExtra("CODE", resultCode);
            serviceIntent.putExtra("DATA", data);
            startForegroundService(serviceIntent);
            statusText.setText("LIVE! Open this link on Tablet Chrome:\n\nhttp://" + getLocalIpAddress() + ":8080");
        }
    }

    private String getLocalIpAddress() {
        try {
            for (NetworkInterface intf : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return "192.168.43.1";
    }
                                    }
      
