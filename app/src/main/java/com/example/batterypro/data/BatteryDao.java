package com.example.batterypro.data;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import java.util.List;

@Dao
public interface BatteryDao {
    @Insert
    void insertRecord(BatteryRecord record);

    @Query("SELECT * FROM battery_history WHERE timestamp > :timeLimit ORDER BY timestamp ASC")
    List<BatteryRecord> getRecentHistory(long timeLimit);

    @Query("DELETE FROM battery_history WHERE deviceName = :deviceName")
    void deleteRecordsForDevice(String deviceName);
}