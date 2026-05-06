package com.example.batterypro.data;

import androidx.annotation.Keep;
import androidx.room.Entity;
import androidx.room.PrimaryKey;
import androidx.room.Ignore;

@Keep
@Entity(tableName = "battery_history")
public class BatteryRecord {
    @PrimaryKey(autoGenerate = true)
    @Keep
    public int id;
    public String deviceName;
    public int level;
    public long timestamp;
    public boolean isCharging;

    public BatteryRecord(String deviceName, int level) {
        this.deviceName = deviceName;
        this.level = level;
        this.timestamp = System.currentTimeMillis();
        this.isCharging = false;
    }

    @Ignore
    public BatteryRecord(String deviceName, int level, boolean isCharging) {
        this.deviceName = deviceName;
        this.level = level;
        this.timestamp = System.currentTimeMillis();
        this.isCharging = isCharging;
    }

    public int getId() {
        return id;
    }

    @Override
    public String toString() {
        return "BatteryRecord{" +
                "id=" + id +
                ", deviceName='" + deviceName + '\'' +
                ", level=" + level +
                ", timestamp=" + timestamp +
                ", isCharging=" + isCharging +
                '}';
    }
}