package com.example.controller_app;

import android.Manifest;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;

public class MainActivity extends AppCompatActivity {

    // Rudder slider runs 0..90; 45 is centered (0°). Displayed as -45..+45.
    private static final int RUDDER_CENTER = 45;

    private TextView sailValueText;
    private TextView rudderValueText;
    private TextView jibAngleText;
    private TextView packetText;
    private SeekBar sailSeek;
    private SeekBar rudderSeek;
    private SeekBar jibAngleSeek;
    private MaterialButtonToggleGroup radioFlagToggle;
    // Match: mainsail and jib sliders move together. Toggled by tapping the lock
    // button; on by default. Needs both claimed.
    private boolean matchEnabled = true;
    private MaterialButton matchBtn;
    private View controlsColumn;
    private MatchLinesDrawable matchLines;  // lines from the lock up/down to the sliders, while on
    // Sticky: the rudder recenters when you let go of the slider. Toggled by
    // long-pressing the 0 button; on by default.
    private boolean stickyEnabled = true;
    private MaterialButton rudderZeroBtn;
    private ImageView stickyPin;
    private ColorStateList zeroBtnNormalBg;
    private ColorStateList zeroBtnNormalText;
    private MaterialButtonToggleGroup jibSideToggle;
    private MaterialButton[] rudderButtons;
    private BleManager bleManager;

    // Claim switches: this phone sends a field only while its switch is on.
    // All start checked so a lone phone controls everything, as before.
    private MaterialSwitch claimRadioSwitch;
    private MaterialSwitch claimSailSwitch;
    private MaterialSwitch claimRudderSwitch;
    private MaterialSwitch claimJibSwitch;
    private MaterialSwitch claimJibSideSwitch;

    private int sailDeg   = 0;
    private int rudderDeg = 0;  // -45..+45
    private int jibAngle  = 0;  // 0..90
    private int jibSide   = 0;  // 0 = port, 1 = starboard
    private int radioFlag = 0;  // 0 = RC, 1 = DETERM, 2 = ROS

    private TextView statusText;
    private View statusDot;
    private Button connectButton;
    private ActivityResultLauncher<String[]> btPermLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText      = findViewById(R.id.statusText);
        statusDot       = findViewById(R.id.statusDot);
        connectButton   = findViewById(R.id.connectButton);
        sailValueText   = findViewById(R.id.sailValueText);
        rudderValueText = findViewById(R.id.rudderValueText);
        jibAngleText    = findViewById(R.id.jibAngleText);
        packetText      = findViewById(R.id.packetText);
        sailSeek        = findViewById(R.id.sailSeek);
        rudderSeek      = findViewById(R.id.rudderSeek);
        jibAngleSeek    = findViewById(R.id.jibAngleSeek);
        radioFlagToggle = findViewById(R.id.radioFlagToggle);
        matchBtn        = findViewById(R.id.matchBtn);
        jibSideToggle   = findViewById(R.id.jibSideToggle);

        // Line the Match lock's left edge up with the slider tracks, which sliders
        // inset from their own edges. Read after layout so it matches on any phone.
        sailSeek.post(() -> {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) matchBtn.getLayoutParams();
            lp.setMarginStart(sailSeek.getPaddingStart());
            matchBtn.setLayoutParams(lp);
        });

        // Match link lines: the controls column's background, repositioned after every layout.
        controlsColumn = findViewById(R.id.controlsColumn);
        matchLines = new MatchLinesDrawable(2 * getResources().getDisplayMetrics().density);
        controlsColumn.setBackground(matchLines);
        controlsColumn.getViewTreeObserver().addOnGlobalLayoutListener(this::positionMatchLines);

        MaterialButton rudderDec5Btn = findViewById(R.id.rudderDec5Btn);
        MaterialButton rudderDecBtn  = findViewById(R.id.rudderDecBtn);
        rudderZeroBtn                = findViewById(R.id.rudderZeroBtn);
        stickyPin                    = findViewById(R.id.stickyPin);
        MaterialButton rudderIncBtn  = findViewById(R.id.rudderIncBtn);
        MaterialButton rudderInc5Btn = findViewById(R.id.rudderInc5Btn);
        rudderButtons = new MaterialButton[] {
                rudderDec5Btn, rudderDecBtn, rudderZeroBtn, rudderIncBtn, rudderInc5Btn };

        claimRadioSwitch   = findViewById(R.id.claimRadioSwitch);
        claimSailSwitch    = findViewById(R.id.claimSailSwitch);
        claimRudderSwitch  = findViewById(R.id.claimRudderSwitch);
        claimJibSwitch     = findViewById(R.id.claimJibSwitch);
        claimJibSideSwitch = findViewById(R.id.claimJibSideSwitch);
        for (MaterialSwitch claim : new MaterialSwitch[] {
                claimRadioSwitch, claimSailSwitch, claimRudderSwitch, claimJibSwitch, claimJibSideSwitch }) {
            // Scale (from the ClaimSwitch style) around the right edge so the switch stays flush right.
            claim.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                v.setPivotX(v.getWidth());
                v.setPivotY(v.getHeight() / 2f);
            });
            claim.setOnCheckedChangeListener((button, isChecked) -> {
                // Match moves mainsail and jib together, so it needs both claimed.
                if (!isChecked && (button == claimSailSwitch || button == claimJibSwitch)) {
                    setMatch(false);
                }
                updateClaimedControls();
                sendControl();
            });
        }

        matchBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            setMatch(!matchEnabled);
            Toast.makeText(this, matchEnabled ? "match on" : "match off", Toast.LENGTH_SHORT).show();
        });
        setMatch(matchEnabled);

        // 0 button: tap centers the rudder; long-press toggles Sticky.
        zeroBtnNormalBg   = rudderZeroBtn.getBackgroundTintList();
        zeroBtnNormalText = rudderZeroBtn.getTextColors();
        rudderZeroBtn.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            setSticky(!stickyEnabled);
            Toast.makeText(this, stickyEnabled ? "sticky on" : "sticky off", Toast.LENGTH_SHORT).show();
            return true;
        });
        setSticky(stickyEnabled);

        // SeekBar.setProgress clamps to 0..max, so no bounds checks needed.
        rudderDec5Btn.setOnClickListener(v -> rudderSeek.setProgress(rudderSeek.getProgress() - 5));
        rudderDecBtn.setOnClickListener(v -> rudderSeek.setProgress(rudderSeek.getProgress() - 1));
        rudderZeroBtn.setOnClickListener(v -> rudderSeek.setProgress(RUDDER_CENTER));
        rudderIncBtn.setOnClickListener(v -> rudderSeek.setProgress(rudderSeek.getProgress() + 1));
        rudderInc5Btn.setOnClickListener(v -> rudderSeek.setProgress(rudderSeek.getProgress() + 5));

        bleManager = new BleManager(this);
        bleManager.setStateListener(newState ->
                runOnUiThread(() -> updateConnectionUi(newState))
        );
        updateConnectionUi(bleManager.getState());

        btPermLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> {
                    Boolean scanGranted = result.getOrDefault(
                            Manifest.permission.BLUETOOTH_SCAN, false);
                    Boolean connectGranted = result.getOrDefault(
                            Manifest.permission.BLUETOOTH_CONNECT, false);

                    if (scanGranted && connectGranted) {
                        bleManager.startScan();
                    } else {
                        statusText.setText("Permission denied");
                        setStatusDotColor(STATUS_RED);
                    }
                }
        );

        // Connect when disconnected; otherwise Cancel (scanning/connecting) or Disconnect.
        connectButton.setOnClickListener(v -> {
            if (bleManager.getState() != BleManager.BleConnectionState.Disconnected) {
                bleManager.disconnect();
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                btPermLauncher.launch(new String[]{
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT
                });
            } else {
                bleManager.startScan();
            }
        });

        // Init state from widget defaults
        sailDeg   = sailSeek.getProgress();
        rudderDeg = rudderSeek.getProgress() - RUDDER_CENTER;
        jibAngle  = jibAngleSeek.getProgress();
        jibSide   = jibSideFor(jibSideToggle.getCheckedButtonId());
        radioFlag = radioFlagFor(radioFlagToggle.getCheckedButtonId());

        radioFlagToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                radioFlag = radioFlagFor(checkedId);
                sendControl();
            }
        });

        jibSideToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                jibSide = jibSideFor(checkedId);
                sendControl();
            }
        });

        sailSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                sailDeg = progress;
                updateAngleLabels();
                // Sync jib when user drags mainsail and Match is on.
                // Setting jib progress fires its listener with fromUser=false, so no recursion,
                // and that listener sends the packet (already holding both new values).
                if (fromUser && matchEnabled && jibAngleSeek.getProgress() != progress) {
                    jibAngleSeek.setProgress(progress);
                    return;
                }
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        rudderSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                rudderDeg = progress - RUDDER_CENTER;
                updateAngleLabels();
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (stickyEnabled) {
                    rudderSeek.setProgress(RUDDER_CENTER);
                }
            }
        });

        jibAngleSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                jibAngle = progress;
                updateAngleLabels();
                // Sync mainsail when user drags jib and Match is on (its listener sends).
                if (fromUser && matchEnabled && sailSeek.getProgress() != progress) {
                    sailSeek.setProgress(progress);
                    return;
                }
                sendControl();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });

        // Keep labels from shifting as the angle gains digits.
        fixLabelWidth(sailValueText,   "Mainsail: 90°");
        fixLabelWidth(jibAngleText,    "Jib: 90°");
        fixLabelWidth(rudderValueText, "Rudder: -45°");

        updateAngleLabels();
        updateClaimedControls();
        updatePacketDisplay();
    }

    private static final int STATUS_RED   = 0xFFE53935;
    private static final int STATUS_AMBER = 0xFFFFB300;
    private static final int STATUS_GREEN = 0xFF43A047;

    // Status chip (dot + word) and the Connect / Cancel / Disconnect button.
    private void updateConnectionUi(BleManager.BleConnectionState state) {
        switch (state) {
            case Connected:
                statusText.setText("Connected");
                setStatusDotColor(STATUS_GREEN);
                connectButton.setText("Disconnect");
                break;
            case Scanning:
            case Connecting:
                statusText.setText(state == BleManager.BleConnectionState.Scanning
                        ? "Scanning" : "Connecting");
                setStatusDotColor(STATUS_AMBER);
                connectButton.setText("Cancel");
                break;
            default:
                statusText.setText("Disconnected");
                setStatusDotColor(STATUS_RED);
                connectButton.setText("Connect");
                break;
        }
    }

    private void setStatusDotColor(int color) {
        ViewCompat.setBackgroundTintList(statusDot, ColorStateList.valueOf(color));
    }

    // Turning Match on claims both mainsail and jib, then snaps the jib to the mainsail.
    // On: primary-color outline, filled pill, closed lock.
    // Off: faint grey outline, empty pill, open lock.
    private void setMatch(boolean on) {
        matchEnabled = on;
        if (on) {
            claimSailSwitch.setChecked(true);
            claimJibSwitch.setChecked(true);
            jibAngleSeek.setProgress(sailSeek.getProgress());
        }
        int stroke = MaterialColors.getColor(matchBtn, on
                ? androidx.appcompat.R.attr.colorPrimary
                : com.google.android.material.R.attr.colorOutlineVariant);
        int fill = on
                ? MaterialColors.getColor(matchBtn, com.google.android.material.R.attr.colorPrimaryContainer)
                : Color.TRANSPARENT;
        int icon = MaterialColors.getColor(matchBtn, on
                ? com.google.android.material.R.attr.colorOnPrimaryContainer
                : com.google.android.material.R.attr.colorOnSurfaceVariant);
        matchBtn.setStrokeColor(ColorStateList.valueOf(stroke));
        matchLines.setShown(on, stroke);
        matchBtn.setBackgroundTintList(ColorStateList.valueOf(fill));
        matchBtn.setIconResource(on ? R.drawable.ic_lock : R.drawable.ic_lock_open);
        matchBtn.setIconTint(ColorStateList.valueOf(icon));
    }

    // Turning Sticky on recenters the rudder right away (the 0 button, and so the
    // long-press, only works while this phone has the rudder claimed).
    // While on, the 0 button is filled and a small pin shows in its top-right corner.
    private void setSticky(boolean on) {
        stickyEnabled = on;
        stickyPin.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            rudderSeek.setProgress(RUDDER_CENTER);
            rudderZeroBtn.setBackgroundTintList(ColorStateList.valueOf(MaterialColors.getColor(
                    rudderZeroBtn, com.google.android.material.R.attr.colorPrimaryContainer)));
            rudderZeroBtn.setTextColor(MaterialColors.getColor(
                    rudderZeroBtn, com.google.android.material.R.attr.colorOnPrimaryContainer));
        } else {
            rudderZeroBtn.setBackgroundTintList(zeroBtnNormalBg);
            rudderZeroBtn.setTextColor(zeroBtnNormalText);
        }
    }

    // Lines run from the mainsail track's center to the lock's top, and from the lock's
    // bottom to the jib track's center, through the middle of the lock.
    private void positionMatchLines() {
        int[] column = new int[2], lock = new int[2], sail = new int[2], jib = new int[2];
        controlsColumn.getLocationInWindow(column);
        matchBtn.getLocationInWindow(lock);  // includes the lock's translationY
        sailSeek.getLocationInWindow(sail);
        jibAngleSeek.getLocationInWindow(jib);
        float lockTop = lock[1] - column[1];
        matchLines.setPositions(
                lock[0] - column[0] + matchBtn.getWidth() / 2f,
                sail[1] - column[1] + trackCenterY(sailSeek),
                lockTop,
                lockTop + matchBtn.getHeight(),
                jib[1] - column[1] + trackCenterY(jibAngleSeek));
    }

    // Y of a slider's track center, relative to the slider's top.
    private static float trackCenterY(SeekBar seek) {
        return seek.getPaddingTop() + seek.getProgressDrawable().getBounds().exactCenterY();
    }

    private void updateAngleLabels() {
        sailValueText.setText("Mainsail: " + sailDeg + "°");
        jibAngleText.setText("Jib: " + jibAngle + "°");
        rudderValueText.setText("Rudder: " + rudderDeg + "°");
    }

    // Fix a label's width to its widest possible text, with the text left-aligned
    // inside that box and fixed-width digits. The box stays centered, so the label
    // word never moves as the number changes. Measured in code so it follows the
    // phone's font size setting.
    private static void fixLabelWidth(TextView label, String widestText) {
        label.setFontFeatureSettings("tnum");
        label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        int width = (int) Math.ceil(label.getPaint().measureText(widestText))
                + label.getPaddingLeft() + label.getPaddingRight();
        label.setMinWidth(width);
    }

    // Which fields this phone currently sends, as BleManager.FIELD_* bits.
    private int claimMask() {
        int mask = 0;
        if (claimRadioSwitch.isChecked())   mask |= BleManager.FIELD_RADIO_FLAG;
        if (claimSailSwitch.isChecked())    mask |= BleManager.FIELD_SAIL;
        if (claimRudderSwitch.isChecked())  mask |= BleManager.FIELD_RUDDER;
        if (claimJibSwitch.isChecked())     mask |= BleManager.FIELD_JIB;
        if (claimJibSideSwitch.isChecked()) mask |= BleManager.FIELD_JIB_SIDE;
        return mask;
    }

    // Unclaimed controls are disabled: moving them would not reach the boat.
    private void updateClaimedControls() {
        setToggleGroupEnabled(radioFlagToggle, claimRadioSwitch.isChecked());
        sailSeek.setEnabled(claimSailSwitch.isChecked());
        jibAngleSeek.setEnabled(claimJibSwitch.isChecked());
        boolean rudder = claimRudderSwitch.isChecked();
        rudderSeek.setEnabled(rudder);
        for (MaterialButton b : rudderButtons) b.setEnabled(rudder);
        stickyPin.setAlpha(rudder ? 1f : 0.38f);  // dim with the disabled button
        setToggleGroupEnabled(jibSideToggle, claimJibSideSwitch.isChecked());
    }

    private static void setToggleGroupEnabled(MaterialButtonToggleGroup group, boolean enabled) {
        group.setEnabled(enabled);
        for (int i = 0; i < group.getChildCount(); i++) {
            group.getChildAt(i).setEnabled(enabled);
        }
    }

    // Control Mode button -> radio flag value sent to the boat.
    private static int radioFlagFor(int buttonId) {
        if (buttonId == R.id.btnModeDeterm) return 1;
        if (buttonId == R.id.btnModeRos)    return 2;
        return 0;  // RC
    }

    // Jib Side button -> jib side flag: 0 = port, 1 = starboard.
    private static int jibSideFor(int buttonId) {
        return buttonId == R.id.btnStbd ? 1 : 0;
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
            bleManager.sendControl(claimMask(), radioFlag, sailDeg, rudderDeg, jibAngle, jibSide);
        }
    }

    private void updatePacketDisplay() {
        byte[] packet = BleManager.buildPacket(claimMask(), radioFlag, sailDeg, rudderDeg, jibAngle, jibSide);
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
