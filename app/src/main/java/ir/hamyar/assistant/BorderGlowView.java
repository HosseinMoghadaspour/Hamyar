package ir.hamyar.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Full-screen glowing border shown around the physical screen edges while the wake dialog is up.
 * Colors/pulse communicate the assistant state:
 *   listening = violet pulse, thinking/transcribing = cyan pulse,
 *   speaking = green pulse, error = red, idle = faint violet.
 */
public class BorderGlowView extends View {

    public static final int MODE_IDLE = 0;
    public static final int MODE_LISTENING = 1;
    public static final int MODE_THINKING = 2;
    public static final int MODE_SPEAKING = 3;
    public static final int MODE_ERROR = 4;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF innerRect = new RectF();
    private int mode = MODE_IDLE;
    private boolean running = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            invalidate();
            postOnAnimationDelayed(this, 40);
        }
    };

    public BorderGlowView(Context context) {
        super(context);
    }

    public BorderGlowView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setMode(int newMode) {
        if (mode != newMode) {
            mode = newMode;
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        postOnAnimation(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float d = getResources().getDisplayMetrics().density;
        float inset = 4f * d;
        float radius = 26f * d;
        rect.set(inset, inset, w - inset, h - inset);

        double phase = (SystemClock.uptimeMillis() % 100000L) / 380.0;
        float pulse = (float) (0.5 + 0.5 * Math.sin(phase)); // 0..1

        int color;
        float intensity;
        float glow;
        switch (mode) {
            case MODE_LISTENING:
                color = 0xFF8F7DFF;
                intensity = 0.85f + 0.15f * pulse;
                glow = 1.0f + 0.35f * pulse;
                break;
            case MODE_THINKING:
                color = 0xFF22D3EE;
                intensity = 0.8f + 0.2f * pulse;
                glow = 0.8f + 0.25f * pulse;
                break;
            case MODE_SPEAKING:
                color = 0xFF34D399;
                intensity = 0.85f + 0.15f * pulse;
                glow = 0.75f + 0.15f * pulse;
                break;
            case MODE_ERROR:
                color = 0xFFFF6B7A;
                intensity = 0.95f;
                glow = 0.7f;
                break;
            default:
                color = 0xFF7C6CFF;
                intensity = 0.38f;
                glow = 0.35f;
                break;
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        // Soft outer glow layers + crisp core line.
        float[] widths = {24f, 15f, 8f, 3.5f};
        float[] alphas = {0.055f, 0.11f, 140f / 255f, 1f};
        paint.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 0; i < widths.length; i++) {
            float width = widths[i] * d;
            if (i == 0) {
                width = width * glow;
            } else if (i == 1) {
                width = width * (0.9f + 0.2f * glow);
            }
            int alpha = (int) (255f * alphas[i] * intensity * (i == 3 ? 1f : Math.min(1.6f, glow)));
            paint.setStrokeWidth(width);
            paint.setAlpha(Math.max(0, Math.min(255, alpha)));
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        // Thin inner shimmer line for active states.
        if (mode != MODE_IDLE && mode != MODE_ERROR) {
            float inner = 9f * d;
            innerRect.set(inner, inner, w - inner, h - inner);
            paint.setStrokeWidth(1.2f * d);
            paint.setAlpha((int) (95f * intensity * (0.5f + 0.5f * pulse)));
            canvas.drawRoundRect(innerRect, radius - 4f * d, radius - 4f * d, paint);
        }
    }
}
