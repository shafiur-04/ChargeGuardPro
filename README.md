# ChargeGuard Pro - Advanced Battery Monitoring System

A professional-grade Android application for monitoring battery levels of the local device and connected Bluetooth peripherals with intelligent alerting and persistent history tracking.

## Features

### Core Functionality
- **Local Device Monitoring** - Track local device battery via BroadcastReceiver (ACTION_BATTERY_CHANGED)
- **Bluetooth Peripheral Monitoring** - Monitor connected BLE devices using standard Battery Service (UUID 0000180F)
- **Intelligent Battery Thresholds**
  - 90% Battery: Sends standard notification alert
  - 100% Battery: Triggers looping alarm with visual/audio feedback
- **Persistent History** - Room database stores 24-hour battery history per device
- **Material Design 3 UI** - Modern, responsive interface with LineChart visualization
- **Foreground Service** - Continuous monitoring with high-priority notification channel

## Architecture

### Data Layer (Room)
```
BatteryRecord Entity
├── id: Long (Primary Key, auto-increment)
├── deviceName: String
├── level: Int (0-100)
├── timestamp: Long
└── isCharging: Boolean

BatteryDao Interface
├── insertRecord(BatteryRecord)
└── getRecentHistory(timeLimit) → List<BatteryRecord>

AppDatabase Singleton
└── getInstance(Context) → AppDatabase
```

### Service Layer
**BatteryMonitoringService** (Foreground Service)
- Registers BatteryReceiver for battery change broadcasts
- Manages BLE GATT connections for Bluetooth devices
- Maintains active GATT connections with connected devices
- Handles battery threshold logic (notifications & alarms)
- Supports manual device refresh via `manualRefreshDeviceBatteries()`

**BatteryReceiver** (Broadcast Receiver)
- Listens for `ACTION_BATTERY_CHANGED` (local device)
- Listens for `android.bluetooth.device.action.BATTERY_LEVEL_CHANGED` (Bluetooth)
- Forwards battery updates to BatteryMonitoringService via Intent

### Battery Level Retrieval (Priority Order)

#### Primary: BLE GATT (Standard Battery Service)
```
Service UUID: 0000180F-0000-1000-8000-00805f9b34fb
Characteristic UUID: 00002A19-0000-1000-8000-00805f9b34fb
Format: UINT8 (0-100%)
```

#### Fallback: Reflection-based getBatteryLevel()
- Uses hidden `BluetoothDevice.getBatteryLevel()` method
- Available on many manufacturers' implementations
- Only invoked if BLE GATT service unavailable
- Gracefully catches exceptions for non-supporting devices

### UI Layer

**MainActivity**
- Permission management (Bluetooth Scan/Connect, Post Notifications)
- Paired device list (RecyclerView with DiffUtil)
- Battery history chart (MPAndroidChart LineChart)
- Manual refresh button for force-polling devices
- "Start Monitoring" button with validation

**DeviceAdapter**
- ListAdapter with DiffUtil for efficient updates
- Safe Bluetooth permission checks during binding
- Handles fallback text when permissions unavailable

**Layouts**
- `activity_main.xml` - Main UI with scrollable nested layout
- `device_item.xml` - Device list item with name & address

### Notification & Alerting

**Monitoring Channel (IMPORTANCE_LOW)**
- Ongoing foreground notification
- "Stop Service" action button
- Dynamic status text

**Alarm Channel (IMPORTANCE_MAX)**
- High-priority alert when battery reaches 100%
- Vibration pattern: `{0, 500, 200, 500}`
- Red light pulse: 1000ms on/off
- "Dismiss" action button to stop alarm
- Looping MediaPlayer with system alarm sound

## Permissions

### Required Permissions
- `android.permission.BLUETOOTH_CONNECT` (Android 12+)
- `android.permission.BLUETOOTH_SCAN` (Android 12+)
- `android.permission.POST_NOTIFICATIONS` (Android 13+)
- `android.permission.FOREGROUND_SERVICE` (Android 5+)
- `android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE` (Android 12+)

### Runtime Permission Handling
- Split requests by API level
- All permissions requested at app launch
- Graceful degradation if permissions denied
- Safe fallback values in UI when permissions unavailable

## Database Schema

**battery_history Table**
| Column | Type | Constraints |
|--------|------|-------------|
| id | INTEGER | PRIMARY KEY AUTOINCREMENT |
| deviceName | TEXT | NOT NULL |
| level | INTEGER | NOT NULL |
| timestamp | INTEGER | NOT NULL |
| isCharging | BOOLEAN | NOT NULL |

### Queries
```sql
-- Get last 24 hours of battery data for a device
SELECT * FROM battery_history 
WHERE timestamp > :timeLimit 
ORDER BY timestamp ASC
```

## Build Configuration

### Gradle Dependencies
```gradle
// Room Database
implementation("androidx.room:room-runtime:2.6.1")
annotationProcessor("androidx.room:room-compiler:2.6.1")

// MPAndroidChart
implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")

// Material Design
implementation("com.google.android.material:material:1.11.0")

// Lifecycle Service
implementation("androidx.lifecycle:lifecycle-service:2.6.2")
```

### Gradle Properties
```gradle
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url "https://jitpack.io" } // For MPAndroidChart
    }
}
```

## Implementation Highlights

### 1. Safe Bluetooth API Access
```java
// Permission-safe device name retrieval
private boolean hasBluetoothConnectPermission() {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
            || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
            == PackageManager.PERMISSION_GRANTED;
}
```

### 2. Dual Battery Level Retrieval
```java
// Try BLE GATT first
BluetoothGattService service = gatt.getService(BATTERY_SERVICE_UUID);
if (service != null) {
    // Read GATT characteristic
}

// Fallback to reflection
Method getBatteryLevelMethod = device.getClass().getMethod("getBatteryLevel");
Integer level = (Integer) getBatteryLevelMethod.invoke(device);
```

### 3. Efficient List Updates
```java
// DiffUtil-based ListAdapter
DeviceAdapter adapter = new DeviceAdapter();
adapter.submitList(deviceList); // Automatic diffing
```

### 4. Threshold-based Alerts
```java
private void checkThresholds(String name, int level) {
    if (level >= 90 && level < 100) {
        sendBatteryNotification(name, level);
    } else if (level >= 100) {
        startAlarm(name, level); // Looping alarm
    } else {
        stopAlarm();
    }
}
```

### 5. Database Operations Off Main Thread
```java
private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor();

private void saveBatteryRecord(String deviceName, int level, boolean isCharging) {
    databaseExecutor.execute(() -> 
        AppDatabase.getInstance(getApplicationContext())
            .batteryDao()
            .insertRecord(new BatteryRecord(deviceName, level, isCharging))
    );
}
```

## Usage Flow

1. **Launch App** → RequestPermissions (Android 12+/13+)
2. **Pair Device** → Click "Pair New Device" → Configure in Bluetooth Settings
3. **Start Monitoring** → Click "Start Monitoring" → Service enters foreground
4. **Monitor Battery** → Notification updates as device battery changes
5. **View History** → LineChart displays last 24 hours automatically
6. **Refresh Devices** → Click "Refresh Device Status" to force-poll

## API Levels

- **Min SDK**: 24 (Android 7.0)
- **Target SDK**: 36 (Android 15)
- **Compile SDK**: 36

## Key Techniques

✅ **BLE GATT Communication** - Standard Battery Service implementation
✅ **Reflection for Hidden APIs** - Safe fallback for non-BLE devices
✅ **BroadcastReceiver** - Real-time battery change detection
✅ **Foreground Service** - Continuous background monitoring
✅ **Room Database** - Persistent battery history
✅ **ViewBinding** - Type-safe UI references
✅ **ListAdapter with DiffUtil** - Efficient list updates
✅ **Material Design 3** - Modern UI components
✅ **Thread-safe Database Operations** - ExecutorService for Room
✅ **Runtime Permission Handling** - Android 12+/13+ compatibility

## License

This application is provided as-is for educational and professional use.

---

**ChargeGuard Pro** - Smart Battery Monitoring for Your Connected Devices

