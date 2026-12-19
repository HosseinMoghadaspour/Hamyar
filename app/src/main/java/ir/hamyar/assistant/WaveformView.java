package ir.hamyar.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Tiny animated 5-bar waveform shown while the microphone is recording. */
public class WaveformView extends View {

    private static final float[] FACTORS = {0.45f, 0.8f, 1f, 0.72f, 0.5f};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float[] shown = new float[FACTORS.length];
    private float targetLevel = 0f;

    public WaveformView(Context context) {
        super(context);
        init();
    }

    public WaveformView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setColor(0xFF9B8CFF);
    }

    public void setLevel(int level) {
        float l = Math.max(0f, Math.min(100f, level)) / 100f;
        targetLevel = l;
        for (int i = 0; i < shown.length; i++) {
            float target = l * FACTORS[i];
            // rise fast, fall slower for a smooth VU-meter feel
            shown[i] = target > shown[i] ? shown[i] + (target - shown[i]) * 0.65f
                    : shown[i] + (target - shown[i]) * 0.28f;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        int n = FACTORS.length;
        float gap = w * 0.05f;
        float barW = (w - gap * (n - 1)) / n;
        float cy = h / 2f;
        float radius = barW / 2f;
        for (int i = 0; i < n; i++) {
            float level = Math.max(shown[i], 0.12f);
            float barH = Math.max(barW, h * level);
            float left = i * (barW + gap);
            rect.set(left, cy - barH / 2f, left + barW, cy + barH / 2f);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
    }
}
