package com.dro.lathe;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatTextView;

/**
 * TextView с контуром (stroke) вокруг текста
 * Цифры выглядят более объёмно и читаемо на планшете
 */
public class StrokeTextView extends AppCompatTextView {

    private float strokeWidth;
    private int strokeColor;
    private static Typeface courierBold;

    private final Rect glyphBounds = new Rect();

    public StrokeTextView(Context context) {
        super(context);
        init(context);
    }

    public StrokeTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public StrokeTextView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        strokeWidth = 5f; // Толстый контур для планшета
        strokeColor = 0xFF303030; // Светло-серый контур
        
        // Загружаем шрифт один раз
        if (courierBold == null) {
            try {
                courierBold = Typeface.createFromAsset(context.getAssets(), "fonts/courierb.otf");
            } catch (Exception e) {
                courierBold = Typeface.MONOSPACE;
            }
        }
        setTypeface(courierBold);
    }

    public void setStrokeWidth(float width) {
        this.strokeWidth = width;
        invalidate();
    }

    public void setStrokeColor(int color) {
        this.strokeColor = color;
        invalidate();
    }

    /**
     * Сдвиг вниз, чтобы центр ВИДИМЫХ цифр совпал с центром виджета.
     *
     * У цифр нет нижних выносных, они стоят на базовой линии, а под ней
     * остаётся пустой спуск шрифта (descent). Высота строки (ascent +
     * descent) центрируется в ряду, поэтому цифры выглядят выше центра —
     * на главном экране это заметно рядом с кнопками «0»/«D»/«L».
     * paddingTop/Bottom тут почти не помогают: виджет wrap_content в
     * ряду с gravity="center_vertical" раздувается паддингом и ряд снова
     * его центрирует. Считаем сдвиг точно по метрикам шрифта.
     */
    private float glyphCenterShift() {
        CharSequence text = getText();
        if (text == null || text.length() == 0) return 0f;
        String s = text.toString();
        Paint p = getPaint();
        p.getTextBounds(s, 0, s.length(), glyphBounds);
        Paint.FontMetrics fm = p.getFontMetrics();
        // центр виджета минус центр видимых знаков (bounds от базовой линии)
        return (fm.ascent + fm.descent - (glyphBounds.top + glyphBounds.bottom)) / 2f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.translate(0f, glyphCenterShift());

        Paint paint = getPaint();

        // Рисуем контур (stroke)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        int originalColor = getCurrentTextColor();
        setTextColor(strokeColor);
        super.onDraw(canvas);

        // Рисуем основной текст (fill)
        paint.setStyle(Paint.Style.FILL);
        setTextColor(originalColor);
        super.onDraw(canvas);

        canvas.restore();
    }
}
