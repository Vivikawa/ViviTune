package dev.vivitune.android;

import android.app.Activity;
import android.content.Intent;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class QrActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private Camera camera;
    private FrameLayout frame;
    private SurfaceView preview;
    private int width, height;
    private boolean resumed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(getColor(R.color.background));
        int pad = Math.round(getResources().getDisplayMetrics().density * 20);
        TextView title = new TextView(this);
        title.setText("Наведите камеру на QR-код");
        title.setTextSize(20);
        title.setGravity(Gravity.CENTER);
        title.setPadding(pad, pad, pad, pad);
        root.addView(title);
        frame = new FrameLayout(this);
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        frame.addView(preview);
        Button cancel = new Button(this);
        cancel.setText("Отмена");
        cancel.setAllCaps(false);
        cancel.setTextColor(getColor(R.color.accent));
        cancel.setOnClickListener(v -> finish());
        root.addView(cancel);
        setContentView(root);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { open(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) { closeCamera(); }
    @Override protected void onResume() { super.onResume(); resumed = true; open(); }
    @Override protected void onPause() { resumed = false; closeCamera(); super.onPause(); }
    @Override protected void onDestroy() { decoder.shutdownNow(); super.onDestroy(); }

    private void closeCamera() {
        if (camera != null) {
            camera.release();
            camera = null;
        }
    }

    private void open() {
        if (!resumed || camera != null || !preview.getHolder().getSurface().isValid()) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int id = 0;
            while (id < Camera.getNumberOfCameras()) {
                Camera.getCameraInfo(id, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) break;
                id++;
            }
            camera = Camera.open(id);
            Camera.Parameters params = camera.getParameters();
            Camera.Size size = params.getPreviewSize();
            for (Camera.Size s : params.getSupportedPreviewSizes()) {
                if (s.width == 1280 && s.height == 720) { size = s; break; }
            }
            width = size.width;
            height = size.height;
            params.setPreviewSize(width, height);
            if (params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(params);
            int angle = (info.orientation - getWindowManager().getDefaultDisplay().getRotation() * 90 + 360) % 360;
            camera.setDisplayOrientation(angle);
            int w = angle % 180 == 0 ? width : height, h = angle % 180 == 0 ? height : width;
            float scale = Math.min(frame.getWidth() / (float) w, frame.getHeight() / (float) h);
            preview.setLayoutParams(new FrameLayout.LayoutParams(Math.round(w * scale), Math.round(h * scale), Gravity.CENTER));
            camera.setPreviewDisplay(preview.getHolder());
            camera.startPreview();
            camera.setOneShotPreviewCallback(this);
        } catch (IOException | RuntimeException e) {
            closeCamera();
            Toast.makeText(this, "Не удалось открыть камеру", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    static String decode(byte[] pixels, int w, int h) {
        PlanarYUVLuminanceSource image = new PlanarYUVLuminanceSource(pixels, w, h, 0, 0, w, h, false);
        try {
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(image))).getText();
        } catch (ReaderException | RuntimeException unreadable) {
            return null;
        }
    }

    @Override public void onPreviewFrame(byte[] pixels, Camera source) {
        if (source != camera) return;
        int w = width, h = height;
        decoder.execute(() -> {
            String result = decode(pixels, w, h);
            runOnUiThread(() -> {
                if (camera != source) return;
                if (result == null) {
                    source.setOneShotPreviewCallback(this);
                    return;
                }
                setResult(RESULT_OK, new Intent().putExtra(Intent.EXTRA_TEXT, result));
                finish();
            });
        });
    }
}
