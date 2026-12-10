package com.dro.lathe;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Шар: точение шаровой поверхности отрезным резцом по канавкам.
 *
 * Слева - таблица канавок по сторонам (к торцу и к шпинделю): целевые Z
 * и D, живые остатки «сколько осталось докрутить» (ΔZ, ΔD - уводить в
 * ноль). Когда обе дельты у текущей канавки зажаты в допуске, она
 * отмечается выполненной и текущей становится следующая. Справа - живой
 * чертёж (BallView): крупно показана только та четверть шара, которая
 * точится сейчас, канавка «прорезается» на чертеже прямо во время
 * врезания.
 *
 * Координаты: Z = 0 - плоскость центра шара, D установлен по заготовке.
 * Сторона к торцу (Z+) точится первой, затем к шпинделю (Z-). Прогресс
 * сохраняется по ключу параметров, параметры - последние введённые.
 */
public class BallActivity extends AppCompatActivity {

    private static final long LIVE_UPDATE_MS = 200; // период опроса живых координат
    private static final double EPS_Z = 0.05;       // допуск авто-отметки по Z, мм
    private static final double EPS_D = 0.05;       // допуск авто-отметки по D, мм
    private static final String PARAMS_PREFS = "ball_params";
    private static final String PROGRESS_PREFS = "ball_progress";

    private EditText etDiameter;
    private EditText etWidth;
    private EditText etIterations;
    private StrokeTextView tvLiveD;
    private StrokeTextView tvLiveZ;
    private ListView passesList;
    private ProgressBar progressBar;
    private TextView tvProgressValue;
    private TextView tvCrest;
    private BallView ballView;

    private BallPassCalculator model;
    private boolean[] completed;
    private int current = 0;      // индекс текущей канавки в model.grooves
    private double liveZ = Double.NaN;
    private double liveD = Double.NaN;
    private boolean finishAnnounced = false;

    private PassAdapter adapter;

    // Живые координаты обновляются опросом общего DROData (как в Помощнике резьбы)
    private final Handler liveHandler = new Handler();
    private final Runnable liveUpdater = new Runnable() {
        @Override
        public void run() {
            updateCurrentReadings();
            liveHandler.postDelayed(this, LIVE_UPDATE_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ball);

        enableFullscreenMode();

        etDiameter = findViewById(R.id.et_ball_diameter);
        etWidth = findViewById(R.id.et_tool_width);
        etIterations = findViewById(R.id.et_iterations);
        tvLiveD = findViewById(R.id.tv_live_d);
        tvLiveZ = findViewById(R.id.tv_live_z);
        passesList = findViewById(R.id.lv_ball_passes);
        progressBar = findViewById(R.id.pb_ball);
        tvProgressValue = findViewById(R.id.tv_ball_progress);
        tvCrest = findViewById(R.id.tv_ball_crest);
        ballView = findViewById(R.id.ball_view);

        Button btnStart = findViewById(R.id.btn_ball_start);
        Button btnReset = findViewById(R.id.btn_ball_reset);
        Button btnClose = findViewById(R.id.btn_ball_close);

        // Последний расчёт восстанавливаем молча, прогресс - из сохранёнки
        tryStartFromSavedParams();

        // Параметры вводятся через универсальное окно с экранной клавиатурой
        setupParamInputs();
        // Чертёж занимает ширину под свою пропорцию - без пустых полей,
        // остальное отдаётся таблице и живым координатам
        fitPreviewWidth();

        btnStart.setOnClickListener(v -> startCalculation());
        btnReset.setOnClickListener(v -> resetProgress());
        btnClose.setOnClickListener(v -> finish());

        // Тап по строке - сделать канавку текущей (отметки не стираются)
        passesList.setOnItemClickListener((parent, view, position, id) -> {
            if (model == null || adapter == null) return;
            Object row = adapter.getItem(position);
            if (!(row instanceof BallPassCalculator.GrooveInfo)) return;
            current = ((BallPassCalculator.GrooveInfo) row).index - 1;
            finishAnnounced = false;
            refreshUi();
        });
    }

    // --- параметры через экранную клавиатуру ---

    /** Тап по полю параметра - универсальное окно ввода с клавиатурой. */
    private void setupParamInputs() {
        bindParamInput(etDiameter, "Ø шара, мм", false);
        bindParamInput(etWidth, "Ширина резца, мм", false);
        bindParamInput(etIterations, "Итераций на сторону", true);
    }

    private void bindParamInput(EditText et, String title, final boolean integer) {
        et.setFocusable(false); // поле не правится на месте - только через диалог
        et.setFocusableInTouchMode(false);
        et.setOnClickListener(v -> {
            double current = 0;
            try {
                current = Double.parseDouble(
                        et.getText().toString().trim().replace(',', '.'));
            } catch (NumberFormatException ignored) {}
            String currentText = integer
                    ? String.valueOf((int) Math.round(current))
                    : String.format(Locale.US, "%.1f", current);
            InputDialogs.showValue(BallActivity.this, title, currentText, value -> {
                if (integer) {
                    et.setText(String.valueOf((int) Math.round(value)));
                } else {
                    et.setText(String.format(Locale.US, "%.1f", value));
                }
            });
        });
    }

    /**
     * Чертёж показывает четверть шара с пропорцией ≈ 0.76 ширины к
     * высоте. Ширину вида подгоняем под неё после первого лэйаута:
     * рисунок заполняет окно без пустых полей, а таблица и живые
     * координаты получают всё остальное. На узких экранах чертёж
     * не шире 42% строки.
     */
    private void fitPreviewWidth() {
        ballView.post(() -> {
            int h = ballView.getHeight();
            int rowW = ((ViewGroup) ballView.getParent()).getWidth();
            if (h <= 0 || rowW <= 0) return;
            int want = Math.round(h * 0.76f);
            int cap = Math.round(rowW * 0.42f);
            int w = Math.max(Math.round(dp(150f)), Math.min(want, cap));
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) ballView.getLayoutParams();
            lp.width = w;
            lp.weight = 0f;
            ballView.setLayoutParams(lp);
        });
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // --- расчёт и прогресс ---

    private void startCalculation() {
        Double d = parsePositive(etDiameter);
        Double w = parsePositive(etWidth);
        Integer n = parsePositiveInt(etIterations);
        if (d == null || w == null || n == null) {
            toast("Заполните Ø шара, ширину резца и число итераций");
            return;
        }
        if (d < 2 || d > 500) {
            toast("Ø шара - от 2 до 500 мм");
            return;
        }
        if (w <= 0 || w > d / 2) {
            toast("Ширина резца - от 0.1 до Ø/2 мм");
            return;
        }
        if (n < 2 || n > 99) {
            toast("Итераций на сторону - от 2 до 99");
            return;
        }

        saveParams(d, w, n);
        model = BallPassCalculator.calculate(d, w, n);
        completed = loadProgress(model.progressKey());
        current = firstIncomplete();
        finishAnnounced = allDone();

        adapter = new PassAdapter();
        passesList.setAdapter(adapter);
        passesList.setSelection(adapter.rowOf(current));
        refreshUi();
        int faceCount = 0;
        for (BallPassCalculator.GrooveInfo g : model.grooves) {
            if (g.side == BallPassCalculator.SIDE_FACE) faceCount++;
        }
        if (faceCount < model.requestedGrooves) {
            toast(String.format(Locale.US,
                    "Из %d итераций на сторону рабочих канавок %d (у экватора съём ~0)",
                    model.requestedGrooves, faceCount));
        }
    }

    /** Автовосстановление последнего расчёта при открытии экрана. */
    private void tryStartFromSavedParams() {
        SharedPreferences prefs = getSharedPreferences(PARAMS_PREFS, MODE_PRIVATE);
        if (!prefs.contains("d")) return;
        etDiameter.setText(String.format(Locale.US, "%.1f", prefs.getFloat("d", 40f)));
        etWidth.setText(String.format(Locale.US, "%.1f", prefs.getFloat("w", 3f)));
        etIterations.setText(String.valueOf(prefs.getInt("n", 12)));

        model = BallPassCalculator.calculate(prefs.getFloat("d", 40f),
                prefs.getFloat("w", 3f), prefs.getInt("n", 12));
        completed = loadProgress(model.progressKey());
        current = firstIncomplete();
        finishAnnounced = allDone();
        adapter = new PassAdapter();
        passesList.setAdapter(adapter);
        passesList.setSelection(adapter.rowOf(current));
        refreshUi();
    }

    private void resetProgress() {
        if (model == null) return;
        SharedPreferences prefs = getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        String key = model.progressKey();
        editor.remove(key + "_count");
        int total = model.grooves.size();
        for (int i = 0; i < total; i++) {
            editor.remove(key + "_" + i);
        }
        editor.apply();

        completed = new boolean[total];
        current = 0;
        finishAnnounced = false;
        refreshUi();
        toast("Прогресс сброшен");
    }

    private int firstIncomplete() {
        for (int i = 0; i < model.grooves.size(); i++) {
            if (i >= completed.length || !completed[i]) return i;
        }
        return model.grooves.size();
    }

    private boolean allDone() {
        return current >= model.grooves.size();
    }

    private boolean[] loadProgress(String key) {
        SharedPreferences prefs = getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE);
        int count = prefs.getInt(key + "_count", 0);
        boolean[] result = new boolean[model.grooves.size()];
        for (int i = 0; i < count && i < result.length; i++) {
            result[i] = prefs.getBoolean(key + "_" + i, false);
        }
        return result;
    }

    private void saveProgress() {
        if (model == null || completed == null) return;
        SharedPreferences prefs = getSharedPreferences(PROGRESS_PREFS, MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        String key = model.progressKey();
        editor.putInt(key + "_count", completed.length);
        for (int i = 0; i < completed.length; i++) {
            editor.putBoolean(key + "_" + i, completed[i]);
        }
        editor.apply();
    }

    private void saveParams(double d, double w, int n) {
        getSharedPreferences(PARAMS_PREFS, MODE_PRIVATE).edit()
                .putFloat("d", (float) d)
                .putFloat("w", (float) w)
                .putInt("n", n)
                .apply();
    }

    // --- живые показания и авто-переход ---

    private void updateCurrentReadings() {
        DROData active = DROData.getActive();
        if (active == null) {
            liveZ = Double.NaN;
            liveD = Double.NaN;
            tvLiveD.setText("-");
            tvLiveZ.setText("-");
        } else {
            liveD = active.getD();
            liveZ = active.getZ();
            tvLiveD.setText(String.format(Locale.US, "%.2f", liveD));
            tvLiveZ.setText(String.format(Locale.US, "%.2f", liveZ));
        }

        if (model == null || adapter == null) {
            ballView.update(null, null, -1, Double.NaN, Double.NaN);
            return;
        }

        autoCompleteCurrent();

        // Живые дельты и чертёж обновляются каждый опрос
        adapter.notifyDataSetChanged();
        ballView.update(model, completed, current, liveZ, liveD);
        updateProgressUi();
    }

    /**
     * Авто-переход: когда фактические Z и D совпали с целевыми в допуске,
     * канавка отмечается выполненной, текущей становится следующая.
     */
    private void autoCompleteCurrent() {
        if (current >= model.grooves.size()) return;
        if (Double.isNaN(liveZ) || Double.isNaN(liveD)) return;

        BallPassCalculator.GrooveInfo g = model.grooves.get(current);
        double dz = g.zCenter - liveZ;
        double dd = g.targetD - liveD;
        if (Math.abs(dz) > EPS_Z || Math.abs(dd) > EPS_D) return;

        completed[current] = true;
        saveProgress();
        current++;
        passesList.setSelection(adapter.rowOf(current));

        if (current >= model.grooves.size() && !finishAnnounced) {
            finishAnnounced = true;
            toast(String.format(Locale.US,
                    "Обе стороны подрезаны. Стержни у вершинок Ø %.1f мм - снять вручную",
                    model.stubDiameter));
        }
    }

    private void updateProgressUi() {
        int total = model.grooves.size();
        int done = countDone();
        progressBar.setMax(Math.max(1, total));
        progressBar.setProgress(done);
        tvProgressValue.setText(String.format(Locale.US, "%d/%d", done, total));
    }

    private int countDone() {
        int done = 0;
        for (int i = 0; i < model.grooves.size() && i < completed.length; i++) {
            if (completed[i]) done++;
        }
        return done;
    }

    private void refreshUi() {
        if (adapter != null) adapter.notifyDataSetChanged();
        if (model != null) {
            tvCrest.setText(String.format(Locale.US,
                    "на чистовую ≤ %.2f мм, стержни у вершинок Ø %.1f мм",
                    model.crestMax, model.stubDiameter));
            updateProgressUi();
        }
        ballView.update(model, completed, current, liveZ, liveD);
    }

    // --- адаптер таблицы ---

    /**
     * Строки таблицы: заголовок «К торцу (Z+)», его канавки, затем
     * «К шпинделю (Z-)» и его канавки. Внутри каждой стороны канавки
     * нумеруются заново - так с ними и работают у станка.
     */
    private class PassAdapter extends BaseAdapter {

        private static final int TYPE_HEADER = 0;
        private static final int TYPE_GROOVE = 1;

        private final List<Object> rows = new ArrayList<>();
        private final int[] sideNumbers; // номер канавки внутри стороны

        PassAdapter() {
            sideNumbers = new int[model.grooves.size()];
            int[] perSide = new int[2];
            int lastSide = -1;
            for (BallPassCalculator.GrooveInfo g : model.grooves) {
                if (g.side != lastSide) {
                    rows.add(g.side == BallPassCalculator.SIDE_FACE
                            ? "К торцу (Z+)" : "К шпинделю (Z-)");
                    lastSide = g.side;
                }
                rows.add(g);
                sideNumbers[g.index - 1] = ++perSide[g.side];
            }
        }

        /** Позиция строки канавки с данным индексом в model.grooves. */
        int rowOf(int grooveIndex) {
            int seen = -1;
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i) instanceof BallPassCalculator.GrooveInfo) {
                    seen++;
                    if (seen == grooveIndex) return i;
                }
            }
            return Math.max(0, rows.size() - 1);
        }

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position) instanceof BallPassCalculator.GrooveInfo
                    ? TYPE_GROOVE : TYPE_HEADER;
        }

        @Override
        public boolean isEnabled(int position) {
            return rows.get(position) instanceof BallPassCalculator.GrooveInfo;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Object row = rows.get(position);
            if (row instanceof String) {
                if (convertView == null) {
                    convertView = LayoutInflater.from(BallActivity.this)
                            .inflate(R.layout.item_ball_side_header, parent, false);
                }
                ((TextView) convertView.findViewById(R.id.tv_ball_side_header))
                        .setText((String) row);
                return convertView;
            }

            BallPassCalculator.GrooveInfo g = (BallPassCalculator.GrooveInfo) row;

            if (convertView == null) {
                convertView = LayoutInflater.from(BallActivity.this)
                        .inflate(R.layout.item_ball_pass, parent, false);
            }

            StrokeTextView tvNum = convertView.findViewById(R.id.tv_ball_num);
            StrokeTextView tvZ = convertView.findViewById(R.id.tv_ball_z);
            StrokeTextView tvD = convertView.findViewById(R.id.tv_ball_d);
            StrokeTextView tvDz = convertView.findViewById(R.id.tv_ball_dz);
            StrokeTextView tvDd = convertView.findViewById(R.id.tv_ball_dd);

            tvNum.setText(String.valueOf(sideNumbers[g.index - 1]));
            tvZ.setText(String.format(Locale.US, "%+.2f", g.zCenter));
            tvD.setText(String.format(Locale.US, "%.2f", g.targetD));

            // Остатки считаются только для текущей канавки - её и уводим в ноль
            boolean isCurrent = g.index - 1 == current;
            tvDz.setText(isCurrent && !Double.isNaN(liveZ)
                    ? String.format(Locale.US, "%+.2f", g.zCenter - liveZ) : "");
            tvDd.setText(isCurrent && !Double.isNaN(liveD)
                    ? String.format(Locale.US, "%+.2f", g.targetD - liveD) : "");

            // Контур цифр: тонкий тёмный, на жёлтой строке - чёрный
            int strokeColor = isCurrent ? 0xFF000000 : 0xFF303030;
            float strokeWidth = 3f;
            for (StrokeTextView v : new StrokeTextView[]{tvNum, tvZ, tvD, tvDz, tvDd}) {
                v.setStrokeWidth(strokeWidth);
                v.setStrokeColor(strokeColor);
            }

            boolean done = g.index - 1 < completed.length && completed[g.index - 1];
            int bgColor;
            if (isCurrent) {
                bgColor = getResources().getColor(R.color.pass_current);
            } else if (done) {
                bgColor = getResources().getColor(R.color.pass_completed);
            } else {
                bgColor = getResources().getColor(R.color.pass_pending);
            }
            convertView.setBackgroundColor(bgColor);

            return convertView;
        }
    }

    // --- мелочи ---

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private Double parsePositive(EditText et) {
        try {
            double v = Double.parseDouble(et.getText().toString().replace(',', '.'));
            return v > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parsePositiveInt(EditText et) {
        try {
            int v = Integer.parseInt(et.getText().toString().trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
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
        liveHandler.post(liveUpdater);
    }

    @Override
    protected void onPause() {
        super.onPause();
        liveHandler.removeCallbacks(liveUpdater);
    }
}
