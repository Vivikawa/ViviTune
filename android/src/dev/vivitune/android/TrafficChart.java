package dev.vivitune.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

final class TrafficChart extends View {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long[] sent = new long[60], received = new long[60];
    private long session, timestamp, tx, rx;
    private int count;

    TrafficChart(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        pen.setStrokeCap(Paint.Cap.ROUND);
    }

    void sample(long start, long up, long down) {
        long now = SystemClock.elapsedRealtime();
        if (session != start || now - timestamp > 2000) {
            session = start;
            count = 0;
        } else {
            int i = count % sent.length;
            sent[i] = Math.max(0, up - tx);
            received[i] = Math.max(0, down - rx);
            count++;
        }
        tx = up;
        rx = down;
        timestamp = now;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float h = getHeight() - 6, w = getWidth();
        pen.setColor(getContext().getColor(R.color.line));
        pen.setStrokeWidth(1);
        for (int i = 0; i <= 2; i++) canvas.drawLine(0, 3 + i*h/2, w, 3 + i*h/2, pen);
        long max = 1;
        for (int i = 0; i < Math.min(count, sent.length); i++) max = Math.max(max, Math.max(sent[i], received[i]));
        pen.setStrokeWidth(1.7f * getResources().getDisplayMetrics().density);
        plot(canvas, received, h/max, R.color.aqua);
        plot(canvas, sent, h/max, R.color.accent);
    }

    private void plot(Canvas canvas, long[] samples, float scale, int color) {
        pen.setColor(getContext().getColor(color));
        float dx = getWidth() / (samples.length - 1f), x = getWidth(), bottom = getHeight() - 3;
        for (int i = count - 1; i > Math.max(0, count - samples.length); i--, x -= dx) {
            canvas.drawLine(x, bottom - samples[i % samples.length] * scale,
                    x - dx, bottom - samples[(i - 1) % samples.length] * scale, pen);
        }
    }
}
