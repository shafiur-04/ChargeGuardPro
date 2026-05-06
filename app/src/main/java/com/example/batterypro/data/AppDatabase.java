package com.example.batterypro.data;

import android.content.Context;
import androidx.annotation.Keep;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

@Keep
@Database(entities = {BatteryRecord.class}, version = 1, exportSchema = false)
public abstract class AppDatabase extends RoomDatabase {
    private static AppDatabase instance;
    private static final Class<AppDatabase> TYPE = AppDatabase.class;

    @Keep
    public abstract BatteryDao batteryDao();

    @Keep
    public static synchronized AppDatabase getInstance(Context context) {
        if (instance == null) {
            instance = Room.databaseBuilder(context.getApplicationContext(),
                    AppDatabase.class, "battery_db").build();
        }
        return instance;
    }

    @SuppressWarnings("unused")
    private static void touch() {
        if (false) {
            AppDatabase database = getInstance(null);
            database.batteryDao();
        }
        TYPE.toString();
    }
}