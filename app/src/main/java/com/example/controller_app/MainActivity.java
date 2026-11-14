package com.example.controller_app;

import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;
import android.widget.CheckBox;
import com.google.android.material.button.MaterialButton;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButtonToggleGroup;

public class MainActivity extends AppCompatActivity {

    private TextView sailValueText;
    private TextView rudderValueText;
    private TextView jibAngleText;
    private TextView packetText;
    private SeekBar sailSeek;
    private SeekBar rudderSeek;
    private SeekBar jibAngleSeek;
    private SeekBar radioFlagSeek;
    private TextView radioFlagText;
    private CheckBox tandemCheckBox;
    private CheckBox stickyCheckBox;
    private MaterialButtonToggleGroup jibSideToggle;
    private BleManager bleManager;

    private int sailDeg   = 0;
    private int rudderDeg = 0;  // displayed as -45..+45; wire value = rudderDeg + 45
    private int jibAngle  = 0;  // 0..  90
    private int jibSide   = 0;  // 0 = port, 1 = starboard
    private int radioFlag = 0;  // 0, 1, or 2 (sent as packet byte 1)

    private TextView statusText;
    private Button connectButton;
    private ActivityResultLauncher<String[]> btPermLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText      = findViewById(R.id.statusText);
        connectButton   = findViewById(R.id.connectButton);
        sailValueText   = findViewById(R.id.sailValueText);
        rudderValueText = findViewById(R.id.rudderValueText);
        jibAngleText    = findViewById(R.id.jibAngleText);
        packetText      = findViewById(R.id.packetText);
        sailSeek        = findViewById(R.id.sailSeek);
        rudderSeek      = findViewById(R.id.rudderSeek);
        jibAngleSeek    = findViewById(R.id.jibAngleSeek);
        radioFlagSeek   = findViewById(R.id.radioFlagSeek);
        radioFlagText   = findViewById(R.id.radioFlagText);
        tandemCheckBox  = findViewById(R.id.tandemCheckBox);
        stickyCheckBox  = findViewById(R.id.stickyCheckBox);
        jibSideToggle   = findViewById(R.id.jibSideToggle);

        MaterialButton rudderDec5Btn = findViewById(R.id.rudderDec5Btn);
        MaterialButton rudderDecBtn  = findViewById(R.id.rudderDecBtn);
        MaterialButton rudderZeroBtn = findViewById(R.id.rudderZeroBtn);
        MaterialButton rudderIncBtn  = findViewById(R.id.rudderIncBtn);
        MaterialButton rudderInc5Btn = findViewById(R.id.rudderInc5Btn);

        rudderDec5Btn.setOnClickListener(v ->
                rudderSeek.setProgress(Math.max(0, rudderSeek.getProgress() - 5)));
        rudderDecBtn.setOnClickListener(v ->
                rudderSeek.setProgress(Math.max(0, rudderSeek.getProgress() - 1)));
        rudderZeroBtn.setOnClickListener(v ->
                rudderSeek.setProgress(45));
        rudderIncBtn.setOnClickListener(v ->
                rudderSeek.setProgress(Math.min(90, rudderSeek.getProgress() + 1)));
        rudderInc5Btn.setOnClickListener(v ->
                rudderSeek.setProgress(Math.min(90, rudderSeek.getProgress() + 5)));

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
        jibAngle  = jibAngleSeek.getProgress();
        jibSide   = 0;
        radioFlag = radioFlagSeek.getProgress();
        radioFlagText.setText("Radio Flag: " + radioFlag);

        radioFlagSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                radioFlag = progress;
                radioFlagText.setText("Radio Flag: " + radioFlag);
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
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
                // Sync jib when user drags mainsail and tandem is enabled.
                // Setting jib progress fires its listener with fromUser=false, so no recursion.
                if (fromUser && tandemCheckBox.isChecked()) {
                    jibAngleSeek.setProgress(progress);
                }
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
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (stickyCheckBox.isChecked()) {
                    rudderSeek.setProgress(45);
                }
            }
        });

        jibAngleSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                jibAngle = progress;
                jibAngleText.setText("Jib Angle: " + jibAngle + "°");
                // Sync mainsail when user drags jib and tandem is enabled.
                if (fromUser && tandemCheckBox.isChecked()) {
                    sailSeek.setProgress(progress);
                }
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
            bleManager.sendControl(radioFlag, 90 - sailDeg, rudderDeg, 90 - jibAngle, jibSide);
        }
    }

    private void updatePacketDisplay() {
        byte[] packet = BleManager.buildPacket(radioFlag, 90 - sailDeg, rudderDeg, 90 - jibAngle, jibSide);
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
