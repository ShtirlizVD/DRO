package com.dro.lathe;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

import yuku.ambilwarna.AmbilWarnaDialog;

/**
 * Измерение угла между начальной точкой и текущей позицией
 * Угол всегда острый (0-90°)
 */
public class AngleActivity extends AppCompatActivity {

    private TextView tvStartX, tvStartZ;
    private TextView tvAngleZ, tvAngleX;
    private TextView tvTaperZ, tvTaperX;
    private TextView tvCurrentX, tvCurrentZ;
    private TextView tvLabelAngleZ, tvLabelAngleX;
    private TextView tvLabelTaperZ, tvLabelTaperX;
    private Button btnSetStart;
    private AngleView angleView;

    // Блоки бокового меню: показываем один — углы ИЛИ конусы (двойной тап)
    private ViewGroup angleBlock, taperBlock, startBlock;
    private boolean showTaper;

    /** Стартовые размеры текста и отступов — чтобы после двойного тапа
     *  (углы <-> конусы) пересчитать автомасштаб с нуля */
    private final IdentityHashMap<TextView, Float> initialTextSizes = new IdentityHashMap<>();
    private final IdentityHashMap<View, Integer> initialTopMargins = new IdentityHashMap<>();

    private double startX = Double.NaN, startZ = Double.NaN;

    private SharedPreferences prefs;

    private Handler handler;
    private Runnable positionUpdater;
    private static final int UPDATE_INTERVAL_MS = 100;

    private int colorButtonNormal;
    private int colorButtonActive;
    
    private int colorX, colorZ;

    private static final String PREF_HYP_COLOR = "hypotenuse_color";
    private static final String PREF_SHOW_TAPER = "angle_show_taper";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_angle);

        enableFullscreenMode();

        prefs = getSharedPreferences("DRO_PREFS", MODE_PRIVATE);

        colorButtonNormal = ContextCompat.getColor(this, R.color.button_bg);
        colorButtonActive = Color.parseColor("#2E7D32");

        // Load coordinate colors from prefs (same as MainActivity)
        colorX = prefs.getInt("color_x", ContextCompat.getColor(this, R.color.coord_x));
        colorZ = prefs.getInt("color_z", ContextCompat.getColor(this, R.color.coord_z));

        initViews();

        // Показываем один блок: углы ИЛИ конусы (выбор запоминаем)
        showTaper = prefs.getBoolean(PREF_SHOW_TAPER, false);
        applyBlocksVisibility();

        applyColors();
        setupListeners();
        setupDoubleTapToggle();
        setupPositionUpdater();
        loadHypotenuseColor();
        setupMenuAutoScale();
    }

    private void applyColors() {
        // Apply colors to angle labels and values
        tvLabelAngleZ.setTextColor(colorZ);
        tvAngleZ.setTextColor(colorZ);
        tvLabelAngleX.setTextColor(colorX);
        tvAngleX.setTextColor(colorX);
        
        // Apply colors to taper labels and values
        tvLabelTaperZ.setTextColor(colorZ);
        tvTaperZ.setTextColor(colorZ);
        tvLabelTaperX.setTextColor(colorX);
        tvTaperX.setTextColor(colorX);
        
        // Apply colors to AngleView arcs
        angleView.setArcColors(colorZ, colorX);
    }

    private void initViews() {
        tvCurrentX = findViewById(R.id.tv_current_x);
        tvCurrentZ = findViewById(R.id.tv_current_z);
        tvStartX = findViewById(R.id.tv_start_x);
        tvStartZ = findViewById(R.id.tv_start_z);
        
        // Angle Z
        tvLabelAngleZ = findViewById(R.id.tv_label_angle_z);
        tvAngleZ = findViewById(R.id.tv_angle_z);
        
        // Angle X
        tvLabelAngleX = findViewById(R.id.tv_label_angle_x);
        tvAngleX = findViewById(R.id.tv_angle_x);
        
        // Taper Z
        tvLabelTaperZ = findViewById(R.id.tv_label_taper_z);
        tvTaperZ = findViewById(R.id.tv_taper_z);
        
        // Taper X
        tvLabelTaperX = findViewById(R.id.tv_label_taper_x);
        tvTaperX = findViewById(R.id.tv_taper_x);
        
        btnSetStart = findViewById(R.id.btn_set_start);
        angleView = findViewById(R.id.angle_view);

        angleBlock = findViewById(R.id.block_angle);
        taperBlock = findViewById(R.id.block_taper);
        startBlock = findViewById(R.id.block_start);
    }

    /**
     * Автомасштаб меню Угломера по высоте экрана.
     * Этап 1: масштабируем весь текст меню (кроме кнопок), пока текущие
     * координаты X/Z не упрутся в angle_pos_text_max (число не шире панели)
     * или меню не заполнит высоту экрана.
     * Этап 2а: видимый блок цифр (углы ИЛИ конусы — двойной тап переключает)
     * растим до потолка angle_value_text_max, но не шире панели.
     * Этап 2б: точку старта растим до её потолка по ширине панели.
     * Этап 3: остаток раздвигаем равномерными отступами между видимыми
     * блоками, чтобы не было пустоты над кнопкой «Закрыть».
     * Кнопки (фиксированная высота) не масштабируются.
     */
    private void setupMenuAutoScale() {
        final ScrollView scroll = findViewById(R.id.scroll_menu);
        final ViewGroup content = findViewById(R.id.menu_content);

        content.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            private boolean done = false;

            @Override
            public void onGlobalLayout() {
                if (done) return;
                int viewport = scroll.getHeight();
                if (viewport <= 0 || scroll.getWidth() <= 0) return;
                done = true;
                content.getViewTreeObserver().removeOnGlobalLayoutListener(this);

                saveInitialSizes(content);
                rescaleMenu(scroll, content, viewport);
            }
        });
    }

    /** Пересчитать автомасштаб: первый запуск и после переключения угол/конус */
    private void rescaleMenu(ScrollView scroll, ViewGroup content, int viewport) {
        int wSpec = View.MeasureSpec.makeMeasureSpec(scroll.getWidth(), View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);

        final float maxPosPx = getResources().getDimension(R.dimen.angle_pos_text_max);
        final float maxValPx = getResources().getDimension(R.dimen.angle_value_text_max);
        final int minGapPx = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 6, getResources().getDisplayMetrics());
        // Цифры не шире панели: «60.00°» / «1:5729» ≈ 3.1em с запасом
        final int valGuardPx = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 8, getResources().getDisplayMetrics());
        float maxValCapPx = Math.min(maxValPx, (scroll.getWidth() - valGuardPx) / 3.1f);
        // Строка точки старта «X −999.999» ≈ 5.5em с запасом
        final int startGuardPx = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 12, getResources().getDisplayMetrics());
        float startCapPx = (scroll.getWidth() - startGuardPx) / 5.5f;

        TextView refDigits = showTaper ? tvTaperZ : tvAngleZ;
        ViewGroup digitsBlock = showTaper ? taperBlock : angleBlock;

        // Этап 1: всё вместе — до потолка координат или заполнения
        for (int i = 0; i < 12; i++) {
            content.measure(wSpec, hSpec);
            float ratio = viewport / (float) content.getMeasuredHeight();
            float cap = Math.min(maxPosPx / tvCurrentX.getTextSize(),
                                 maxValCapPx / refDigits.getTextSize());
            float scale = Math.min(ratio, cap);
            if (scale <= 1.02f) break;
            scaleMenuText(content, scale);
        }
        // Этап 2а: только видимый блок цифр (углы ИЛИ конусы)
        for (int i = 0; i < 12; i++) {
            content.measure(wSpec, hSpec);
            float ratio = viewport / (float) content.getMeasuredHeight();
            if (ratio <= 1.02f) break;
            float cap = maxValCapPx / refDigits.getTextSize();
            float scale = Math.min(ratio, cap);
            if (scale <= 1.02f) break;
            scaleMenuText(digitsBlock, scale);
        }
        // Этап 2б: только точка старта — до потолка по ширине строки
        for (int i = 0; i < 12; i++) {
            content.measure(wSpec, hSpec);
            float ratio = viewport / (float) content.getMeasuredHeight();
            if (ratio <= 1.02f) break;
            float cap = startCapPx / tvStartX.getTextSize();
            float scale = Math.min(ratio, cap);
            if (scale <= 1.02f) break;
            scaleMenuText(startBlock, scale);
        }
        // Этап 3: остаток — в равномерные отступы между видимыми блоками
        content.measure(wSpec, hSpec);
        int leftover = viewport - content.getMeasuredHeight();
        if (leftover > minGapPx) {
            int visible = 0;
            for (int i = 0; i < content.getChildCount(); i++) {
                if (content.getChildAt(i).getVisibility() != View.GONE) visible++;
            }
            if (visible > 1) {
                int add = leftover / (visible - 1);
                boolean first = true;
                for (int i = 0; i < content.getChildCount(); i++) {
                    View child = content.getChildAt(i);
                    if (child.getVisibility() == View.GONE) continue;
                    if (first) { first = false; continue; }
                    ViewGroup.MarginLayoutParams lp =
                            (ViewGroup.MarginLayoutParams) child.getLayoutParams();
                    lp.topMargin += add;
                    child.setLayoutParams(lp);
                }
            }
        }
    }

    /** Запомнить стартовые размеры текста и отступов (до первого масштабирования) */
    private void saveInitialSizes(ViewGroup content) {
        collectInitialTextSizes(content);
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) child.getLayoutParams();
            initialTopMargins.put(child, lp.topMargin);
        }
    }

    private void collectInitialTextSizes(View root) {
        if (root instanceof Button) return;
        if (root instanceof TextView) {
            initialTextSizes.put((TextView) root, ((TextView) root).getTextSize());
        } else if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectInitialTextSizes(vg.getChildAt(i));
            }
        }
    }

    /** Вернуть тексту и отступам стартовые размеры */
    private void restoreInitialSizes() {
        for (Map.Entry<TextView, Float> e : initialTextSizes.entrySet()) {
            e.getKey().setTextSize(TypedValue.COMPLEX_UNIT_PX, e.getValue());
        }
        for (Map.Entry<View, Integer> e : initialTopMargins.entrySet()) {
            View child = e.getKey();
            ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) child.getLayoutParams();
            lp.topMargin = e.getValue();
            child.setLayoutParams(lp);
        }
    }

    /** Рекурсивно увеличить текст (кроме кнопок) в scale раз внутри root */
    private void scaleMenuText(View root, float scale) {
        if (root instanceof Button) return; // кнопки фиксированной высоты — не трогаем
        if (root instanceof TextView && root.getId() == R.id.tv_start_header) {
            // заголовок «Начальная точка» не растёт вместе с карточкой:
            // иначе он делается шире панели и с maxLines=1 остаётся
            // только первое слово. Всегда мелкий — всегда в одну строку.
            return;
        }
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, tv.getTextSize() * scale);
        } else if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scaleMenuText(vg.getChildAt(i), scale);
            }
        }
    }

    /** Двойной тап по боковому меню: показать конусы вместо углов и наоборот */
    private void setupDoubleTapToggle() {
        final GestureDetector detector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        toggleAngleTaper();
                        return true;
                    }
                });
        View.OnTouchListener listener = (v, event) -> {
            detector.onTouchEvent(event);
            return true;
        };
        findViewById(R.id.block_current_pos).setOnTouchListener(listener);
        angleBlock.setOnTouchListener(listener);
        taperBlock.setOnTouchListener(listener);
    }

    private void toggleAngleTaper() {
        showTaper = !showTaper;
        prefs.edit().putBoolean(PREF_SHOW_TAPER, showTaper).apply();
        applyBlocksVisibility();
        if (initialTextSizes.isEmpty()) return; // первый layout ещё не прошёл — там посчитается
        restoreInitialSizes();

        ScrollView scroll = findViewById(R.id.scroll_menu);
        ViewGroup content = findViewById(R.id.menu_content);
        int viewport = scroll.getHeight();
        if (viewport > 0 && scroll.getWidth() > 0) {
            rescaleMenu(scroll, content, viewport);
        }
    }

    private void applyBlocksVisibility() {
        angleBlock.setVisibility(showTaper ? View.GONE : View.VISIBLE);
        taperBlock.setVisibility(showTaper ? View.VISIBLE : View.GONE);
    }

    private void setupListeners() {
        btnSetStart.setOnClickListener(v -> toggleStartPoint());
        findViewById(R.id.btn_close).setOnClickListener(v -> finish());

        // Long press on hypotenuse label to change color
        angleView.setOnHypotenuseLongPressListener(() -> showColorPickerDialog());
    }

    private void loadHypotenuseColor() {
        int savedColor = prefs.getInt(PREF_HYP_COLOR, Color.parseColor("#FFD700"));
        angleView.setHypotenuseColor(savedColor);
    }

    private void saveHypotenuseColor(int color) {
        prefs.edit().putInt(PREF_HYP_COLOR, color).apply();
    }

    private void showColorPickerDialog() {
        int currentColor = angleView.getHypotenuseColor();
        
        AmbilWarnaDialog dialog = new AmbilWarnaDialog(this, currentColor, new AmbilWarnaDialog.OnAmbilWarnaListener() {
            @Override
            public void onOk(AmbilWarnaDialog dialog, int color) {
                angleView.setHypotenuseColor(color);
                saveHypotenuseColor(color);
            }

            @Override
            public void onCancel(AmbilWarnaDialog dialog) {
                // Отмена
            }
        });
        dialog.show();
    }

    private void setupPositionUpdater() {
        handler = new Handler(Looper.getMainLooper());
        positionUpdater = new Runnable() {
            @Override
            public void run() {
                updateCurrentPosition();
                handler.postDelayed(this, UPDATE_INTERVAL_MS);
            }
        };
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(positionUpdater);
        IntentFilter filter = new IntentFilter("com.dro.lathe.POSITION_UPDATE");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(positionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(positionReceiver, filter);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(positionUpdater);
        try {
            unregisterReceiver(positionReceiver);
        } catch (Exception e) {
            // Ignore
        }
    }

    private final android.content.BroadcastReceiver positionReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && intent.hasExtra("x") && intent.hasExtra("z")) {
                double x = intent.getDoubleExtra("x", 0);
                double z = intent.getDoubleExtra("z", 0);
                updatePositionDisplay(x, z);
            }
        }
    };

    private void updateCurrentPosition() {
        // Use the same X the user sees on the main screen (zeroing offsets and
        // diameter mode included), so the value here always matches the DRO.
        double x = prefs.getFloat("current_x", 0);
        double z = prefs.getFloat("current_z", 0);
        updatePositionDisplay(x, z);
    }

    private void updatePositionDisplay(double x, double z) {
        tvCurrentX.setText(String.format(Locale.US, "%.3f", x));
        tvCurrentZ.setText(String.format(Locale.US, "%.3f", z));

        if (angleView != null) {
            angleView.setCurrentPosition(x, z);
        }

        if (!Double.isNaN(startX)) {
            updateRelativePosition(x, z);
        }
    }

    private void updateRelativePosition(double currentX, double currentZ) {
        double relX = currentX - startX;
        double relZ = currentZ - startZ;

        // Calculate angles
        double angleZ;
        if (Math.abs(relZ) < 0.001 && Math.abs(relX) < 0.001) {
            angleZ = 0;
        } else {
            angleZ = Math.toDegrees(Math.atan2(Math.abs(relX), Math.abs(relZ)));
            angleZ = Math.min(angleZ, 90);
        }
        double angleX = 90 - angleZ;

        // Update left panel
        tvAngleZ.setText(String.format(Locale.US, "%.2f°", angleZ));
        tvAngleX.setText(String.format(Locale.US, "%.2f°", angleX));

        // Calculate and display taper
        // Taper = tan(angle) or 1:n format
        double tanZ = Math.tan(Math.toRadians(angleZ));
        double tanX = Math.tan(Math.toRadians(angleX));

        // Format as "K=0.xxx" or "1:n"
        tvTaperZ.setText(formatTaper(tanZ));
        tvTaperX.setText(formatTaper(tanX));

        // Update view
        angleView.setMeasurements(relX, relZ, angleZ);
    }

    private void toggleStartPoint() {
        if (Double.isNaN(startX)) {
            // Use the same X the user sees on the main screen (zeroing offsets and
            // diameter mode included), so the value here always matches the DRO.
            startX = prefs.getFloat("current_x", 0);
            startZ = prefs.getFloat("current_z", 0);

            tvStartX.setText(String.format(Locale.US, "%.3f", startX));
            tvStartZ.setText(String.format(Locale.US, "%.3f", startZ));

            btnSetStart.setText("Точка установлена");
            btnSetStart.setBackgroundColor(colorButtonActive);

            angleView.setStartPoint(startX, startZ);
            updateCurrentPosition();
        } else {
            reset();
        }
    }

    private void reset() {
        startX = startZ = Double.NaN;

        tvStartX.setText("—");
        tvStartZ.setText("—");
        tvAngleZ.setText("—°");
        tvAngleX.setText("—°");
        tvTaperZ.setText("—");
        tvTaperX.setText("—");

        btnSetStart.setText("Установить точку");
        btnSetStart.setBackgroundColor(colorButtonNormal);

        angleView.reset();
    }

    /**
     * Format taper value as "1:n"
     * Регулируемое количество знаков после запятой:
     * - n < 10: 2 знака (1:3.44)
     * - 10 <= n < 100: 1 знак (1:10.0, 1:52.1)
     * - n >= 100: без знаков (1:100, 1:542)
     */
    private String formatTaper(double tan) {
        if (tan < 0.001) {
            return "—";
        } else {
            double n = 1.0 / tan;
            // Сначала округляем до 2 знаков чтобы проверить границу
            double nRounded2 = Math.round(n * 100.0) / 100.0;
            
            if (nRounded2 < 10) {
                return String.format(Locale.US, "1:%.2f", n);
            } else if (nRounded2 < 100) {
                return String.format(Locale.US, "1:%.1f", n);
            } else {
                return String.format(Locale.US, "1:%.0f", n);
            }
        }
    }

    private void enableFullscreenMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            );
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enableFullscreenMode();
        }
    }
}
