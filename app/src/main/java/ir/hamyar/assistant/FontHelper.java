package ir.hamyar.assistant;

import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** Applies the bundled Vazirmatn font to every TextView in a view tree. */
public final class FontHelper {

    private static Typeface regular;
    private static Typeface bold;

    private FontHelper() {
    }

    public static void init(Context context) {
        if (regular != null && bold != null) {
            return;
        }
        try {
            regular = Typeface.createFromAsset(context.getAssets(), "fonts/Vazirmatn-Regular.ttf");
            bold = Typeface.createFromAsset(context.getAssets(), "fonts/Vazirmatn-Bold.ttf");
        } catch (Exception e) {
            regular = Typeface.DEFAULT;
            bold = Typeface.DEFAULT_BOLD;
        }
    }

    public static void apply(View root) {
        if (root == null) {
            return;
        }
        try {
            if (root instanceof android.widget.CompoundButton) {
                // Leave Switch / CheckBox / RadioButton on the system font: some OEM widgets
                // (notably Samsung Android 8) misbehave when their typeface is replaced.
                return;
            }
            if (root instanceof TextView) {
                TextView tv = (TextView) root;
                init(root.getContext());
                Typeface current = tv.getTypeface();
                if (current == Typeface.MONOSPACE) {
                    return; // keep monospace fields (model names, language codes) as authored
                }
                boolean isBold = current != null && current.isBold();
                Typeface target = isBold ? bold : regular;
                if (target != null && tv.getTypeface() != target) {
                    tv.setTypeface(target);
                }
                return;
            }
            if (root instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) root;
                for (int i = 0; i < group.getChildCount(); i++) {
                    apply(group.getChildAt(i));
                }
            }
        } catch (Throwable ignored) {
            // Font styling must never crash a screen.
        }
    }
}
