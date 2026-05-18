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
                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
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

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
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
                if (data != null && data.length >= 4) {
                    int sail = ((data[1] & 0xFF) << 8) | (data[0] & 0xFF);
                    int rudder = ((data[3] & 0xFF) << 8) | (data[2] & 0xFF);

                    Log.d(TAG, "STATUS raw: " + bytesToHex(data));
                    Log.d(TAG, "STATUS parsed: sail=" + sail + " rudder=" + rudder);
                }
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            Log.d(TAG, "onDescriptorWrite status=" + status);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            Log.d(TAG, "onCharacteristicWrite status=" + status);
        }
    };

    @SuppressLint("MissingPermission")
    private void enableStatusNotifications() {
        if (gatt == null || statusChar == null) return;

        gatt.setCharacteristicNotification(statusChar, true);

        BluetoothGattDescriptor cccd = statusChar.getDescriptor(CCCD_UUID);
        if (cccd != null) {
            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            gatt.writeDescriptor(cccd);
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

    private void cleanup() {
        if (gatt != null) gatt.close();
        gatt = null;
        commandChar = null;
        statusChar = null;
        setState(BleConnectionState.Disconnected);
    }

    // Packet format (7 bytes): [0xAA, enable, sail_lo, sail_hi, rudder_lo, rudder_hi, 0x55]
    // enable: 0 or 1; sail: 0..90; rudder: -45..45 mapped to 0..90 on the wire
    public static byte[] buildPacket(int rudderDeg, int sailDeg, int enableBit) {
        int sailWire   = sailDeg;
        int rudderWire = rudderDeg + 45;

        byte[] bytes = new byte[7];
        bytes[0] = (byte) 0xAA;
        bytes[1] = (byte) (enableBit & 0xFF);
        bytes[2] = (byte) (sailWire & 0xFF);
        bytes[3] = (byte) ((sailWire >> 8) & 0xFF);
        bytes[4] = (byte) (rudderWire & 0xFF);
        bytes[5] = (byte) ((rudderWire >> 8) & 0xFF);
        bytes[6] = (byte) 0x55;
        return bytes;
    }

    @SuppressLint("MissingPermission")
    public void sendControl(int rudderDeg, int sailDeg, int enableBit) {
        if (state != BleConnectionState.Connected) return;
        if (gatt == null || commandChar == null) return;

        byte[] bytes = buildPacket(rudderDeg, sailDeg, enableBit);

        Log.d(TAG, "SEND raw: " + bytesToHex(bytes));

        commandChar.setValue(bytes);
        commandChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        gatt.writeCharacteristic(commandChar);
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