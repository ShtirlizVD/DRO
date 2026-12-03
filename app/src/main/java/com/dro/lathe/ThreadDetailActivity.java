package com.dro.lathe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.List;
import java.util.Locale;

/**
 * Детальный экран резьбы с пошаговым списком проходов
 */
public class ThreadDetailActivity extends AppCompatActivity {

    public static final String EXTRA_THREAD_NAME = "thread_name";
    public static final String EXTRA_THREAD_TYPE = "thread_type"; // 0 = external, 1 = internal

    private static final String PREFS_NAME = "thread_progress";
    private static final String KEY_PREFIX = "pass_";

    private ThreadDatabase.ThreadInfo threadInfo;
    private ThreadDatabase.ThreadType threadType;
    private ThreadPassCalculator.CalculationResult calculation;
    private boolean[] completedPasses;

    private static final long LIVE_UPDATE_MS = 200; // период опроса живых координат

    // «Очень близко» к целевому диаметру прохода (мм): порог автоотметки
    // выполненных проходов по живому показанию оси D
    private static final double AUTO_COMPLETE_EPS = 0.02;
    private boolean inAutoComplete = false;

    private StrokeTextView tvHeaderName;
    private StrokeTextView tvHeaderPasses;
    private StrokeTextView tvHeaderDepth;
    private TextView tvStartDiameterLabel;
    private StrokeTextView tvStartDiameter;
    private StrokeTextView tvFinalDiameter;
    private StrokeTextView tvCurrentDiameter;
    private StrokeTextView tvZCoordinate;
    private TextView tvProgressPercent;
    private ProgressBar progressBar;
    private ListView passesList;
    private Button btnExternal;
    private Button btnInternal;
    private Button btnReset;
    private Button btnClose;

    // Живые координаты D (текущий диаметр) и Z обновляются опросом общего DROData
    private final Handler liveHandler = new Handler();
    private final Runnable liveUpdater = new Runnable() {
        @Override
        public void run() {
            updateCurrentReadings();
            liveHandler.postDelayed(this, LIVE_UPDATE_MS);
        }
    };

    private PassAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_thread_detail);

        // Включить полноэкранный режим
        enableFullscreenMode();

        // Get thread info from intent
        String threadName = getIntent().getStringExtra(EXTRA_THREAD_NAME);
        int typeIndex = getIntent().getIntExtra(EXTRA_THREAD_TYPE, 0);
        threadType = typeIndex == 1 ? ThreadDatabase.ThreadType.INTERNAL : ThreadDatabase.ThreadType.EXTERNAL;

        threadInfo = ThreadDatabase.findThread(threadName);
        if (threadInfo == null) {
            finish();
            return;
        }

        initViews();
        loadProgress();
        updateCalculation();
        setupListeners();
    }

    private void initViews() {
        tvHeaderName = findViewById(R.id.tv_header_name);
        tvHeaderPasses = findViewById(R.id.tv_header_passes);
        tvHeaderDepth = findViewById(R.id.tv_header_depth);
        btnExternal = findViewById(R.id.btn_external);
        btnInternal = findViewById(R.id.btn_internal);
        tvStartDiameterLabel = findViewById(R.id.tv_start_diameter_label);
        tvStartDiameter = findViewById(R.id.tv_start_diameter);
        tvFinalDiameter = findViewById(R.id.tv_final_diameter);
        tvCurrentDiameter = findViewById(R.id.tv_current_diameter);
        tvZCoordinate = findViewById(R.id.tv_z_coordinate);
        tvProgressPercent = findViewById(R.id.tv_progress_percent);
        progressBar = findViewById(R.id.progress_bar);
        passesList = findViewById(R.id.passes_list);
        btnReset = findViewById(R.id.btn_reset);
        btnClose = findViewById(R.id.btn_close);

        // Заголовок: обозначение резьбы с шагом, например «M10 х 1.500мм»
        tvHeaderName.setText(String.format(Locale.US, "%s х %.3fмм",
                threadInfo.name, threadInfo.pitch));
    }

    private void loadProgress() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int passCount = prefs.getInt(getProgressKey() + "_count", 0);
        completedPasses = new boolean[50]; // Max possible passes
        for (int i = 0; i < passCount; i++) {
            completedPasses[i] = prefs.getBoolean(getProgressKey() + "_" + i, false);
        }
    }

    private void saveProgress() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.putInt(getProgressKey() + "_count", calculation.passes.size());
        for (int i = 0; i < calculation.passes.size(); i++) {
            editor.putBoolean(getProgressKey() + "_" + i, calculation.passes.get(i).isCompleted);
        }
        editor.apply();
    }

    private String getProgressKey() {
        return KEY_PREFIX + threadInfo.name + "_" + threadType.name();
    }

    private void clearProgress() {
        for (int i = 0; i < completedPasses.length; i++) {
            completedPasses[i] = false;
        }
        // Убираем только прогресс этой резьбы и этого типа,
        // чтобы сброс здесь не стирал прогресс остальных резьб
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove(getProgressKey() + "_count");
        for (int i = 0; i < completedPasses.length; i++) {
            editor.remove(getProgressKey() + "_" + i);
        }
        editor.apply();
    }

    private void updateCalculation() {
        calculation = ThreadPassCalculator.calculate(threadInfo, threadType,
                ThreadPassCalculator.InfeedMethod.RADIAL, completedPasses);

        // Заголовок: число проходов и полная глубина проточки
        tvHeaderPasses.setText(String.format(Locale.US, "%d %s",
                calculation.totalPasses, passesWord(calculation.totalPasses)));
        tvHeaderDepth.setText(String.format(Locale.US, "%.3f проточка",
                calculation.totalDepth));

        // Наружная резьба начинается с заготовки (наружный диаметр),
        // внутренняя — с отверстия под резьбу (внутренний диаметр)
        boolean internal = threadType == ThreadDatabase.ThreadType.INTERNAL;
        tvStartDiameterLabel.setText(internal ? "Внутренний диаметр" : "Наружный диаметр");
        tvStartDiameter.setText(String.format(Locale.US, "%.3f",
                calculation.startDiameter));
        tvFinalDiameter.setText(String.format(Locale.US, "%.3f",
                calculation.finalDiameter));

        // Живые показания обновятся сразу, не дожидаясь таймера
        updateCurrentReadings();

        // Update progress
        int progress = (int) calculation.getProgressPercent();
        progressBar.setProgress(progress);
        tvProgressPercent.setText(String.format(Locale.US, "%d%%", progress));

        // Update type buttons
        btnExternal.setSelected(threadType == ThreadDatabase.ThreadType.EXTERNAL);
        btnInternal.setSelected(threadType == ThreadDatabase.ThreadType.INTERNAL);

        // Update list
        adapter = new PassAdapter(calculation);
        passesList.setAdapter(adapter);

        // Список следует за текущим проходом
        scrollCurrentPassIntoView();

        // Крупные надписи подгоняются под ширину экрана после смены текстов
        refitTexts();
    }

    private void setupListeners() {
        btnExternal.setOnClickListener(v -> {
            if (threadType != ThreadDatabase.ThreadType.EXTERNAL) {
                threadType = ThreadDatabase.ThreadType.EXTERNAL;
                clearProgress();
                updateCalculation();
            }
        });

        btnInternal.setOnClickListener(v -> {
            if (threadType != ThreadDatabase.ThreadType.INTERNAL) {
                threadType = ThreadDatabase.ThreadType.INTERNAL;
                clearProgress();
                updateCalculation();
            }
        });

        btnReset.setOnClickListener(v -> {
            clearProgress();
            for (ThreadPassCalculator.PassInfo pass : calculation.passes) {
                pass.isCompleted = false;
            }
            updateCalculation();
        });

        btnClose.setOnClickListener(v -> finish());

        passesList.setOnItemClickListener((parent, view, position, id) -> {
            ThreadPassCalculator.PassInfo pass = calculation.passes.get(position);

            // Toggle completion
            pass.isCompleted = !pass.isCompleted;
            // calculate() читает отметки из массива completedPasses:
            // без синхронизации updateCalculation() откатит переключение
            completedPasses[position] = pass.isCompleted;

            // Update completed passes array
            recalculateProgress();

            saveProgress();
            updateCalculation();
        });
    }

    private void recalculateProgress() {
        calculation.completedPasses = 0;
        calculation.completedDepth = 0;

        double cumulative = 0;
        for (ThreadPassCalculator.PassInfo pass : calculation.passes) {
            cumulative += pass.depthIncrement;
            if (pass.isCompleted) {
                calculation.completedPasses++;
                calculation.completedDepth = cumulative;
            }
        }
    }

    /**
     * Живые показания DRO: текущий диаметр (ось D) и координата Z.
     * MainActivity регистрирует свой DROData через DROData.setActive(),
     * Bluetooth-поток продолжает его обновлять, пока открыт этот экран.
     */
    private void updateCurrentReadings() {
        DROData active = DROData.getActive();
        if (active == null) {
            tvCurrentDiameter.setText("-");
            tvZCoordinate.setText("-");
            return;
        }
        double currentD = active.getD();
        tvCurrentDiameter.setText(String.format(Locale.US, "%.3f", currentD));
        tvZCoordinate.setText(String.format(Locale.US, "%.3f", active.getZ()));

        // Автоотметка проходов по текущему диаметру D
        autoCompleteByDiameter(currentD);
    }

    /**
     * Автоотметка по живому диаметру D: когда текущий диаметр подходит
     * вплотную к целевому диаметру прохода, все предыдущие проходы
     * считаются выполненными. Наружная резьба режется от большего
     * диаметра к меньшему, внутренняя — от меньшего к большему;
     * у конечного диаметра резьба считается выполненной целиком.
     */
    private void autoCompleteByDiameter(double currentD) {
        if (inAutoComplete || calculation == null
                || calculation.passes == null || calculation.passes.isEmpty()) {
            return;
        }

        List<ThreadPassCalculator.PassInfo> passes = calculation.passes;
        boolean descending = calculation.finalDiameter < calculation.startDiameter;

        int markCount = 0;
        for (int i = 0; i < passes.size(); i++) {
            if (Math.abs(currentD - passes.get(i).diameterTarget) <= AUTO_COMPLETE_EPS) {
                // Подошли к цели прохода i — выполнены все предыдущие
                markCount = i;
                break;
            }
        }
        // Дошли до конечного диаметра — резьба выполнена полностью
        double lastDiameter = passes.get(passes.size() - 1).diameterTarget;
        if (descending ? currentD <= lastDiameter + AUTO_COMPLETE_EPS
                : currentD >= lastDiameter - AUTO_COMPLETE_EPS) {
            markCount = passes.size();
        }

        boolean changed = false;
        for (int i = 0; i < markCount; i++) {
            ThreadPassCalculator.PassInfo pass = passes.get(i);
            if (!pass.isCompleted) {
                pass.isCompleted = true;
                // calculate() читает отметки из массива completedPasses
                completedPasses[i] = true;
                changed = true;
            }
        }
        if (!changed) return;

        // Защита от рекурсии: updateCalculation() снова вызовет опрос D
        inAutoComplete = true;
        try {
            recalculateProgress();
            saveProgress();
            updateCalculation();
        } finally {
            inAutoComplete = false;
        }
    }

    /**
     * Пересчитать крупные надписи под фактическую ширину экрана.
     * Вызывается после смены расчёта: тексты меняются, поэтому меряем заново.
     */
    private void refitTexts() {
        findViewById(android.R.id.content).post(() -> {
            fitHeader();
            fitSquareValues();
        });
    }

    /**
     * Автопрокрутка списка проходов: пока текущий проход помещается
     * на экране, список стоит на месте; когда следующий проход
     * перестаёт помещаться, список сдвигается на один шаг так, что
     * только что выполненный проход стоит на второй строке снизу
     * (при переходе на 7-й проход 6-й встаёт там, где раньше был 4-й).
     */
    private void scrollCurrentPassIntoView() {
        if (passesList.getChildCount() > 0) {
            positionListAtCurrentPass();
        } else {
            // Список ещё не разложен — дождёмся первого layout
            passesList.post(() -> positionListAtCurrentPass());
        }
    }

    private void positionListAtCurrentPass() {
        if (calculation == null || calculation.passes.isEmpty()) return;

        // Текущий проход — первый невыполненный
        int current = -1;
        for (int i = 0; i < calculation.passes.size(); i++) {
            if (!calculation.passes.get(i).isCompleted) {
                current = i;
                break;
            }
        }
        if (current < 0) {
            current = calculation.passes.size(); // всё выполнено
        }

        // Сколько строк списка реально видно на экране
        View first = passesList.getChildAt(0);
        if (first == null || first.getHeight() == 0) return;
        int rowPitch = first.getHeight() + passesList.getDividerHeight();
        int listHeight = passesList.getHeight()
                - passesList.getPaddingTop() - passesList.getPaddingBottom();
        int visible = Math.max(1, listHeight / rowPitch);

        int firstPos;
        if (current + 1 > visible) {
            // Текущий проход за нижним краем: строка выше текущего —
            // вторая снизу, под текущим остаётся одна строка запаса
            firstPos = current - (visible - 2);
        } else {
            firstPos = 0;
        }
        firstPos = Math.max(0, Math.min(firstPos, calculation.passes.size() - visible));
        passesList.setSelection(firstPos);
    }

    /**
     * Заголовок: сегменты центрированы в колонках, базовые размеры заданы
     * под широкий экран; на узком пропорционально уменьшаем текст,
     * чтобы он не обрезался.
     */
    private void fitHeader() {
        TextView[] views = {tvHeaderName, tvHeaderPasses, tvHeaderDepth};
        View[] columns = {findViewById(R.id.header_col_name),
                findViewById(R.id.header_col_passes), findViewById(R.id.header_col_depth)};
        float[] baseSp = {40f, 26f, 26f};
        if (columns[0].getWidth() <= 0) return;

        for (int i = 0; i < views.length; i++) {
            views[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp[i]);
        }

        float k = 1f;
        for (int i = 0; i < views.length; i++) {
            CharSequence t = views[i].getText();
            float w = views[i].getPaint().measureText(t == null ? "" : t.toString());
            float avail = columns[i].getWidth() - 4;
            k = Math.min(k, avail / Math.max(w, 1f));
        }
        for (int i = 0; i < views.length; i++) {
            views[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp[i] * Math.min(k, 1f));
        }
    }

    /**
     * Значения в квадратах: общий масштаб по самому широкому числу
     * (координата Z бывает и трёхзначной, и с минусом)
     */
    private void fitSquareValues() {
        View square = findViewById(R.id.square_start);
        int avail = square.getWidth() - square.getPaddingLeft() - square.getPaddingRight();
        if (avail <= 0) return;

        StrokeTextView[] values = {tvStartDiameter, tvFinalDiameter,
                tvCurrentDiameter, tvZCoordinate};
        for (StrokeTextView v : values) {
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f);
        }
        float max = 1f;
        for (StrokeTextView v : values) {
            CharSequence t = v.getText();
            max = Math.max(max, v.getPaint().measureText(t == null ? "" : t.toString()));
        }
        // Живые значения (D и Z) меняются во время работы: оставляем запас
        // под самый широкий вариант чтения с минусом
        max = Math.max(max, tvZCoordinate.getPaint().measureText("-888.888"));
        float k = Math.min(1f, avail / max);
        for (StrokeTextView v : values) {
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f * k);
        }
    }

    /**
     * Правильная форма слова «проход» для числа проходов
     */
    private static String passesWord(int n) {
        int n10 = n % 10;
        int n100 = n % 100;
        if (n10 == 1 && n100 != 11) return "проход";
        if (n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14)) return "прохода";
        return "проходов";
    }

    /**
     * Адаптер для списка проходов
     */
    private class PassAdapter extends ArrayAdapter<ThreadPassCalculator.PassInfo> {

        PassAdapter(ThreadPassCalculator.CalculationResult result) {
            super(ThreadDetailActivity.this, R.layout.item_pass, result.passes);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(getContext())
                        .inflate(R.layout.item_pass, parent, false);
            }

            ThreadPassCalculator.PassInfo pass = getItem(position);

            StrokeTextView tvPassNumber = convertView.findViewById(R.id.tv_pass_number);
            StrokeTextView tvDepthInc = convertView.findViewById(R.id.tv_depth_inc);
            StrokeTextView tvTotalDepth = convertView.findViewById(R.id.tv_total_depth);
            StrokeTextView tvDiameter = convertView.findViewById(R.id.tv_diameter);
            ImageView ivStatus = convertView.findViewById(R.id.iv_status);

            // Determine if this is a spring pass (depth increment is 0)
            boolean isSpringPass = pass.depthIncrement == 0 && position > 0;

            tvPassNumber.setText(String.valueOf(pass.passNumber));
            tvDepthInc.setText(String.format(Locale.US, "%.3f", pass.depthIncrement));
            tvTotalDepth.setText(String.format(Locale.US, "%.3f", pass.totalDepth));
            tvDiameter.setText(String.format(Locale.US, "%.3f", pass.diameterTarget));

            // Set colors based on state
            int bgColor = Color.TRANSPARENT;
            int textColor = getResources().getColor(R.color.text_bright);

            if (pass.isCompleted) {
                if (isSpringPass) {
                    bgColor = getResources().getColor(R.color.pass_spring);
                } else {
                    bgColor = getResources().getColor(R.color.pass_completed);
                }
                ivStatus.setImageResource(android.R.drawable.checkbox_on_background);
                ivStatus.setColorFilter(getResources().getColor(R.color.pass_completed));
            } else {
                bgColor = getResources().getColor(R.color.pass_pending);
                ivStatus.setImageResource(android.R.drawable.checkbox_off_background);
                ivStatus.setColorFilter(getResources().getColor(R.color.text_dim));
            }

            convertView.setBackgroundColor(bgColor);

            // Highlight next pass to do
            boolean current = !pass.isCompleted && isNextPass(position);
            if (current) {
                convertView.setBackgroundColor(getResources().getColor(R.color.pass_current));
            }

            // Контур цифр: тонкий тёмный, а на жёлтой строке следующего
            // прохода — чёрный, чтобы цифры читались на ярком фоне.
            // 4f — под крупные цифры (45-48sp), на мелких выглядел бы грубо
            int strokeColor = current ? Color.BLACK : 0xFF303030;
            tvPassNumber.setStrokeWidth(4f);
            tvPassNumber.setStrokeColor(strokeColor);
            tvDepthInc.setStrokeWidth(4f);
            tvDepthInc.setStrokeColor(strokeColor);
            tvTotalDepth.setStrokeWidth(4f);
            tvTotalDepth.setStrokeColor(strokeColor);
            tvDiameter.setStrokeWidth(4f);
            tvDiameter.setStrokeColor(strokeColor);

            return convertView;
        }

        private boolean isNextPass(int position) {
            // Check if all previous passes are completed
            for (int i = 0; i < position; i++) {
                if (!calculation.passes.get(i).isCompleted) {
                    return false;
                }
            }
            return true;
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

    @Override
    protected void onResume() {
        super.onResume();
        // Живые координаты: опрашиваем общий DROData каждые LIVE_UPDATE_MS
        liveHandler.post(liveUpdater);
    }

    @Override
    protected void onPause() {
        super.onPause();
        liveHandler.removeCallbacks(liveUpdater);
    }
}
