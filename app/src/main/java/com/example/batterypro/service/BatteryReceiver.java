package com.example.batterypro.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.BatteryManager;
import android.util.Log;

/**
 * Listens for ACTION_BATTERY_CHANGED broadcasts for local device battery level monitoring.
 * Also handles ACTION_BATTERY_LEVEL_CHANGED for Bluetooth peripheral battery updates (if available).
 */
public class BatteryReceiver extends BroadcastReceiver {
    private static final String TAG = "BatteryReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }

        String action = intent.getAction();

        // Monitor local device battery
        if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
            handleLocalBatteryChange(context, intent);
        }
        // Monitor Bluetooth device battery changes (if manufacturer provides this broadcast)
        else if ("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED".equals(action)) {
            handleBluetoothBatteryChange(context, intent);
        }
    }

    /**
     * Handles local device battery changes.
     */
    private void handleLocalBatteryChange(Context context, Intent intent) {
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean isCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL);

        Log.d(TAG, "Local Battery: " + level + "% | Charging: " + isCharging);

        // Notify the monitoring service of local battery changes
        Intent serviceIntent = new Intent(context, BatteryMonitoringService.class);
        serviceIntent.setAction("ACTION_LOCAL_BATTERY_CHANGED");
        serviceIntent.putExtra("BATTERY_LEVEL", level);
        serviceIntent.putExtra("IS_CHARGING", isCharging);
        context.startService(serviceIntent);
    }

    /**
     * Handles Bluetooth peripheral battery changes (if device broadcasts this).
     */
    private void handleBluetoothBatteryChange(Context context, Intent intent) {
        int level = intent.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1);
        String deviceAddress = intent.getStringExtra("android.bluetooth.device.extra.DEVICE");

        if (level > 0 && deviceAddress != null) {
            Log.d(TAG, "BT Device " + deviceAddress + " Battery: " + level + "%");

            Intent serviceIntent = new Intent(context, BatteryMonitoringService.class);
            serviceIntent.setAction("ACTION_BLUETOOTH_BATTERY_CHANGED");
            serviceIntent.putExtra("BATTERY_LEVEL", level);
            serviceIntent.putExtra("DEVICE_ADDRESS", deviceAddress);
            context.startService(serviceIntent);
        }
    }
}

