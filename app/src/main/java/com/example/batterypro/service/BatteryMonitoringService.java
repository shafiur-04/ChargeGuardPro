package com.example.batterypro.service;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.pm.PackageManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.MediaPlayer;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import com.example.batterypro.data.AppDatabase;
import com.example.batterypro.data.BatteryRecord;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.UUID;

/**
 * BatteryMonitoringService - Foreground service for monitoring battery levels
 * Monitors local device battery and connected Bluetooth peripheral batteries
 * Features:
 * - BLE GATT (primary) for battery level retrieval
 * - Reflection fallback for non-BLE devices
 * - BroadcastReceiver for battery change events
 * - Notification at 90%, looping alarm at 100%
 * - Room database persistence of battery history
 */
@SuppressWarnings("deprecation")
public class BatteryMonitoringService extends Service {
    private static final String TAG = "BatteryMonitoringService";
    private static final int NOTIFICATION_ID = 1;
    private static final int ALERT_NOTIFICATION_ID = 2;  // For 90% alert
    private static final int ALARM_NOTIFICATION_ID = 3;  // For 100% alarm
    private static final String CHANNEL_ID = "ChargeGuardChannel";
    private static final String ALARM_CHANNEL_ID = "ChargeGuardAlarmChannel";
    private static final UUID BATTERY_SERVICE_UUID = UUID.fromString("0000180F-0000-1000-8000-00805f9b34fb");
    private static final UUID BATTERY_LEVEL_CHAR_UUID = UUID.fromString("00002A19-0000-1000-8000-00805f9b34fb");

    private MediaPlayer alarmPlayer;
    private BluetoothGatt activeGatt;
    private BatteryReceiver batteryReceiver;
    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor();
    private boolean isAlarmDismissed = false;
    private final java.util.Set<String> notified90Set = new java.util.HashSet<>();

    @Override
    public void onCreate() {
        super.onCreate();
        // Register broadcast receiver for battery changes
        batteryReceiver = new BatteryReceiver();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(batteryReceiver, filter);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Standard Foreground setup
        createNotificationChannels();
        startForeground(NOTIFICATION_ID, buildNotification("Monitoring Active", "Ready to monitor devices..."));

        // Check for demo device state and monitor if enabled
        monitorDemoDevice();

        if (intent != null) {
            String action = intent.getAction();

            if ("ACTION_LOCAL_BATTERY_CHANGED".equals(action)) {
                int level = intent.getIntExtra("BATTERY_LEVEL", -1);
                boolean isCharging = intent.getBooleanExtra("IS_CHARGING", false);
                if (level > 0) {
                    handleLocalBatteryUpdate("Local Device", level, isCharging);
                }
            } else if ("ACTION_BLUETOOTH_BATTERY_CHANGED".equals(action)) {
                int level = intent.getIntExtra("BATTERY_LEVEL", -1);
                String deviceAddress = intent.getStringExtra("DEVICE_ADDRESS");
                if (level > 0 && deviceAddress != null) {
                    handleBluetoothBatteryUpdate(deviceAddress, level);
                }
            } else if ("STOP".equals(action)) {
                stopMonitoring();
                return START_NOT_STICKY;
            } else if ("DISMISS_ALARM".equals(action)) {
                isAlarmDismissed = true;
                stopAlarm();
                return START_STICKY;
            } else if (intent.hasExtra("DEVICE_TO_CONNECT")) {
                BluetoothDevice device = intent.getParcelableExtra("DEVICE_TO_CONNECT");
                if (device != null) {
                    connectToGatt(device);
                }
            } else {
                // Default: initiate monitoring of all connected devices
                scanAndConnectDevices();
            }
        }

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (batteryReceiver != null) {
            try {
                unregisterReceiver(batteryReceiver);
            } catch (Exception e) {
                Log.e(TAG, "Error unregistering receiver", e);
            }
        }
        stopAlarm();
        closeActiveGatt();
        databaseExecutor.shutdown();
    }

    @SuppressLint("MissingPermission")
    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (hasBluetoothConnectPermission()) {
                    gatt.discoverServices();
                } else {
                    closeGatt(gatt);
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                closeGatt(gatt);
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                gatt.disconnect();
                return;
            }

            BluetoothGattService service = gatt.getService(BATTERY_SERVICE_UUID);
            if (service == null) {
                safeDisconnect(gatt);
                return;
            }

            BluetoothGattCharacteristic characteristic = service.getCharacteristic(BATTERY_LEVEL_CHAR_UUID);
            if (characteristic != null) {
                if (hasBluetoothConnectPermission()) {
                    gatt.readCharacteristic(characteristic);
                } else {
                    safeDisconnect(gatt);
                }
            } else {
                safeDisconnect(gatt);
            }
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Integer level = characteristic.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT8, 0);
                if (level != null) {
                    String deviceName = hasBluetoothConnectPermission() && gatt.getDevice() != null
                            ? gatt.getDevice().getName()
                            : "Bluetooth device";
                    saveBatteryRecord(deviceName, level);
                    checkThresholds(deviceName, level);
                }
            }
            safeDisconnect(gatt);
        }
    };

    private boolean hasBluetoothConnectPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void connectToGatt(BluetoothDevice device) {
        if (device == null) {
            updateForegroundStatus("Device not available.");
            return;
        }

        if (!hasBluetoothConnectPermission()) {
            updateForegroundStatus("Bluetooth permission is missing.");
            return;
        }

        closeActiveGatt();
        try {
            activeGatt = device.connectGatt(this, false, gattCallback);
        } catch (SecurityException ignored) {
            updateForegroundStatus("Bluetooth permission is missing.");
        }
    }

    private void connectToFirstConnectedDevice() {
        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (bluetoothManager == null) {
            updateForegroundStatus("Bluetooth manager unavailable.");
            return;
        }

        BluetoothAdapter bluetoothAdapter = bluetoothManager.getAdapter();
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            updateForegroundStatus("Bluetooth is turned off.");
            return;
        }

        if (!hasBluetoothConnectPermission()) {
            updateForegroundStatus("Bluetooth permission is missing.");
            return;
        }

        List<BluetoothDevice> connectedDevices;
        try {
            connectedDevices = bluetoothManager.getConnectedDevices(BluetoothProfile.GATT);
        } catch (SecurityException ignored) {
            updateForegroundStatus("Bluetooth permission is missing.");
            return;
        }

        if (connectedDevices.isEmpty()) {
            updateForegroundStatus("Waiting for a connected Bluetooth device...");
            return;
        }

        closeActiveGatt();
        BluetoothDevice device = connectedDevices.get(0);
        try {
            activeGatt = device.connectGatt(this, false, gattCallback);
        } catch (SecurityException ignored) {
            updateForegroundStatus("Bluetooth permission is missing.");
        }
    }

    private void checkThresholds(String name, int level) {
        checkThresholds(name, level, false);
    }

    private void checkThresholds(String name, int level, boolean isCharging) {
        updateForegroundStatus(name + " battery level: " + level + "% (" + (isCharging ? "Charging" : "Not Charging") + ")");

        if (!isCharging) {
            isAlarmDismissed = false;
            notified90Set.remove(name);
            stopAlarm();
            return;
        }

        if (level < 90) {
            notified90Set.remove(name);
        }

        // 90% threshold: send notification ONCE
        if (level >= 90 && level < 100) {
            isAlarmDismissed = false;
            stopAlarm();
            if (!notified90Set.contains(name)) {
                sendBatteryNotification(name, level);
                notified90Set.add(name);
            }
        }
        // 100% threshold: start looping alarm
        else if (level >= 100) {
            notified90Set.remove(name);
            if (!isAlarmDismissed) {
                startAlarm(name, level);
            }
        } else {
            isAlarmDismissed = false;
            stopAlarm();
        }
    }

    private void handleLocalBatteryUpdate(String deviceName, int level, boolean isCharging) {
        saveBatteryRecord(deviceName, level, isCharging);
        checkThresholds(deviceName, level);
    }

    private void handleBluetoothBatteryUpdate(String deviceAddress, int level) {
        String deviceName = getDeviceNameFromAddress(deviceAddress);
        saveBatteryRecord(deviceName, level, false);
        checkThresholds(deviceName, level);
    }

    @SuppressLint("MissingPermission")
    private String getDeviceNameFromAddress(String address) {
        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (bluetoothManager == null) return "Bluetooth Device";

        BluetoothAdapter adapter = bluetoothManager.getAdapter();
        if (adapter == null) return "Bluetooth Device";

        try {
            if (hasBluetoothConnectPermission()) {
                BluetoothDevice device = adapter.getRemoteDevice(address);
                if (device != null && device.getName() != null) {
                    return device.getName();
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting device name", e);
        }
        return address;
    }

    /**
     * Scans for connected Bluetooth devices and initiates GATT connections.
     */
    private void scanAndConnectDevices() {
        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (bluetoothManager == null) {
            updateForegroundStatus("Bluetooth manager unavailable.");
            return;
        }

        BluetoothAdapter bluetoothAdapter = bluetoothManager.getAdapter();
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            updateForegroundStatus("Bluetooth is turned off.");
            return;
        }

        if (!hasBluetoothConnectPermission()) {
            updateForegroundStatus("Bluetooth permission is missing.");
            return;
        }

        try {
            // Get all PAIRED devices
            java.util.Set<BluetoothDevice> pairedDevices = bluetoothAdapter.getBondedDevices();

            if (pairedDevices.isEmpty()) {
                updateForegroundStatus("No paired devices found. Pair devices via Bluetooth Settings.");
                return;
            }

            // Connect to each paired device and get battery level
            for (BluetoothDevice device : pairedDevices) {
                try {
                    String deviceName = device.getName();
                    int batteryLevel = getBatteryLevelViaReflection(device);

                    if (batteryLevel >= 0) {
                        boolean isCharging = getChargingStatusViaReflection(device);
                        // Device has battery info - it's active/connected
                        saveBatteryRecord(deviceName != null ? deviceName : device.getAddress(), batteryLevel, isCharging);
                        checkThresholds(deviceName != null ? deviceName : device.getAddress(), batteryLevel, isCharging);
                        updateForegroundStatus(deviceName + ": " + batteryLevel + "%");
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error getting battery for device", e);
                }
            }
        } catch (SecurityException e) {
            Log.e(TAG, "Permission error scanning devices", e);
            updateForegroundStatus("Bluetooth permission is missing.");
        }
    }

    /**
     * Get battery level using reflection on hidden API
     */
    @SuppressLint("MissingPermission")
    private int getBatteryLevelViaReflection(BluetoothDevice device) {
        try {
            Method getBatteryLevel = device.getClass().getMethod("getBatteryLevel");
            Integer level = (Integer) getBatteryLevel.invoke(device);
            return level != null && level >= 0 && level <= 100 ? level : -1;
        } catch (Exception e) {
            Log.d(TAG, "Could not get battery level via reflection for " + device.getName());
            return -1;
        }
    }

    /**
     * Get charging status using reflection on hidden API
     */
    @SuppressLint("MissingPermission")
    private boolean getChargingStatusViaReflection(BluetoothDevice device) {
        try {
            // Some devices might expose fetching charging status via getBatteryState or similar
            Method getBatteryState = device.getClass().getMethod("getBatteryState");
            Integer state = (Integer) getBatteryState.invoke(device);
            // 1: CHARGING, 2: DISCHARGING, etc. (Just a guess based on some vendor implementations)
            return state != null && (state == 1 || state == 4);
        } catch (Exception e) {
            try {
                Method isChargingMethod = device.getClass().getMethod("isCharging");
                Boolean isCharging = (Boolean) isChargingMethod.invoke(device);
                return Boolean.TRUE.equals(isCharging);
            } catch (Exception ex) {
                Log.d(TAG, "Could not get charging status via reflection for " + device.getName());
            }
        }
        return false;
    }

    /**
     * Attempts to fetch battery level via BLE GATT (primary method).
     * Falls back to reflection if GATT service not available.
     */
    @SuppressLint("MissingPermission")
    private void attemptBatteryLevelViaBleOrReflection(BluetoothDevice device) {
        if (device == null) {
            return;
        }

        // First attempt: BLE GATT (standard Battery Service)
        try {
            if (hasBluetoothConnectPermission()) {
                connectToGatt(device);
                return;
            }
        } catch (Exception e) {
            Log.d(TAG, "BLE GATT failed, trying reflection fallback", e);
        }

        // Fallback: use reflection to access hidden getBatteryLevel method
        tryReflectionBatteryLevel(device);
    }

    /**
     * Attempts to get battery level using reflection on the hidden getBatteryLevel() method.
     * This is a fallback for devices that don't support BLE Battery Service.
     */
    @SuppressLint("MissingPermission")
    private void tryReflectionBatteryLevel(BluetoothDevice device) {
        try {
            Method getBatteryLevelMethod = device.getClass().getMethod("getBatteryLevel");
            Integer level = (Integer) getBatteryLevelMethod.invoke(device);

            if (level != null && level >= 0 && level <= 100) {
                Log.d(TAG, "Reflection: Battery level for " + device.getName() + " is " + level + "%");
                String deviceName = device.getName() != null ? device.getName() : device.getAddress();
                boolean isCharging = getChargingStatusViaReflection(device);
                saveBatteryRecord(deviceName, level, isCharging);
                checkThresholds(deviceName, level, isCharging);
            }
        } catch (NoSuchMethodException e) {
            Log.d(TAG, "Device does not support getBatteryLevel() method");
        } catch (Exception e) {
            Log.e(TAG, "Error invoking getBatteryLevel via reflection", e);
        }
    }

    /**
     * Manual refresh: force poll all connected devices for battery levels.
     * Can be called from MainActivity when user clicks "Refresh".
     */
    public void manualRefreshDeviceBatteries() {
        databaseExecutor.execute(() -> {
            BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            if (bluetoothManager == null) return;

            BluetoothAdapter bluetoothAdapter = bluetoothManager.getAdapter();
            if (bluetoothAdapter == null) return;

            if (!hasBluetoothConnectPermission()) return;

            try {
                List<BluetoothDevice> connectedDevices = bluetoothManager.getConnectedDevices(BluetoothProfile.GATT);
                for (BluetoothDevice device : connectedDevices) {
                    attemptBatteryLevelViaBleOrReflection(device);
                }
            } catch (SecurityException e) {
                Log.e(TAG, "Permission error during manual refresh", e);
            }
        });
    }

    private void saveBatteryRecord(String deviceName, int level) {
        saveBatteryRecord(deviceName, level, false);
    }

    private void saveBatteryRecord(String deviceName, int level, boolean isCharging) {
        databaseExecutor.execute(() -> AppDatabase.getInstance(getApplicationContext())
                .batteryDao()
                .insertRecord(new BatteryRecord(
                        deviceName != null ? deviceName : "Unknown device",
                        level,
                        isCharging)));
    }

    private void sendBatteryNotification(String deviceName, int level) {
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager == null) return;

        Log.d(TAG, "Sending 90% battery alert for: " + deviceName + " Level: " + level + "%");

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID + "_Alert")
                .setContentTitle("⚡ Battery Alert: " + deviceName)
                .setContentText(level + "% charge done.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .setTimeoutAfter(5000) // Dismiss the notification automatically after 5 sec
                .setAutoCancel(true)
                .setVibrate(new long[]{0, 300, 100, 300});

        notificationManager.notify(ALERT_NOTIFICATION_ID, builder.build());
    }

    private void startAlarm(String deviceName, int level) {
        // Send high-priority alarm notification with Dismiss button
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager == null) return;

        Intent dismissIntent = new Intent(this, BatteryMonitoringService.class);
        dismissIntent.setAction("DISMISS_ALARM");
        PendingIntent dismissPI = PendingIntent.getService(this, 0, dismissIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent fullScreenIntent = new Intent(this, com.example.batterypro.MainActivity.class);
        PendingIntent fullScreenPI = PendingIntent.getActivity(this, 0, fullScreenIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, ALARM_CHANNEL_ID)
                .setContentTitle("BATTERY FULL: " + deviceName)
                .setContentText("Battery level: " + level + "% - Alarm Active!")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setOngoing(true) // Prevent swiping away
                .setAutoCancel(false)
                .setFullScreenIntent(fullScreenPI, true) // Force heads-up
                .setVibrate(new long[]{0, 500, 200, 500})
                .setLights(0xFF0000, 1000, 1000)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", dismissPI);

        notificationManager.notify(ALARM_NOTIFICATION_ID, builder.build());

        // Start looping alarm
        if (alarmPlayer == null) {
            alarmPlayer = MediaPlayer.create(this, Settings.System.DEFAULT_ALARM_ALERT_URI);
            if (alarmPlayer != null) {
                alarmPlayer.setLooping(true);
                try {
                    alarmPlayer.start();
                } catch (Exception e) {
                    Log.e(TAG, "Error starting alarm", e);
                }
            }
        }
    }

    private void stopAlarm() {
        if (alarmPlayer != null) {
            if (alarmPlayer.isPlaying()) {
                alarmPlayer.stop();
            }
            alarmPlayer.release();
            alarmPlayer = null;
        }
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null) {
            notificationManager.cancel(ALARM_NOTIFICATION_ID);
        }
    }

    private void stopMonitoring() {
        stopAlarm();
        closeActiveGatt();
        stopForeground(true);
        stopSelf();
    }

    @SuppressLint("MissingPermission")
    private void closeActiveGatt() {
        if (activeGatt != null) {
            activeGatt.close();
            activeGatt = null;
        }
    }

    @SuppressLint("MissingPermission")
    private void closeGatt(BluetoothGatt gatt) {
        if (gatt != null) {
            gatt.close();
        }
        if (gatt == activeGatt) {
            activeGatt = null;
        }
    }

    private void safeDisconnect(BluetoothGatt gatt) {
        if (!hasBluetoothConnectPermission()) {
            closeGatt(gatt);
            return;
        }

        try {
            gatt.disconnect();
        } catch (SecurityException ignored) {
            // Ignore and close below.
        }
        closeGatt(gatt);
    }

    private void updateForegroundStatus(String text) {
        startForeground(NOTIFICATION_ID, buildNotification("Monitoring Active", text));
    }

    private Notification buildNotification(String title, String text) {
        Intent stopIntent = new Intent(this, BatteryMonitoringService.class);
        stopIntent.setAction("STOP");
        PendingIntent stopPI = PendingIntent.getService(this, 0, stopIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Service", stopPI)
                .build();
    }

    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Regular monitoring channel
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "ChargeGuard Monitoring",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Battery monitoring notifications");

            // High-priority alert channel for 90%
            NotificationChannel alertChannel = new NotificationChannel(
                    CHANNEL_ID + "_Alert",
                    "ChargeGuard Alerts",
                    NotificationManager.IMPORTANCE_HIGH);
            alertChannel.setDescription("High-priority battery alerts");
            alertChannel.enableVibration(true);

            // High-priority alarm channel
            NotificationChannel alarmChannel = new NotificationChannel(
                    ALARM_CHANNEL_ID,
                    "ChargeGuard Alarms",
                    NotificationManager.IMPORTANCE_HIGH);
            alarmChannel.setDescription("High-priority battery full alerts");
            alarmChannel.enableVibration(true);
            alarmChannel.enableLights(true);
            alarmChannel.setLightColor(0xFF0000);

            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(channel);
                notificationManager.createNotificationChannel(alertChannel);
                notificationManager.createNotificationChannel(alarmChannel);
            }
        }
    }

    /**
     * Monitor demo device if enabled
     * Reads state from SharedPreferences and triggers notifications/alarms
     */
    private void monitorDemoDevice() {
        android.content.SharedPreferences prefs = getSharedPreferences("ChargeGuardDemo", Context.MODE_PRIVATE);
        if (prefs.getBoolean("demo_enabled", false)) {
            int battery = prefs.getInt("demo_battery", 0);
            boolean isCharging = prefs.getBoolean("demo_charging", false);
            Log.d(TAG, "Demo Device Monitoring: Battery=" + battery + "%, Charging=" + isCharging);
            checkThresholds("🧪 Demo Device (Testing)", battery, isCharging);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

