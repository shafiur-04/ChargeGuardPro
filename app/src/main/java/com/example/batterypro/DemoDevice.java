package com.example.batterypro;

import android.bluetooth.BluetoothDevice;

/**
 * DemoDevice - A mock Bluetooth device for testing purposes
 * Simulates a real Bluetooth device with configurable battery and charging status
 * Used for testing notifications (90%) and alarms (100%)
 *
 * Wraps the interface functionality since BluetoothDevice is final
 */
public class DemoDevice {
    private int batteryLevel;
    private boolean isCharging;
    private static final String DEMO_ADDRESS = "AA:BB:CC:DD:EE:FF";
    private static final String DEMO_NAME = "🧪 Demo Device (Testing)";

    public DemoDevice() {
        this.batteryLevel = 50; // Default to 50%
        this.isCharging = false;
    }

    public DemoDevice(int batteryLevel, boolean isCharging) {
        this.batteryLevel = batteryLevel;
        this.isCharging = isCharging;
    }

    /**
     * Get device name
     */
    public String getName() {
        return DEMO_NAME;
    }

    /**
     * Get device address
     */
    public String getAddress() {
        return DEMO_ADDRESS;
    }

    /**
     * Get battery level (0-100)
     */
    public int getBatteryLevel() {
        return batteryLevel;
    }

    /**
     * Set battery level for testing
     */
    public void setBatteryLevel(int level) {
        this.batteryLevel = Math.max(0, Math.min(100, level));
    }

    /**
     * Get charging state
     * 0 = unknown
     * 1 = charging
     * 2 = discharging
     * 3 = not_charging
     * 4 = full
     */
    public int getBatteryState() {
        if (batteryLevel >= 100) {
            return 4; // Full
        }
        return isCharging ? 1 : 3; // 1=charging, 3=not_charging
    }

    /**
     * Simple isCharging check
     */
    public boolean isCharging() {
        return isCharging;
    }

    /**
     * Set charging status for testing
     */
    public void setCharging(boolean charging) {
        this.isCharging = charging;
    }
}


