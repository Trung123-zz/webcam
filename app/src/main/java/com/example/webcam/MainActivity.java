package com.example.webcam;

import android.Manifest;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.core.TorchState;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;

import com.example.webcam.databinding.ActivityMainBinding;
import com.google.android.material.snackbar.Snackbar;
import com.google.common.util.concurrent.ListenableFuture;

import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements SensorEventListener {

    private static final String TAG = "CameraLab";
    private static final float SHAKE_THRESHOLD_G = 2.5f; // ngưỡng (g)
    private static final long SHAKE_GAP_MS = 1000;       // chống lặp 1 giây

    private ActivityMainBinding binding;

    // CameraX
    private Camera camera;
    private ImageCapture imageCapture;
    private CameraSelector selector = CameraSelector.DEFAULT_BACK_CAMERA;
    private ExecutorService cameraExecutor;

    // Sensor (Lắc để chụp)
    private SensorManager sensorManager;
    private Sensor accelSensor;
    private long lastShake = 0;

    // Đăng ký launcher ở mức thuộc tính (TRƯỚC khi Activity STARTED)
    private final ActivityResultLauncher<String> requestCamera =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted) {
                            startCamera();
                        } else {
                            showPermissionDenied();
                        }
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        cameraExecutor = Executors.newSingleThreadExecutor();

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }

        setupButtons();
        checkAndStart();
    }

    private void setupButtons() {
        binding.btnCapture.setOnClickListener(v -> takePhoto());

        // Đổi camera trước / sau
        binding.btnSwitch.setOnClickListener(v -> {
            selector = (selector == CameraSelector.DEFAULT_BACK_CAMERA)
                    ? CameraSelector.DEFAULT_FRONT_CAMERA
                    : CameraSelector.DEFAULT_BACK_CAMERA;
            startCamera();
        });

        // Bật / tắt đèn flash (torch)
        binding.btnTorch.setOnClickListener(v -> {
            if (camera == null || !camera.getCameraInfo().hasFlashUnit()) {
                Toast.makeText(this, "Camera hiện tại không có đèn flash", Toast.LENGTH_SHORT).show();
                return;
            }
            Integer state = camera.getCameraInfo().getTorchState().getValue();
            camera.getCameraControl().enableTorch(state == null || state != TorchState.ON);
        });

        // Mở màn hình Sensor
        binding.btnSensor.setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, SensorActivity.class)));
    }

    private void checkAndStart() {
        String p = Manifest.permission.CAMERA;
        if (ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED) {
            startCamera(); // đã có quyền
        } else if (shouldShowRequestPermissionRationale(p)) {
            new AlertDialog.Builder(this) // giải thích trước khi hỏi lại
                    .setTitle("Cần quyền Camera")
                    .setMessage("Ứng dụng cần camera để chụp ảnh và phân tích khung hình.")
                    .setPositiveButton("Đồng ý", (d, w) -> requestCamera.launch(p))
                    .setNegativeButton("Huỷ", null)
                    .show();
        } else {
            requestCamera.launch(p); // hỏi lần đầu
        }
    }

    private void showPermissionDenied() {
        Snackbar.make(binding.getRoot(), "Chưa có quyền Camera", Snackbar.LENGTH_LONG)
                .setAction("Mở Cài đặt", v -> {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null));
                    startActivity(i);
                })
                .show();
        binding.btnCapture.setEnabled(false); // vô hiệu hoá chức năng, KHÔNG thoát app
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(binding.previewView.getSurfaceProvider());

                imageCapture = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build();

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();

                analysis.setAnalyzer(cameraExecutor, image -> {
                    ByteBuffer buffer = image.getPlanes()[0].getBuffer(); // kênh Y = độ sáng
                    byte[] data = new byte[buffer.remaining()];
                    buffer.get(data);
                    long sum = 0;
                    for (byte b : data) {
                        sum += (b & 0xFF);
                    }
                    double luma = (double) sum / data.length;
                    runOnUiThread(() -> binding.tvLuma.setText(
                            String.format(Locale.US, "Độ sáng: %.0f", luma)));
                    image.close(); // BẮT BUỘC đóng frame
                });

                provider.unbindAll();
                camera = provider.bindToLifecycle(this, selector, preview, imageCapture, analysis);
                binding.btnCapture.setEnabled(true);
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Không mở được camera", e);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private ImageCapture.OutputFileOptions buildOutputOptions() {
        String name = "IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(new Date());
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { // Android 10+
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/CameraLab");
        }
        return new ImageCapture.OutputFileOptions.Builder(
                getContentResolver(),
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values).build();
    }

    private void takePhoto() {
        if (imageCapture == null) {
            return;
        }
        imageCapture.takePicture(buildOutputOptions(), ContextCompat.getMainExecutor(this),
                new ImageCapture.OnImageSavedCallback() {
                    @Override
                    public void onImageSaved(@NonNull ImageCapture.OutputFileResults r) {
                        String msg = "Đã lưu: " + r.getSavedUri();
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onError(@NonNull ImageCaptureException e) {
                        Log.e(TAG, "Lỗi chụp ảnh: " + e.getImageCaptureError(), e);
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sensorManager != null && accelSensor != null) {
            sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_UI);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this); // tiết kiệm pin
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) {
            return;
        }
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        binding.tvXyz.setText(String.format(Locale.US, "Gia tốc: x=%.1f y=%.1f z=%.1f", x, y, z));
        detectShake(x, y, z);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // SENSOR_STATUS_UNRELIABLE / ACCURACY_LOW / MEDIUM / HIGH
    }

    private void detectShake(float x, float y, float z) {
        float gX = x / SensorManager.GRAVITY_EARTH;
        float gY = y / SensorManager.GRAVITY_EARTH;
        float gZ = z / SensorManager.GRAVITY_EARTH;
        double gForce = Math.sqrt(gX * gX + gY * gY + gZ * gZ); // ≈ 1 g
        long now = SystemClock.elapsedRealtime();
        if (gForce > SHAKE_THRESHOLD_G && now - lastShake > SHAKE_GAP_MS) {
            lastShake = now;
            onShake();
        }
    }

    private void onShake() {
        Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vib != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vib.vibrate(80);
            }
        }
        takePhoto(); // dùng lại hàm chụp ở Bước 5
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cameraExecutor != null) {
            cameraExecutor.shutdown(); // giải phóng luồng phân tích
        }
    }
}
