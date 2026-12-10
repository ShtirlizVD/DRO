package com.dro.lathe;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Универсальные полноэкранные диалоги ввода со встроенной экранной
 * клавиатурой (KeypadView) - вместо системной.
 *
 * Через них вводятся все числовые поля приложения: диаметр и длина на
 * главной, параметры шара, смещения инструмента X/D/Z/L, позиция
 * засечки. Окно на весь экран, слева форма, справа клавиатура;
 * содержимое масштабируется под фактический экран (базовый дизайн
 * 800x420dp - как на средних планшетах).
 */
public final class InputDialogs {

    /** Значение введено и подтверждено «OK». */
    public interface OnValue {
        void onValue(double value);
    }

    private InputDialogs() {}

    /** Полноэкранный диалог: прозрачный фон окна, системная клавиатура спрятана. */
    public static Dialog fullscreen(Activity a, int layoutRes) {
        Dialog dialog = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.setContentView(layoutRes);
        // Прозрачный фон окна - убирает голубую полосу
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        // Размер окна ставим ДО show(): окно сразу полноэкранное,
        // без промежуточного прохода с компактным размером
        dialog.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT);
        widenKeypad(a, dialog);
        dialog.show();
        return dialog;
    }

    /**
     * Область клавиатуры шире на 1 см: её обычные 40% плюс 63dp
     * (1 см = 160/2.54 ≈ 63dp на любом экране — dp не зависит от
     * плотности). Ширина фиксированная, левая часть диалога добирает
     * остаток; на узких экранах клавиатура не шире половины окна,
     * чтобы не теснить форму. Считается один раз при создании окна —
     * весов у вида больше нет, геометрия не пересчитывается.
     */
    private static void widenKeypad(Activity a, Dialog dialog) {
        KeypadView keypad = dialog.findViewById(R.id.keypad);
        if (keypad == null) return;
        DisplayMetrics dm = a.getResources().getDisplayMetrics();
        int contentW = dm.widthPixels - dp(a, 48f); // минус padding диалога по бокам
        if (contentW <= 0) return;
        // база — как было при весах: 40% строки минус отступ клавиатуры,
        // сверху ровно +1 см (63dp)
        int base = Math.round((contentW - dp(a, 24f)) * 0.4f);
        int want = base + dp(a, 160f / 2.54f);
        int w = Math.min(want, contentW / 2); // не теснить форму слева
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) keypad.getLayoutParams();
        lp.width = w;
        lp.weight = 0f;
        keypad.setLayoutParams(lp);
    }

    /** Масштаб содержимого относительно базового дизайна 800x420dp. */
    public static float screenScale(Activity a) {
        DisplayMetrics dm = a.getResources().getDisplayMetrics();
        float scaleW = (dm.widthPixels - dp(a, 48f)) / (float) dp(a, 800f);
        float scaleH = (dm.heightPixels - dp(a, 48f)) / (float) dp(a, 420f);
        return Math.min(scaleW, scaleH);
    }

    /** Блокировать системную клавиатуру: ввод только с экранной. */
    public static void blockSoftInput(EditText et) {
        if (Build.VERSION.SDK_INT >= 21) {
            et.setShowSoftInputOnFocus(false);
        }
    }

    /** Клавиатура печатает в то из полей, которое сейчас в фокусе. */
    public static void bindKeypadToFocus(KeypadView keypad, EditText... fields) {
        for (EditText f : fields) {
            f.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) keypad.attachTo(f);
            });
        }
    }

    /** Кнопка диалога: текст и высота растут вместе с экраном. */
    public static void scaleButton(Activity a, Button b,
                                   float textSp, float widthDp, float heightDp, float scale) {
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp * scale);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
        if (widthDp > 0) lp.width = dp(a, widthDp * scale);
        lp.height = dp(a, heightDp * scale);
        b.setLayoutParams(lp);
    }

    public static int dp(Activity a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    /**
     * Ввод одного числа: заголовок, строка «Было:», крупное поле,
     * кнопки ZERO / OK / Отмена и клавиатура справа. Одно и то же окно
     * для всех одиночных числовых полей приложения.
     */
    public static void showValue(Activity a, String title, String currentText, OnValue callback) {
        Dialog dialog = fullscreen(a, R.layout.dialog_input_value);

        TextView tvTitle = dialog.findViewById(R.id.dialog_title);
        TextView tvCurrentValue = dialog.findViewById(R.id.tv_current_value);
        EditText etValue = dialog.findViewById(R.id.et_value);
        Button btnOk = dialog.findViewById(R.id.btn_ok);
        Button btnCancel = dialog.findViewById(R.id.btn_cancel);
        Button btnZero = dialog.findViewById(R.id.btn_preset_0);
        LinearLayout buttonsRow = dialog.findViewById(R.id.buttons_row);
        KeypadView keypad = dialog.findViewById(R.id.keypad);

        tvTitle.setText(title);
        tvCurrentValue.setText("Было: " + currentText);
        etValue.setText("");
        etValue.setHint("0.000");

        blockSoftInput(etValue);
        keypad.attachTo(etValue);
        keypad.setOnOkListener(btnOk::performClick);

        // Кнопка 0 - обнуляет поле
        btnZero.setOnClickListener(v -> {
            etValue.setText("0");
            etValue.selectAll();
        });

        btnOk.setOnClickListener(v -> {
            String text = etValue.getText().toString().trim();
            if (!text.isEmpty()) {
                try {
                    callback.onValue(Double.parseDouble(text));
                } catch (NumberFormatException ignored) {}
            }
            dialog.dismiss();
        });

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        // Масштабируем содержимое под фактический размер экрана
        float scale = screenScale(a);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f * scale);
        tvCurrentValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * scale);
        etValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 82f * scale);
        scaleButton(a, btnCancel, 20f, 0f, 64f, scale);
        scaleButton(a, btnZero, 18f, 100f, 64f, scale);
        scaleButton(a, btnOk, 22f, 0f, 64f, scale);
        LinearLayout.LayoutParams rowLp = (LinearLayout.LayoutParams) buttonsRow.getLayoutParams();
        rowLp.topMargin = dp(a, 20f * scale);
        buttonsRow.setLayoutParams(rowLp);

        etValue.requestFocus();
    }
}
