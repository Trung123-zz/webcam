package com.example.webcam;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.webcam.databinding.ActivitySensorBinding;

import java.util.List;
import java.util.Locale;

public class SensorActivity extends AppCompatActivity implements SensorEventListener {

    private static final float ALPHA = 0.8f;

    private ActivitySensorBinding binding;
    private SensorManager sm;
    private Sensor accel;
    private Sensor light;
    private Sensor magnet;

    private final float[] gravity = new float[3];
    private final float[] linear = new float[3];
    private final float[] accelValues = new float[3];
    private final float[] magnetValues = new float[3];
    private boolean hasAccel = false;
    private boolean hasMagnet = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySensorBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sm != null) {
            accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            light = sm.getDefaultSensor(Sensor.TYPE_LIGHT);
            magnet = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            loadSensorList();
        }

        binding.btnBack.setOnClickListener(v -> finish());
    }

    private void loadSensorList() {
        List<Sensor> sensors = sm.getSensorList(Sensor.TYPE_ALL);
        StringBuilder sb = new StringBuilder();
        for (Sensor s : sensors) {
            sb.append(s.getName())
                    .append(" | ").append(s.getStringType())
                    .append(" | ").append(s.getVendor())
                    .append(" | max ").append(s.getMaximumRange())
                    .append('\n');
        }
        binding.tvSensors.setText(sb.toString());

        if (sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) == null) {
            Toast.makeText(this, "Máy không có con quay hồi chuyển", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sm == null) {
            return;
        }
        if (accel != null) {
            sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI);
        }
        if (light != null) {
            sm.registerListener(this, light, SensorManager.SENSOR_DELAY_UI);
        }
        if (magnet != null) {
            sm.registerListener(this, magnet, SensorManager.SENSOR_DELAY_UI);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sm != null) {
            sm.unregisterListener(this); // tiết kiệm pin
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_ACCELEROMETER) {
            float x = event.values[0];
            float y = event.values[1];
            float z = event.values[2];
            binding.tvXyz.setText(String.format(Locale.US,
                    "Gia tốc kế: x=%.2f  y=%.2f  z=%.2f", x, y, z));

            // Lọc thông thấp / thông cao tách trọng lực khỏi chuyển động
            for (int i = 0; i < 3; i++) {
                gravity[i] = ALPHA * gravity[i] + (1 - ALPHA) * event.values[i];
                linear[i] = event.values[i] - gravity[i];
            }
            binding.tvLinear.setText(String.format(Locale.US,
                    "Gia tốc tuyến tính: x=%.2f  y=%.2f  z=%.2f",
                    linear[0], linear[1], linear[2]));

            System.arraycopy(event.values, 0, accelValues, 0, 3);
            hasAccel = true;
            updateCompass();
        } else if (type == Sensor.TYPE_LIGHT) {
            float lux = event.values[0];
            binding.tvLight.setText(String.format(Locale.US, "Cảm biến ánh sáng: %.1f lx", lux));
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, magnetValues, 0, 3);
            hasMagnet = true;
            updateCompass();
        }
    }

    private void updateCompass() {
        if (!hasAccel || !hasMagnet) {
            return;
        }
        float[] r = new float[9];
        float[] orientation = new float[3];
        if (SensorManager.getRotationMatrix(r, null, accelValues, magnetValues)) {
            SensorManager.getOrientation(r, orientation);
            float azimuth = (float) Math.toDegrees(orientation[0]);
            if (azimuth < 0) {
                azimuth += 360f;
            }
            binding.tvCompass.setText(String.format(Locale.US, "La bàn (Azimuth): %.0f°", azimuth));
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // SENSOR_STATUS_UNRELIABLE / ACCURACY_LOW / MEDIUM / HIGH
    }
}
