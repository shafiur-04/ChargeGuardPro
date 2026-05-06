package com.example.batterypro;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.example.batterypro.databinding.ActivityMainBinding;
import com.example.batterypro.service.BatteryMonitoringService;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.bluetooth.BluetoothProfile;
import android.graphics.Color;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.components.Legend;
import com.github.mikephil.charting.formatter.ValueFormatter;
import com.github.mikephil.charting.interfaces.datasets.ILineDataSet;
import com.example.batterypro.data.AppDatabase;
import com.example.batterypro.data.BatteryRecord;
import android.widget.SeekBar;
import android.widget.TextView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.view.View;
import android.view.LayoutInflater;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.button.MaterialButton;

/**
 * MainActivity - Main UI for ChargeGuard Pro
 * Handles:
 * - Permission requests (Bluetooth, Notifications)
 * - Display paired/connected Bluetooth devices
 * - Start/stop battery monitoring service
 * - Show battery history chart (last 24 hours)
 */
public class MainActivity extends AppCompatActivity {
    private ActivityMainBinding binding;
    private BluetoothAdapter bluetoothAdapter;
    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor();
    private DemoDevice demoDevice;
    private boolean demoModeEnabled = false;
    private android.os.Handler demoChargeHandler;
    private Runnable demoChargeRunnable;
    private int currentTimeScale = 1; // 0=Sec, 1=Min, 2=Hr
    private int lastRenderedScale = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        BluetoothManager manager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        if (manager != null) {
            bluetoothAdapter = manager.getAdapter();
        }

        // Load demo device state if exists
        loadDemoDeviceState();

        setupUI();
        requestPermissions();
        refreshDeviceList();
        loadBatteryChart();
    }

    private void setupUI() {
        binding.rvDevices.setLayoutManager(new LinearLayoutManager(this));

        // BT Settings Button (The "Pair Device" option)
        binding.btnPairNew.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            startActivity(intent);
            Toast.makeText(this, "Pair your device in Settings, then return here", Toast.LENGTH_LONG).show();
        });

        // Demo Mode Button - Toggle demo device
        binding.btnDemo.setOnClickListener(v -> toggleDemoMode());

        // Start Monitoring Button
        binding.btnStartMonitor.setOnClickListener(v -> startMonitoring());

        // Manual Refresh Button (force-poll devices)
        binding.btnRefresh.setOnClickListener(v -> {
            refreshDeviceList();
            loadBatteryChart();
            Toast.makeText(this, "Refreshing device list...", Toast.LENGTH_SHORT).show();
        });

        binding.toggleChartTime.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                if (checkedId == R.id.btnChartSec) currentTimeScale = 0;
                else if (checkedId == R.id.btnChartHr) currentTimeScale = 2;
                else currentTimeScale = 1; // Min
                loadBatteryChart();
            }
        });

        // Full Screen Chart Button
        binding.btnFullScreenChart.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, ChartActivity.class);
            startActivity(intent);
        });
    }

    private void startMonitoring() {
        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        if (bluetoothManager == null) {
            Toast.makeText(this, "Bluetooth not available", Toast.LENGTH_SHORT).show();
            return;
        }

        BluetoothAdapter bluetoothAdapter = bluetoothManager.getAdapter();

        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            Toast.makeText(this, "Please enable Bluetooth", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!hasBluetoothConnectPermission()) {
            Toast.makeText(this, "Bluetooth permission is required", Toast.LENGTH_SHORT).show();
            return;
        }

        Set<BluetoothDevice> pairedDevices;
        try {
            pairedDevices = bluetoothAdapter.getBondedDevices();
        } catch (SecurityException ignored) {
            Toast.makeText(this, "Bluetooth permission is required", Toast.LENGTH_SHORT).show();
            return;
        }

        // If demo mode is enabled OR there are paired devices
        if (demoModeEnabled || !pairedDevices.isEmpty()) {
            // Save current demo device state to SharedPreferences for service
            if (demoModeEnabled && demoDevice != null) {
                saveDemoDeviceState();
            }

            // Start service
            Intent serviceIntent = new Intent(this, BatteryMonitoringService.class);
            serviceIntent.setAction("ACTION_START_MONITORING");

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }

            binding.tvStatus.setText(R.string.service_status_running);
            binding.tvStatus.setTextColor(Color.GREEN);
            Toast.makeText(this, "Battery monitoring started", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "No devices to monitor (enable demo mode or pair a device)", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshDeviceList() {
        List<Object> allDevices = new ArrayList<>();

        // Add demo device if enabled
        if (demoModeEnabled) {
            allDevices.add(demoDevice);
        }

        if (bluetoothAdapter != null && bluetoothAdapter.isEnabled() && hasBluetoothConnectPermission()) {
            // Get all paired devices first
            Set<BluetoothDevice> pairedDevices = new java.util.HashSet<>();
            try {
                pairedDevices = bluetoothAdapter.getBondedDevices();
            } catch (SecurityException ignored) {
                return;
            }

            // Filter to only include devices with battery info (connected devices)
            for (BluetoothDevice device : pairedDevices) {
                try {
                    // Check if device has a valid battery level (indicating it's connected and active)
                    int level = getBatteryLevel(device);
                    if (level >= 0) {
                        allDevices.add(device);

                        // Save Bluetooth device record to database for charting
                        @SuppressLint("MissingPermission")
                        String deviceName = device.getName() != null ? device.getName() : device.getAddress();
                        databaseExecutor.execute(() -> {
                            AppDatabase.getInstance(getApplicationContext())
                                    .batteryDao()
                                    .insertRecord(new BatteryRecord(deviceName, level, false));
                        });
                    }
                } catch (Exception ignored) {
                    // Skip devices that don't provide battery info
                }
            }
        }

        if (binding.rvDevices.getAdapter() == null) {
            DeviceAdapter adapter = new DeviceAdapter();
            binding.rvDevices.setAdapter(adapter);
        }

        if (binding.rvDevices.getAdapter() instanceof DeviceAdapter) {
            ((DeviceAdapter) binding.rvDevices.getAdapter()).submitList(allDevices);
        }

        // Toggle visibility of empty state message
        if (allDevices.isEmpty()) {
            binding.rvDevices.setVisibility(android.view.View.GONE);
            binding.tvEmptyState.setVisibility(android.view.View.VISIBLE);
        } else {
            binding.rvDevices.setVisibility(android.view.View.VISIBLE);
            binding.tvEmptyState.setVisibility(android.view.View.GONE);
        }
    }

    /**
     * Get battery level from device via reflection
     */
    @SuppressLint("MissingPermission")
    private int getBatteryLevel(BluetoothDevice device) {
        try {
            return (Integer) device.getClass().getMethod("getBatteryLevel").invoke(device);
        } catch (Exception e) {
            return -1;
        }
    }

    private void loadBatteryChart() {
        databaseExecutor.execute(() -> {
            long last24Hours = System.currentTimeMillis() - (24 * 60 * 60 * 1000L);
            List<BatteryRecord> history = AppDatabase.getInstance(getApplicationContext())
                    .batteryDao()
                    .getRecentHistory(last24Hours);

            runOnUiThread(() -> {
                if (history.isEmpty()) {
                    binding.chartBattery.clear();
                    binding.chartBattery.setNoDataText("No charging history available yet.");
                    binding.chartBattery.invalidate();
                    return;
                }

                Map<String, List<Entry>> deviceEntries = new HashMap<>();
                long startTime = history.get(0).timestamp; // Will use as reference time

                for (BatteryRecord record : history) {
                    List<Entry> entries = deviceEntries.get(record.deviceName);
                    if (entries == null) {
                        entries = new ArrayList<>();
                        deviceEntries.put(record.deviceName, entries);
                    }
                    float timeVal;
                    if (currentTimeScale == 0) timeVal = (record.timestamp - startTime) / 1000f; // Sec
                    else if (currentTimeScale == 2) timeVal = (record.timestamp - startTime) / (1000f * 60f * 60f); // Hr
                    else timeVal = (record.timestamp - startTime) / (1000f * 60f); // Min
                    
                    entries.add(new Entry(timeVal, record.level));
                }

                LineData currentData = binding.chartBattery.getData();
                boolean needsFullRefresh = currentData == null || currentData.getDataSetCount() != deviceEntries.size() || lastRenderedScale != currentTimeScale;

                if (needsFullRefresh) {
                    lastRenderedScale = currentTimeScale;
                    List<ILineDataSet> dataSets = new ArrayList<>();
                    int[] colors = {Color.parseColor("#4F46E5"), Color.parseColor("#10B981"),
                                    Color.parseColor("#F59E0B"), Color.parseColor("#EC4899"),
                                    Color.parseColor("#8B5CF6")};
                    int colorIndex = 0;

                    for (Map.Entry<String, List<Entry>> entry : deviceEntries.entrySet()) {
                        LineDataSet set = new LineDataSet(entry.getValue(), entry.getKey());
                        set.setColor(colors[colorIndex % colors.length]);
                        set.setLineWidth(3f);
                        set.setDrawCircles(false); // remove clutter
                        set.setDrawValues(false);
                        set.setMode(LineDataSet.Mode.CUBIC_BEZIER); // smooth curves
                        set.setDrawFilled(true);
                        set.setFillColor(colors[colorIndex % colors.length]);
                        set.setFillAlpha(50);
                        dataSets.add(set);
                        colorIndex++;
                    }

                    LineData data = new LineData(dataSets);
                    binding.chartBattery.setData(data);

                    // Chart overall styling
                    binding.chartBattery.getDescription().setEnabled(false);
                    binding.chartBattery.setDrawGridBackground(false);
                    binding.chartBattery.getAxisRight().setEnabled(false);
                    binding.chartBattery.setTouchEnabled(true);
                    binding.chartBattery.setDragEnabled(true);
                    binding.chartBattery.setScaleEnabled(true);
                    binding.chartBattery.setPinchZoom(true);
                    binding.chartBattery.setExtraOffsets(0, 0, 0, 10);

                    XAxis xAxis = binding.chartBattery.getXAxis();
                    xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
                    xAxis.setDrawGridLines(false);
                    
                    if (currentTimeScale == 0) {
                        xAxis.setGranularity(5f);
                    } else {
                        xAxis.setGranularity(1f);
                    }
                    
                    xAxis.setTextColor(Color.parseColor("#64748B"));
                    xAxis.setValueFormatter(new ValueFormatter() {
                        @Override
                        public String getFormattedValue(float value) {
                            String unit = "min";
                            if (currentTimeScale == 0) unit = "s";
                            else if (currentTimeScale == 2) unit = "h";
                            return String.format(java.util.Locale.getDefault(), "%.0f %s", value, unit);
                        }
                    });

                    YAxis leftAxis = binding.chartBattery.getAxisLeft();
                    leftAxis.setAxisMinimum(0f);
                    leftAxis.setAxisMaximum(105f); // Pad the top slightly
                    leftAxis.setDrawGridLines(true);
                    leftAxis.setGridColor(Color.parseColor("#E2E8F0"));
                    leftAxis.setTextColor(Color.parseColor("#64748B"));
                    leftAxis.setAxisLineColor(Color.TRANSPARENT);

                    Legend legend = binding.chartBattery.getLegend();
                    legend.setVerticalAlignment(Legend.LegendVerticalAlignment.TOP);
                    legend.setHorizontalAlignment(Legend.LegendHorizontalAlignment.RIGHT);
                    legend.setOrientation(Legend.LegendOrientation.VERTICAL);
                    legend.setDrawInside(false);
                    legend.setForm(Legend.LegendForm.LINE);
                    legend.setTextColor(Color.parseColor("#475569"));

                    binding.chartBattery.fitScreen(); // Reset zoom state when scale changes
                    binding.chartBattery.animateX(300); // add simple animation instead of just invalidating instantly
                } else {
                    // Update formatter if scale changed
                    binding.chartBattery.getXAxis().setValueFormatter(new ValueFormatter() {
                        @Override
                        public String getFormattedValue(float value) {
                            String unit = "min";
                            if (currentTimeScale == 0) unit = "s";
                            else if (currentTimeScale == 2) unit = "h";
                            return String.format(java.util.Locale.getDefault(), "%.0f %s", value, unit);
                        }
                    });
                    
                    // Fast dynamic update for existing lines
                    for (Map.Entry<String, List<Entry>> entry : deviceEntries.entrySet()) {
                        ILineDataSet set = currentData.getDataSetByLabel(entry.getKey(), true);
                        if (set instanceof LineDataSet) {
                            ((LineDataSet) set).setValues(entry.getValue());
                        }
                    }
                    currentData.notifyDataChanged();
                    binding.chartBattery.notifyDataSetChanged();
                    binding.chartBattery.invalidate();
                }
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDeviceList();
        loadBatteryChart();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        databaseExecutor.shutdown();
    }

    private void requestPermissions() {
        List<String> permissionsToRequest = new ArrayList<>();

        // Bluetooth permissions (Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        }

        // Post notifications (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }

        if (!permissionsToRequest.isEmpty()) {
            ActivityCompat.requestPermissions(this,
                    permissionsToRequest.toArray(new String[0]), 100);
        }
    }

    private boolean hasBluetoothConnectPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Toggle demo mode - shows/hides demo device for testing
     */
    private void toggleDemoMode() {
        if (!demoModeEnabled) {
            // Enable demo mode
            demoDevice = new DemoDevice(50, false); // Start at 50%, not charging
            demoModeEnabled = true;
            binding.btnDemo.setText("🧪 Demo: ON (Battery 50%)");
            saveDemoDeviceState();
            refreshDeviceList();
            showDemoModeDialog();
            Toast.makeText(this, "Demo mode enabled! Use to test notifications.", Toast.LENGTH_LONG).show();
        } else {
            // Disable demo mode
            demoModeEnabled = false;
            demoDevice = null;
            binding.btnDemo.setText("🧪 Enable Demo Mode");
            clearDemoDeviceState();
            refreshDeviceList();
            Toast.makeText(this, "Demo mode disabled", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Save demo device state to SharedPreferences
     */
    private void saveDemoDeviceState() {
        if (demoDevice != null && demoModeEnabled) {
            android.content.SharedPreferences prefs = getSharedPreferences("ChargeGuardDemo", Context.MODE_PRIVATE);
            prefs.edit()
                    .putBoolean("demo_enabled", true)
                    .putInt("demo_battery", demoDevice.getBatteryLevel())
                    .putBoolean("demo_charging", demoDevice.isCharging())
                    .apply();
        }
    }

    /**
     * Clear demo device state from SharedPreferences
     */
    private void clearDemoDeviceState() {
        android.content.SharedPreferences prefs = getSharedPreferences("ChargeGuardDemo", Context.MODE_PRIVATE);
        prefs.edit().clear().apply();
        stopDemoChargingLoop();

        databaseExecutor.execute(() -> {
            AppDatabase.getInstance(getApplicationContext())
                    .batteryDao()
                    .deleteRecordsForDevice("Demo Device");
            loadBatteryChart();
        });
    }

    private void updateDemoState(int level, boolean isCharging) {
        demoDevice = new DemoDevice(level, isCharging);
        binding.btnDemo.setText("🧪 Demo: ON (Battery " + level + "%)");
        saveDemoDeviceState();
        refreshDeviceList();
        
        // Save record into database for the chart to read
        databaseExecutor.execute(() -> {
            AppDatabase.getInstance(getApplicationContext())
                    .batteryDao()
                    .insertRecord(new BatteryRecord("Demo Device", level, isCharging));
        });

        if (isCharging && level < 100) {
            startDemoChargingLoop();
        } else {
            stopDemoChargingLoop();
        }

        // Notify polling service
        Intent intent = new Intent(this, BatteryMonitoringService.class);
        intent.setAction("ACTION_DEMO_UPDATE");
        startService(intent);
        
        loadBatteryChart();
    }

    private void startDemoChargingLoop() {
        if (demoChargeHandler == null) {
            demoChargeHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        }
        if (demoChargeRunnable == null) {
            demoChargeRunnable = new Runnable() {
                @Override
                public void run() {
                    if (demoDevice != null && demoDevice.isCharging() && demoDevice.getBatteryLevel() < 100) {
                        int newLevel = demoDevice.getBatteryLevel() + 1;
                        // DO NOT mutate demoDevice.setBatteryLevel(newLevel) here
                        // Let updateDemoState construct a fresh demoDevice for DiffUtil to recognize the unmutated old item.
                        updateDemoState(newLevel, true);
                    }
                }
            };
        } else {
            demoChargeHandler.removeCallbacks(demoChargeRunnable);
        }
        // Increment 1% every 3 seconds for fast testing
        demoChargeHandler.postDelayed(demoChargeRunnable, 3000);
    }

    private void stopDemoChargingLoop() {
        if (demoChargeHandler != null && demoChargeRunnable != null) {
            demoChargeHandler.removeCallbacks(demoChargeRunnable);
        }
    }

    /**
     * Load demo device state from SharedPreferences
     */
    private void loadDemoDeviceState() {
        android.content.SharedPreferences prefs = getSharedPreferences("ChargeGuardDemo", Context.MODE_PRIVATE);
        if (prefs.getBoolean("demo_enabled", false)) {
            int battery = prefs.getInt("demo_battery", 50);
            boolean charging = prefs.getBoolean("demo_charging", false);
            demoDevice = new DemoDevice(battery, charging);
            demoModeEnabled = true;
            binding.btnDemo.setText("🧪 Demo: ON (Battery " + battery + "%)");
        }
    }

    /**
     * Show dialog to control demo device battery and charging
     */
    private void showDemoModeDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered);

        View view = LayoutInflater.from(this).inflate(R.layout.dialog_demo_device, null);

        TextView tvBattery = view.findViewById(R.id.tvBattery);
        SeekBar sbBattery = view.findViewById(R.id.sbBattery);
        MaterialCheckBox cbCharging = view.findViewById(R.id.cbCharging);
        MaterialButton btn90 = view.findViewById(R.id.btn90);
        MaterialButton btn100 = view.findViewById(R.id.btn100);

        tvBattery.setText("Battery Level: " + demoDevice.getBatteryLevel() + "%");
        sbBattery.setProgress(demoDevice.getBatteryLevel());
        cbCharging.setChecked(demoDevice.isCharging());

        sbBattery.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (demoDevice != null && fromUser) {
                    tvBattery.setText("Battery Level: " + progress + "%");
                    updateDemoState(progress, demoDevice.isCharging());
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        cbCharging.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (demoDevice != null) {
                updateDemoState(demoDevice.getBatteryLevel(), isChecked);
            }
        });

        btn90.setOnClickListener(v -> {
            sbBattery.setProgress(90);
            tvBattery.setText("Battery Level: 90%");
            updateDemoState(90, demoDevice.isCharging());
            Toast.makeText(MainActivity.this, "Testing 90% notification...", Toast.LENGTH_SHORT).show();
        });

        btn100.setOnClickListener(v -> {
            sbBattery.setProgress(100);
            cbCharging.setChecked(true);
            tvBattery.setText("Battery Level: 100%");
            updateDemoState(100, true);
            Toast.makeText(MainActivity.this, "Testing 100% alarm...", Toast.LENGTH_SHORT).show();
        });

        builder.setView(view);

        androidx.appcompat.app.AlertDialog dialog = builder.create();

        // Hide default background to use custom transparent card view properly
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        dialog.show();

        // Setup close and disable buttons inside custom view
        TextView btnDisable = view.findViewById(R.id.btnDisable);
        TextView btnClose = view.findViewById(R.id.btnClose);

        if(btnDisable != null) {
            btnDisable.setOnClickListener(v -> {
                toggleDemoMode();
                dialog.dismiss();
            });
        }
        if(btnClose != null) {
            btnClose.setOnClickListener(v -> {
                saveDemoDeviceState();
                dialog.dismiss();
            });
        }
    }
}
