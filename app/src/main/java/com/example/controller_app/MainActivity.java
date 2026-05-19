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

import com.google.android.material.button.MaterialButtonToggleGroup;

public class MainActivity extends AppCompatActivity {

    private TextView sailValueText;
    private TextView rudderValueText;
    private TextView jibAngleText;
    private TextView packetText;
    private SeekBar sailSeek;
    private SeekBar rudderSeek;
    private SeekBar jibAngleSeek;
    private SwitchCompat enableSwitch;
    private MaterialButtonToggleGroup jibSideToggle;
    private BleManager bleManager;

    private int sailDeg    = 0;
    private int rudderDeg  = 0;   // displayed as -45..+45; wire value = rudderDeg + 45
    private int jibAngle   = 10;  // 10..80
    private int jibSide    = 0;   // 0 = port, 1 = starboard
    private int radioFlag  = 0;   // 0 = Jetson control, 1 = radio control

    private TextView statusText;
    private Button connectButton;
    private ActivityResultLauncher<String[]> btPermLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText    = findViewById(R.id.statusText);
        connectButton = findViewById(R.id.connectButton);
        sailValueText = findViewById(R.id.sailValueText);
        rudderValueText = findViewById(R.id.rudderValueText);
        jibAngleText  = findViewById(R.id.jibAngleText);
        packetText    = findViewById(R.id.packetText);
        sailSeek      = findViewById(R.id.sailSeek);
        rudderSeek    = findViewById(R.id.rudderSeek);
        jibAngleSeek  = findViewById(R.id.jibAngleSeek);
        enableSwitch  = findViewById(R.id.enableSwitch);
        jibSideToggle = findViewById(R.id.jibSideToggle);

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

        // Init state from widget defaults
        sailDeg   = sailSeek.getProgress();
        rudderDeg = rudderSeek.getProgress() - 45;
        jibAngle  = jibAngleSeek.getProgress() + 10;
        jibSide   = 0;
        radioFlag = enableSwitch.isChecked() ? 1 : 0;

        enableSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            radioFlag = isChecked ? 1 : 0;
            sendControl();
        });

        jibSideToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                jibSide = (checkedId == R.id.btnStbd) ? 1 : 0;
                sendControl();
            }
        });

        sailSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sailDeg = progress;
                sailValueText.setText("Mainsail: " + sailDeg + "°");
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        rudderSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                rudderDeg = progress - 45;
                rudderValueText.setText("Rudder: " + rudderDeg + "°");
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        jibAngleSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                jibAngle = progress + 10;
                jibAngleText.setText("Jib Angle: " + jibAngle + "°");
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        // Set initial display text
        sailValueText.setText("Mainsail: " + sailDeg + "°");
        rudderValueText.setText("Rudder: " + rudderDeg + "°");
        jibAngleText.setText("Jib Angle: " + jibAngle + "°");
        updatePacketDisplay();
    }

    private void sendControl() {
        Log.d("CTRL", "radioFlag=" + radioFlag
                + " sail=" + sailDeg
                + " rudder=" + rudderDeg
                + " jibAngle=" + jibAngle
                + " jibSide=" + jibSide);

        updatePacketDisplay();

        if (bleManager != null
                && bleManager.getState() == BleManager.BleConnectionState.Connected) {
            bleManager.sendControl(radioFlag, sailDeg, rudderDeg, jibAngle, jibSide);
        }
    }

    private void updatePacketDisplay() {
        byte[] packet = BleManager.buildPacket(radioFlag, sailDeg, rudderDeg, jibAngle, jibSide);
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
