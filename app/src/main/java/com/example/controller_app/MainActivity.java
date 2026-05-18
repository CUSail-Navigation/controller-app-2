package com.example.controller_app;

import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

public class MainActivity extends AppCompatActivity {

    private TextView rudderValueText;
    private TextView sailValueText;
    private TextView packetText;
    private SeekBar rudderSeek;
    private SeekBar sailSeek;
    private SwitchCompat enableSwitch;
    private BleManager bleManager;

    private int rudderDeg = 0;
    private int sailDeg = 0;
    private int enableBit = 0;

    private TextView statusText;
    private Button connectButton;
    private ActivityResultLauncher<String[]> btPermLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText      = findViewById(R.id.statusText);
        connectButton   = findViewById(R.id.connectButton);
        rudderValueText = findViewById(R.id.rudderValueText);
        sailValueText   = findViewById(R.id.sailValueText);
        packetText      = findViewById(R.id.packetText);
        rudderSeek      = findViewById(R.id.rudderSeek);
        sailSeek        = findViewById(R.id.sailSeek);
        enableSwitch    = findViewById(R.id.enableSwitch);

        bleManager = new BleManager(this);
        bleManager.setStateListener(newState ->
                runOnUiThread(() -> statusText.setText("Status: " + newState))
        );

        btPermLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> {
                    Boolean scanGranted = result.getOrDefault(
                            Manifest.permission.BLUETOOTH_SCAN, false);
                    Boolean connectGranted = result.getOrDefault(
                            Manifest.permission.BLUETOOTH_CONNECT, false);

                    if (scanGranted && connectGranted) {
                        statusText.setText("Status: Starting scan...");
                        bleManager.startScan();
                    } else {
                        statusText.setText("Status: Permission Denied");
                    }
                }
        );

        connectButton.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                btPermLauncher.launch(new String[]{
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT
                });
            } else {
                statusText.setText("Status: Starting scan...");
                bleManager.startScan();
            }
        });

        rudderDeg = rudderSeek.getProgress() - 45;
        sailDeg   = sailSeek.getProgress();
        enableBit = enableSwitch.isChecked() ? 1 : 0;

        enableSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            enableBit = isChecked ? 1 : 0;
            sendControl(rudderDeg, sailDeg, enableBit);
        });

        rudderSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                rudderDeg = progress - 45;
                rudderValueText.setText("Rudder: " + rudderDeg + "°");
                sendControl(rudderDeg, sailDeg, enableBit);
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        sailSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sailDeg = progress;
                sailValueText.setText("Sail: " + sailDeg + "°");
                sendControl(rudderDeg, sailDeg, enableBit);
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        rudderValueText.setText("Rudder: " + (rudderSeek.getProgress() - 45) + "°");
        sailValueText.setText("Sail: " + sailSeek.getProgress() + "°");
        updatePacketDisplay(rudderDeg, sailDeg, enableBit);
    }

    private void sendControl(int rudderDeg, int sailDeg, int enableBit) {
        Log.d("CTRL", "SEND rudder=" + rudderDeg + " sail=" + sailDeg + " enable=" + enableBit);
        updatePacketDisplay(rudderDeg, sailDeg, enableBit);

        if (bleManager != null
                && bleManager.getState() == BleManager.BleConnectionState.Connected) {
            bleManager.sendControl(rudderDeg, sailDeg, enableBit);
        }
    }

    private void updatePacketDisplay(int rudderDeg, int sailDeg, int enableBit) {
        byte[] packet = BleManager.buildPacket(rudderDeg, sailDeg, enableBit);
        packetText.setText("Packet: " + BleManager.bytesToHex(packet));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (bleManager != null) {
            bleManager.disconnect();
        }
    }
}
