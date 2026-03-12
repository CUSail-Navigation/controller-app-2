package com.example.controller_app;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;

import java.util.Collections;
import java.util.UUID;

public class BleManager {

    public enum BleConnectionState { Disconnected, Scanning, Connecting, Connected }

    public static final UUID SERVICE_UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID RX_UUID      = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID TX_UUID      = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");

    public interface StateListener {
        void onStateChanged(BleConnectionState newState);
    }

    private final Context context;
    private final BluetoothAdapter adapter;

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rxChar;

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
                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            } else {
                cleanup();
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            cleanup();
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt = g;
                gatt.discoverServices();
            } else {
                cleanup();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (g.getService(SERVICE_UUID) != null) {
                    rxChar = g.getService(SERVICE_UUID).getCharacteristic(RX_UUID);
                }

                if (rxChar != null) {
                    setState(BleConnectionState.Connected);
                } else {
                    g.disconnect();
                }
            } else {
                g.disconnect();
            }
        }
    };

    @SuppressLint("MissingPermission")
    public void startScan() {
        if (state != BleConnectionState.Disconnected) return;
        if (adapter == null) return;

        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return;

        setState(BleConnectionState.Scanning);

        ScanFilter filter = new ScanFilter.Builder()
                .setServiceUuid(new ParcelUuid(SERVICE_UUID))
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
        rxChar = null;
        setState(BleConnectionState.Disconnected);
    }

    @SuppressLint("MissingPermission")
    public void sendControl(int rudderDeg, int sailDeg) {
        if (state != BleConnectionState.Connected) return;
        if (gatt == null || rxChar == null) return;

        byte[] bytes = new byte[] { (byte) rudderDeg, (byte) sailDeg };
        rxChar.setValue(bytes);
        rxChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        gatt.writeCharacteristic(rxChar);
    }
}
