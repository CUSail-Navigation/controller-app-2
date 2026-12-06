package com.example.controller_app;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.Collections;
import java.util.UUID;

public class BleManager {

    public enum BleConnectionState { Disconnected, Scanning, Connecting, Connected }

    // Match the Pico
    public static final UUID SERVICE_UUID =
            UUID.fromString("12345678-1234-5678-1234-56789abcdef0");

    // Pico -> Android status characteristic
    public static final UUID STATUS_UUID =
            UUID.fromString("12345678-1234-5678-1234-56789abcdef1");

    // Android -> Pico command characteristic
    public static final UUID COMMAND_UUID =
            UUID.fromString("12345678-1234-5678-1234-56789abcdef2");

    // Standard CCC descriptor UUID for notifications
    public static final UUID CCCD_UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final String DEVICE_NAME = "boat_ctrl";
    private static final String TAG = "BleManager";

    public interface StateListener {
        void onStateChanged(BleConnectionState newState);
    }

    private final Context context;
    private final BluetoothAdapter adapter;

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic commandChar;
    private BluetoothGattCharacteristic statusChar;

    private BleConnectionState state = BleConnectionState.Disconnected;
    private StateListener listener;

    // Command writes: at most one in flight, plus the newest packet waiting behind it.
    private static final long WRITE_RETRY_MS = 20;
    private final Object writeLock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean writeBusy;
    private byte[] pendingPacket;

    public BleManager(Context ctx) {
        context = ctx.getApplicationContext();
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = (bm != null) ? bm.getAdapter() : null;
    }

    public void setStateListener(StateListener l) {
        listener = l;
    }

    public BleConnectionState getState() {
        return state;
    }

    private void setState(BleConnectionState s) {
        state = s;
        if (listener != null) listener.onStateChanged(s);
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothLeScanner scanner = (adapter != null) ? adapter.getBluetoothLeScanner() : null;
            if (scanner != null) scanner.stopScan(this);

            setState(BleConnectionState.Connecting);

            BluetoothDevice device = result.getDevice();
            if (device != null) {
                Log.d(TAG, "Found device: " + device.getName() + " / " + device.getAddress());
                // Keep the handle so disconnect() can cancel a connection still in progress.
                gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            } else {
                cleanup();
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            Log.e(TAG, "Scan failed: " + errorCode);
            cleanup();
        }
    };

    // Bluetooth permissions are granted before scanning starts, so every callback
    // below runs with them; the annotations tell lint so.
    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            Log.d(TAG, "onConnectionStateChange status=" + status + " newState=" + newState);

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt = g;
                gatt.discoverServices();
            } else {
                cleanup();
            }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            Log.d(TAG, "onServicesDiscovered status=" + status);

            if (status != BluetoothGatt.GATT_SUCCESS) {
                g.disconnect();
                return;
            }

            if (g.getService(SERVICE_UUID) == null) {
                Log.e(TAG, "Service not found");
                g.disconnect();
                return;
            }

            commandChar = g.getService(SERVICE_UUID).getCharacteristic(COMMAND_UUID);
            statusChar  = g.getService(SERVICE_UUID).getCharacteristic(STATUS_UUID);

            if (commandChar == null || statusChar == null) {
                Log.e(TAG, "Required characteristics missing");
                g.disconnect();
                return;
            }

            enableStatusNotifications();
            setState(BleConnectionState.Connected);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            if (STATUS_UUID.equals(characteristic.getUuid())) {
                byte[] data = characteristic.getValue();
                // Expected status packet: [0xFF, wind_hi, wind_lo, mainsail, rudder, jib_angle, jib_side, dropped, 0xEE]
                // Note: the Pico currently sends 7 bytes without the FF/EE markers, so every
                // status packet lands in the "unexpected" branch. Redesigned in step 4.
                if (data != null && data.length == 9
                        && (data[0] & 0xFF) == 0xFF && (data[8] & 0xFF) == 0xEE) {
                    int windAngle      = ((data[1] & 0xFF) << 8) | (data[2] & 0xFF);
                    int mainsailAngle  = data[3] & 0xFF;
                    int rudderAngle    = data[4] & 0xFF;
                    int jibAngle       = data[5] & 0xFF;
                    int jibSideFlag    = data[6] & 0xFF;
                    int droppedPackets = data[7] & 0xFF;

                    Log.d(TAG, "STATUS raw: " + bytesToHex(data));
                    Log.d(TAG, "STATUS parsed: wind=" + windAngle
                            + " mainsail=" + mainsailAngle
                            + " rudder=" + rudderAngle
                            + " jib=" + jibAngle
                            + " jibSide=" + jibSideFlag
                            + " dropped=" + droppedPackets);
                } else if (data != null) {
                    Log.w(TAG, "STATUS unexpected packet: " + bytesToHex(data));
                }
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            Log.d(TAG, "onDescriptorWrite status=" + status);
            onWriteFinished();
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            Log.d(TAG, "onCharacteristicWrite status=" + status);
            onWriteFinished();
        }
    };

    @SuppressLint("MissingPermission")
    private void enableStatusNotifications() {
        if (gatt == null || statusChar == null) return;

        gatt.setCharacteristicNotification(statusChar, true);

        BluetoothGattDescriptor cccd = statusChar.getDescriptor(CCCD_UUID);
        if (cccd != null) {
            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            // This write also occupies the GATT queue: commands wait for onDescriptorWrite.
            synchronized (writeLock) {
                writeBusy = gatt.writeDescriptor(cccd);
            }
        } else {
            Log.w(TAG, "CCCD not found on status characteristic");
        }
    }

    @SuppressLint("MissingPermission")
    public void startScan() {
        if (state != BleConnectionState.Disconnected) return;
        if (adapter == null) return;

        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return;

        setState(BleConnectionState.Scanning);

        // Pico currently advertises its name, so scan by name
        ScanFilter filter = new ScanFilter.Builder()
                .setDeviceName(DEVICE_NAME)
                .build();

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();

        scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
    }

    @SuppressLint("MissingPermission")
    public void disconnect() {
        if (adapter != null && adapter.getBluetoothLeScanner() != null) {
            adapter.getBluetoothLeScanner().stopScan(scanCallback);
        }
        if (gatt != null) gatt.disconnect();
        cleanup();
    }

    @SuppressLint("MissingPermission")
    private void cleanup() {
        if (gatt != null) gatt.close();
        gatt = null;
        commandChar = null;
        statusChar = null;
        synchronized (writeLock) {
            writeBusy = false;
            pendingPacket = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        setState(BleConnectionState.Disconnected);
    }

    // Field bits for the mask byte: which fields this packet carries.
    // These must be kept in sync with FIELD_* in pico/server.c.
    public static final int FIELD_RADIO_FLAG = 0x01;
    public static final int FIELD_SAIL       = 0x02;
    public static final int FIELD_RUDDER     = 0x04;
    public static final int FIELD_JIB        = 0x08;
    public static final int FIELD_JIB_SIDE   = 0x10;
    public static final int FIELD_ALL        = 0x1F;

    // Command packet, phone -> Pico (8 bytes):
    //   [0xFF, mask, radio_flag, mainsail, rudder_wire, jib_angle, jib_side, 0xEE]
    // mask: FIELD_* bits; the Pico ignores fields whose bit is clear.
    // rudder_wire = rudderDeg + 45, so -45..+45 maps to 0..90.
    public static byte[] buildPacket(int mask, int radioFlag, int mainsailAngle,
                                     int rudderDeg, int jibAngle, int jibSideFlag) {
        byte[] bytes = new byte[8];
        bytes[0] = (byte) 0xFF;
        bytes[1] = (byte) (mask & FIELD_ALL);
        bytes[2] = (byte) (radioFlag    & 0xFF);
        bytes[3] = (byte) (mainsailAngle & 0xFF);
        bytes[4] = (byte) ((rudderDeg + 45) & 0xFF);
        bytes[5] = (byte) (jibAngle    & 0xFF);
        bytes[6] = (byte) (jibSideFlag & 0xFF);
        bytes[7] = (byte) 0xEE;
        return bytes;
    }

    public void sendControl(int mask, int radioFlag, int mainsailAngle,
                            int rudderDeg, int jibAngle, int jibSideFlag) {
        if (state != BleConnectionState.Connected) return;

        byte[] bytes = buildPacket(mask, radioFlag, mainsailAngle, rudderDeg, jibAngle, jibSideFlag);

        synchronized (writeLock) {
            if (writeBusy) {
                // Android allows one GATT write at a time. Keep only the newest
                // packet; it goes out as soon as the current write finishes.
                pendingPacket = bytes;
                return;
            }
            startWrite(bytes);
        }
    }

    // Call with writeLock held.
    @SuppressLint("MissingPermission")
    private void startWrite(byte[] bytes) {
        if (gatt == null || commandChar == null) return;

        Log.d(TAG, "SEND raw: " + bytesToHex(bytes));

        commandChar.setValue(bytes);
        commandChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        if (gatt.writeCharacteristic(commandChar)) {
            writeBusy = true;
        } else {
            // The stack was busy with something we don't track: try again shortly,
            // unless a newer packet replaces this one first.
            pendingPacket = bytes;
            writeBusy = true;
            mainHandler.postDelayed(this::onWriteFinished, WRITE_RETRY_MS);
        }
    }

    // A write (or the notification-descriptor write) finished: send the newest pending packet.
    private void onWriteFinished() {
        synchronized (writeLock) {
            writeBusy = false;
            if (pendingPacket != null) {
                byte[] next = pendingPacket;
                pendingPacket = null;
                startWrite(next);
            }
        }
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02X ", b));
        }
        return sb.toString().trim();
    }
}