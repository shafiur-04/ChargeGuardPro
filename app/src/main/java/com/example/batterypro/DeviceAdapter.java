package com.example.batterypro;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;
import java.util.Objects;

/**
 * DeviceAdapter - RecyclerView adapter for displaying paired/connected Bluetooth devices
 * Also handles demo devices for testing purposes
 * Uses ListAdapter with DiffUtil for efficient list updates
 */
public class DeviceAdapter extends ListAdapter<Object, DeviceAdapter.ViewHolder> {

    public DeviceAdapter() {
        super(new DiffUtil.ItemCallback<Object>() {
            @Override
            public boolean areItemsTheSame(@NonNull Object oldItem, @NonNull Object newItem) {
                String oldAddr = getAddress(oldItem);
                String newAddr = getAddress(newItem);
                return Objects.equals(oldAddr, newAddr);
            }

            @Override
            public boolean areContentsTheSame(@NonNull Object oldItem, @NonNull Object newItem) {
                String oldName = getName(oldItem);
                String newName = getName(newItem);
                String oldAddr = getAddress(oldItem);
                String newAddr = getAddress(newItem);
                boolean sameBase = Objects.equals(oldName, newName) && Objects.equals(oldAddr, newAddr);

                if (oldItem instanceof DemoDevice && newItem instanceof DemoDevice) {
                    DemoDevice d1 = (DemoDevice) oldItem;
                    DemoDevice d2 = (DemoDevice) newItem;
                    return sameBase && d1.getBatteryLevel() == d2.getBatteryLevel() && d1.isCharging() == d2.isCharging();
                }
                return sameBase;
            }

            private String getAddress(Object obj) {
                if (obj instanceof DemoDevice) {
                    return ((DemoDevice) obj).getAddress();
                } else if (obj instanceof BluetoothDevice) {
                    return ((BluetoothDevice) obj).getAddress();
                }
                return "";
            }

            @SuppressLint("MissingPermission")
            private String getName(Object obj) {
                if (obj instanceof DemoDevice) {
                    return ((DemoDevice) obj).getName();
                } else if (obj instanceof BluetoothDevice) {
                    return ((BluetoothDevice) obj).getName();
                }
                return "";
            }
        });
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.device_item, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Object device = getItem(position);
        String name = "Unknown Device";
        String address = "Unavailable";
        int batteryLevel = 0;
        boolean isCharging = false;

        if (device instanceof DemoDevice) {
            // Handle demo device
            DemoDevice demoDevice = (DemoDevice) device;
            name = demoDevice.getName();
            address = demoDevice.getAddress();
            batteryLevel = demoDevice.getBatteryLevel();
            isCharging = demoDevice.isCharging();
        } else if (device instanceof BluetoothDevice) {
            // Handle real Bluetooth device
            BluetoothDevice btDevice = (BluetoothDevice) device;
            
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || ContextCompat.checkSelfPermission(holder.itemView.getContext(), Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED) {
                try {
                    String deviceName = btDevice.getName();
                    if (deviceName != null && !deviceName.trim().isEmpty()) {
                        name = deviceName;
                    }
                    address = btDevice.getAddress();

                    // Get battery level via reflection
                    try {
                        Object levelObj = btDevice.getClass().getMethod("getBatteryLevel").invoke(btDevice);
                        if (levelObj != null && levelObj instanceof Integer) {
                            int level = (Integer) levelObj;
                            if (level >= 0 && level <= 100) {
                                batteryLevel = level;
                            }
                        }
                    } catch (Exception ignored) {}

                    // Get charging state via reflection
                    boolean foundChargingState = false;
                    try {
                        Object stateObj = btDevice.getClass().getMethod("getBatteryState").invoke(btDevice);
                        if (stateObj != null && stateObj instanceof Integer) {
                            int state = (Integer) stateObj;
                            isCharging = (state == 1 || state == 4);
                            foundChargingState = true;
                        }
                    } catch (Exception ignored) {}

                    if (!foundChargingState) {
                        try {
                            Object isChargingObj = btDevice.getClass().getMethod("isCharging").invoke(btDevice);
                            if (isChargingObj != null && isChargingObj instanceof Boolean) {
                                isCharging = (Boolean) isChargingObj;
                            }
                        } catch (Exception ignored) {}
                    }
                } catch (SecurityException ignored) {
                    // Keep fallback values when permission is revoked at runtime.
                }
            }
        }

        holder.name.setText(name);
        holder.address.setText(address);
        holder.batteryLevel.setText("Battery: " + batteryLevel + "%");
        holder.chargingStatus.setText(isCharging ? "🔌 Charging" : "🔋 Not Charging");
        holder.chargingStatus.setTextColor(isCharging ? 0xFF4CAF50 : 0xFFFF9800); // Green=Charging, Orange=Not
        holder.batteryProgress.setProgress(batteryLevel);

        // Set battery percentage inside the circle for demo devices
        if (device instanceof DemoDevice) {
            holder.batteryPercentInside.setText(batteryLevel + "%");
        } else {
            holder.batteryPercentInside.setText("");
        }
    }


    public static class ViewHolder extends RecyclerView.ViewHolder {
        TextView name, address, batteryLevel, chargingStatus;
        ProgressBar batteryProgress;
        TextView batteryPercentInside;

        public ViewHolder(View view) {
            super(view);
            name = view.findViewById(R.id.tvDeviceName);
            address = view.findViewById(R.id.tvDeviceAddress);
            batteryLevel = view.findViewById(R.id.tvBatteryLevel);
            chargingStatus = view.findViewById(R.id.tvChargingStatus);
            batteryProgress = view.findViewById(R.id.pbBatteryCircle);
            batteryPercentInside = view.findViewById(R.id.tvBatteryPercentInside);
        }
    }
}