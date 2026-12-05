package com.dro.lathe;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Editable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Экранная цифровая клавиатура для диалога ввода размеров.
 *
 * Заменяет системную клавиатуру: на новых планшетах (H11, Android 13)
 * системная выскакивает неудобная и перекрывает экран. Клавиатура живёт
 * прямо в диалоге справа, ввод идёт в прикреплённый EditText, системная
 * клавиатура заблокирована (setShowSoftInputOnFocus(false)).
 *
 * Раскладка 4x4:
 *   7 8 9  <-   (стереть символ, длинное нажатие — очистить всё)
 *   4 5 6  C    (очистить поле)
 *   1 2 3  +/-  (сменить знак)
 *   0(широкая) . OK
 *
 * Вид растягивается на всю выданную высоту: строки делят высоту поровну,
 * а размер цифр подстраивается под фактическую высоту кнопок — на любом
 * экране клавиатура занимает весь экран, кнопки крупные.
 */
public class KeypadView extends LinearLayout {

    /** Срабатывает при нажатии «OK» на клавиатуре (дублирует кнопку слева). */
    public interface OnOkListener {
        void onOk();
    }

    private static final float TEXT_RATIO = 0.45f;  // высота цифры от высоты кнопки
    private static final float OK_RATIO = 0.32f;    // «OK» чуть мельче

    private final List<LinearLayout> rows = new ArrayList<>();
    private final List<Button> keys = new ArrayList<>();

    private EditText target;
    private OnOkListener okListener;

    public KeypadView(Context context) {
        super(context);
        init();
    }

    public KeypadView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public KeypadView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    /** Клавиатура печатает в этот EditText. */
    public void attachTo(EditText target) {
        this.target = target;
    }

    public void setOnOkListener(OnOkListener listener) {
        this.okListener = listener;
    }

    private void init() {
        setOrientation(VERTICAL);

        Typeface courier = loadCourier();

        addRow(courier, "7", "8", "9", "\u2190");
        addRow(courier, "4", "5", "6", "C");
        addRow(courier, "1", "2", "3", "\u00B1");
        addBottomRow(courier);
    }

    private void addRow(Typeface courier, String... labels) {
        LinearLayout row = newRow();
        for (String label : labels) {
            row.addView(makeKey(label, courier, 1f, isAction(label)));
        }
        addView(row);
    }

    private void addBottomRow(Typeface courier) {
        LinearLayout row = newRow();
        row.addView(makeKey("0", courier, 2f, false));
        row.addView(makeKey(".", courier, 1f, false));

        Button ok = makeKey("OK", courier, 1f, false);
        ok.setTextColor(0xFFFFFFFF);
        ok.setTextSize(20f);
        ok.setBackgroundResource(R.drawable.button_ok);
        ok.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if (okListener != null) okListener.onOk();
        });
        row.addView(ok);

        addView(row);
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        LayoutParams rowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        if (!rows.isEmpty()) {
            rowLp.topMargin = gap();
        }
        row.setLayoutParams(rowLp);
        rows.add(row);
        return row;
    }

    private boolean isAction(String key) {
        return "\u2190".equals(key) || "C".equals(key) || "\u00B1".equals(key);
    }

    private Button makeKey(String label, Typeface courier, float weight, boolean action) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setTypeface(courier);
        b.setAllCaps(false);
        b.setTextSize(28f);
        b.setTextColor(action ? 0xFFFFFFFF : 0xFFDEEDC7);
        b.setBackgroundResource(action ? R.drawable.button_yellow : R.drawable.button_key);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setHapticFeedbackEnabled(true);
        if (Build.VERSION.SDK_INT >= 21) {
            // плоские кнопки, без «подъёма» как у Material
            b.setStateListAnimator(null);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, weight);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            onKey(label);
        });
        if ("\u2190".equals(label)) {
            // длинное нажатие «стереть» — очистить всё поле
            b.setOnLongClickListener(v -> {
                if (target != null) {
                    target.getText().clear();
                    target.setSelection(0);
                }
                return true;
            });
        }
        keys.add(b);
        return b;
    }

    /**
     * Подгонка под фактический размер: строки делят высоту поровну,
     * цифры и отступы растут вместе с кнопками. Вызывается автоматически
     * при первом лэйауте и при смене размеров.
     */
    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h <= 0 || rows.isEmpty()) return;

        int gapPx = Math.max(gap(), h / 32);
        int marginPx = Math.max(dp(4), h / 90);
        int rowH = (h - getPaddingTop() - getPaddingBottom() - (rows.size() - 1) * gapPx) / rows.size();
        if (rowH <= 0) return;

        for (int i = 0; i < rows.size(); i++) {
            LayoutParams rowLp = (LayoutParams) rows.get(i).getLayoutParams();
            rowLp.height = rowH;
            rowLp.topMargin = i == 0 ? 0 : gapPx;
            rows.get(i).setLayoutParams(rowLp);
        }

        // размер цифр — от фактической высоты кнопки
        float sp = rowH / getResources().getDisplayMetrics().scaledDensity;
        for (Button b : keys) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
            lp.setMargins(marginPx, 0, marginPx, 0);
            b.setLayoutParams(lp);
            b.setTextSize("OK".equals(b.getText().toString()) ? sp * OK_RATIO : sp * TEXT_RATIO);
        }
    }

    /** Нажатие клавиши: правка текста в прикреплённом поле. */
    private void onKey(String label) {
        if (target == null) return;
        Editable text = target.getText();
        int start = target.getSelectionStart();
        int end = target.getSelectionEnd();
        if (start < 0 || end < 0) {
            start = end = text.length();
        }
        switch (label) {
            case "\u2190": // стереть символ перед курсором (или выделение)
                if (end > start) {
                    text.replace(start, end, "");
                } else if (start > 0) {
                    text.replace(start - 1, start, "");
                    start--;
                }
                break;
            case "C": // очистить всё
                text.clear();
                start = 0;
                break;
            case "\u00B1": // сменить знак
                if (text.length() > 0 && text.charAt(0) == '-') {
                    text.delete(0, 1);
                    if (start > 0) start--;
                } else {
                    text.insert(0, "-");
                    start++;
                }
                break;
            case ".": // в числе только одна точка
                if (text.toString().contains(".")) return;
                text.replace(start, end, ".");
                start++;
                break;
            default: // цифра
                text.replace(start, end, label);
                start++;
                break;
        }
        target.setSelection(Math.min(start, text.length()));
        target.requestFocus();
    }

    private Typeface loadCourier() {
        try {
            return Typeface.createFromAsset(getContext().getAssets(), "fonts/courierb.otf");
        } catch (Exception e) {
            return Typeface.MONOSPACE;
        }
    }

    private int gap() {
        return dp(8);
    }

    private int dp(float v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
