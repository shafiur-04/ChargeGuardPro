package com.example.batterypro;

import android.os.Bundle;
import android.widget.ImageButton;
import androidx.appcompat.app.AppCompatActivity;
import com.example.batterypro.data.AppDatabase;
import com.example.batterypro.data.BatteryRecord;
import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.components.Legend;
import com.github.mikephil.charting.formatter.ValueFormatter;
import com.github.mikephil.charting.interfaces.datasets.ILineDataSet;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChartActivity extends AppCompatActivity {
    private LineChart chartBatteryFull;
    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chart);

        chartBatteryFull = findViewById(R.id.chartBatteryFull);
        ImageButton btnClose = findViewById(R.id.btnClose);

        btnClose.setOnClickListener(v -> finish());

        loadBatteryChart();
    }

    private void loadBatteryChart() {
        databaseExecutor.execute(() -> {
            long last24Hours = System.currentTimeMillis() - (24 * 60 * 60 * 1000L);
            List<BatteryRecord> history = AppDatabase.getInstance(getApplicationContext())
                    .batteryDao()
                    .getRecentHistory(last24Hours);

            runOnUiThread(() -> {
                if (history.isEmpty()) {
                    chartBatteryFull.clear();
                    chartBatteryFull.setNoDataText("No charging history available yet.");
                    chartBatteryFull.invalidate();
                    return;
                }

                Map<String, List<Entry>> deviceEntries = new HashMap<>();
                long startTime = history.get(0).timestamp;

                for (BatteryRecord record : history) {
                    List<Entry> entries = deviceEntries.computeIfAbsent(record.deviceName, k -> new ArrayList<>());
                    float timeInMinutes = (record.timestamp - startTime) / (1000f * 60f);
                    entries.add(new Entry(timeInMinutes, record.level));
                }

                List<ILineDataSet> dataSets = new ArrayList<>();
                int[] colors = {Color.parseColor("#4F46E5"), Color.parseColor("#10B981"),
                                Color.parseColor("#F59E0B"), Color.parseColor("#EC4899"),
                                Color.parseColor("#8B5CF6")};
                int colorIndex = 0;

                for (Map.Entry<String, List<Entry>> entry : deviceEntries.entrySet()) {
                    LineDataSet set = new LineDataSet(entry.getValue(), entry.getKey());
                    set.setColor(colors[colorIndex % colors.length]);
                    set.setLineWidth(3f);
                    set.setDrawCircles(false);
                    set.setDrawValues(false);
                    set.setMode(LineDataSet.Mode.CUBIC_BEZIER);
                    set.setDrawFilled(true);
                    set.setFillColor(colors[colorIndex % colors.length]);
                    set.setFillAlpha(50);
                    dataSets.add(set);
                    colorIndex++;
                }

                LineData data = new LineData(dataSets);
                chartBatteryFull.setData(data);

                // Styling
                chartBatteryFull.getDescription().setEnabled(false);
                chartBatteryFull.setDrawGridBackground(false);
                chartBatteryFull.getAxisRight().setEnabled(false);
                chartBatteryFull.setTouchEnabled(false);
                chartBatteryFull.setDragEnabled(false);
                chartBatteryFull.setScaleEnabled(false);
                chartBatteryFull.setPinchZoom(false);
                chartBatteryFull.setExtraOffsets(0, 0, 0, 10);

                XAxis xAxis = chartBatteryFull.getXAxis();
                xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
                xAxis.setDrawGridLines(false);
                xAxis.setGranularity(60f);
                xAxis.setLabelCount(5, true);
                xAxis.setTextColor(Color.parseColor("#64748B"));
                xAxis.setTextSize(10f);
                xAxis.setValueFormatter(new ValueFormatter() {
                    @Override
                    public String getFormattedValue(float value) {
                        long minutes = (long) value;
                        long hours = minutes / 60;
                        long mins = minutes % 60;
                        if (hours > 0) {
                            return String.format(java.util.Locale.getDefault(), "%dh%dm", hours, mins);
                        }
                        return String.format(java.util.Locale.getDefault(), "%dm", minutes);
                    }
                });

                YAxis leftAxis = chartBatteryFull.getAxisLeft();
                leftAxis.setAxisMinimum(0f);
                leftAxis.setAxisMaximum(105f);
                leftAxis.setDrawGridLines(true);
                leftAxis.setGridColor(Color.parseColor("#E2E8F0"));
                leftAxis.setTextColor(Color.parseColor("#64748B"));
                leftAxis.setAxisLineColor(Color.TRANSPARENT);

                Legend legend = chartBatteryFull.getLegend();
                legend.setVerticalAlignment(Legend.LegendVerticalAlignment.TOP);
                legend.setHorizontalAlignment(Legend.LegendHorizontalAlignment.RIGHT);
                legend.setOrientation(Legend.LegendOrientation.VERTICAL);
                legend.setDrawInside(false);
                legend.setForm(Legend.LegendForm.LINE);
                legend.setTextColor(Color.parseColor("#475569"));

                chartBatteryFull.animateX(500);
            });
        });
    }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        databaseExecutor.shutdown();
    }
}
