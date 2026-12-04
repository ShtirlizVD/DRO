package com.dro.lathe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.util.List;

/**
 * Чертёж шара в работе: сечение заготовки с прорезанными канавками,
 * цель-сфера пунктиром, текущая канавка со пульсирующей стрелкой и
 * резец на его фактических координатах Z/D - канавка «прорезается»
 * на чертеже прямо во время врезания.
 *
 * Координаты: Z вправо от центра шара (Z=0 - экватор, R - вершинка),
 * вертикаль - радиус; профиль зеркалится вниз, чтобы шар читался шаром.
 */
public class BallView extends View {

    private static final float Z_PAD = 0.30f;   // поле слева/справа от шара, доля R
    private static final float Y_PAD = 0.42f;   // поле сверху под стрелку, доля R

    private BallPassCalculator model;
    private boolean[] completed;      // завершённые канавки
    private int currentIndex = -1;    // текущая канавка
    private double liveZ = Double.NaN;
    private double liveD = Double.NaN;
    private float pulsePhase = 1f;    // 0..1, пульс стрелки

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private ValueAnimator pulse;

    private final int colorMaterial, colorMaterialEdge, colorSphere, colorSteel,
            colorDone, colorCurrent, colorDim, colorBright, colorBg;

    public BallView(Context context, AttributeSet attrs) {
        super(context, attrs);
        colorMaterial = getResources().getColor(R.color.button_bg);
        colorMaterialEdge = Color.rgb(0x9A, 0xA4, 0xB0);
        colorSphere = getResources().getColor(R.color.coord_d);
        colorSteel = getResources().getColor(R.color.text_bright);
        colorDone = getResources().getColor(R.color.pass_completed);
        colorCurrent = getResources().getColor(R.color.pass_current);
        colorDim = getResources().getColor(R.color.text_dim);
        colorBright = getResources().getColor(R.color.text_bright);
        colorBg = getResources().getColor(R.color.bg_darker);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** Обновить состояние и перерисовать. */
    public void update(BallPassCalculator model, boolean[] completed, int currentIndex,
                       double liveZ, double liveD) {
        this.model = model;
        this.completed = completed;
        this.currentIndex = currentIndex;
        this.liveZ = liveZ;
        this.liveD = liveD;
        updatePulse();
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (pulse != null) pulse.cancel();
    }

    private void updatePulse() {
        boolean need = model != null && currentIndex >= 0 && isAttachedToWindowCompat();
        if (need && pulse == null) {
            pulse = ValueAnimator.ofFloat(0.25f, 1f);
            pulse.setDuration(800);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setInterpolator(new LinearInterpolator());
            pulse.addUpdateListener(a -> {
                pulsePhase = (Float) a.getAnimatedValue();
                invalidate();
            });
            pulse.start();
        } else if (!need && pulse != null) {
            pulse.cancel();
            pulse = null;
        }
    }

    private boolean isAttachedToWindowCompat() {
        return getHandler() != null; // до onAttached бесится аниматор незачем
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawColor(colorBg);

        if (model == null || model.grooves.isEmpty()) {
            drawHint(canvas, w, h);
            return;
        }

        double r = model.ballDiameter / 2.0;
        // Изотропный масштаб: шар с полями вписан в вид
        double zSpan = 2 * r * (1 + Z_PAD);
        double ySpan = 2 * r * (1 + Y_PAD);
        float s = (float) Math.min(w / zSpan, h / ySpan);
        float cx = w / 2f;
        float cy = h / 2f;
        // Экватор чуть левее центра - справа длиннее (канавки и торец)
        cx += 0.15f * r * s;

        drawAxis(canvas, cx, cy, w, r, s);
        drawMaterial(canvas, cx, cy, r, s);
        drawSphere(canvas, cx, cy, r, s);
        drawGrooves(canvas, cx, cy, r, s);
        drawCurrentGroove(canvas, cx, cy, r, s);
        drawLiveTool(canvas, cx, cy, r, s);
        drawLabels(canvas, cx, cy, r, s);
        drawStatus(canvas, w, h);
    }

    /** Ось заготовки: Z вправо. */
    private void drawAxis(Canvas canvas, float cx, float cy, float w, double r, float s) {
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorDim);
        linePaint.setStrokeWidth(1.5f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setPathEffect(new DashPathEffect(new float[]{10, 8}, 0));
        canvas.drawLine(cx - (float) (r * (1 + Z_PAD)) * s, cy,
                cx + (float) (r * (1 + Z_PAD)) * s, cy, linePaint);
        linePaint.setPathEffect(null);
    }

    /**
     * Материал: профиль от штока (слева от экватора) до торца (Z=R),
     * зеркально вниз. Канавки вырезаны из профиля, текущая режется
     * живым положением резца.
     */
    private void drawMaterial(Canvas canvas, float cx, float cy, double r, float s) {
        path.reset();
        double zLeft = -r * (1 + Z_PAD * 0.7);
        int steps = 240;
        boolean started = false;
        // Верхняя половина профиля слева направо
        for (int i = 0; i <= steps; i++) {
            double z = zLeft + (r - zLeft) * i / steps;
            double h = materialRadius(z);
            float x = (float) (cx + z * s);
            float y = (float) (cy - h * s);
            if (!started) {
                path.moveTo(x, y);
                started = true;
            } else {
                path.lineTo(x, y);
            }
        }
        // Торец и нижняя половина справа налево (зеркально)
        for (int i = steps; i >= 0; i--) {
            double z = zLeft + (r - zLeft) * i / steps;
            double h = materialRadius(z);
            path.lineTo((float) (cx + z * s), (float) (cy + h * s));
        }
        path.close();

        fillPaint.reset();
        fillPaint.setAntiAlias(true);
        fillPaint.setColor(colorMaterial);
        fillPaint.setStyle(Paint.Style.FILL);
        canvas.drawPath(path, fillPaint);
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorMaterialEdge);
        linePaint.setStrokeWidth(2f);
        linePaint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(path, linePaint);
    }

    /** Радиус материала в сечении z: готовые канавки + живой резец. */
    private double materialRadius(double z) {
        double h = model.ballDiameter / 2.0;
        List<BallPassCalculator.GrooveInfo> gs = model.grooves;
        for (int i = 0; i < gs.size(); i++) {
            if (i == currentIndex || (completed != null && i < completed.length && completed[i])) {
                BallPassCalculator.GrooveInfo g = gs.get(i);
                if (z >= g.zStart && z <= g.zEnd) {
                    if (i == currentIndex) {
                        // текущая режется вживую: глубина по фактическому D
                        double live = Double.isNaN(liveD) ? model.ballDiameter : Math.min(model.ballDiameter, Math.max(liveD, g.targetD));
                        h = Math.min(h, live / 2.0);
                    } else {
                        h = Math.min(h, g.targetD / 2.0);
                    }
                }
            }
        }
        // Живой резец режет там, где он есть и куда врезан
        if (!Double.isNaN(liveD) && !Double.isNaN(liveZ) && liveD < model.ballDiameter - 0.05) {
            double zs = liveZ - model.toolWidth / 2.0;
            double ze = liveZ + model.toolWidth / 2.0;
            if (z >= zs && z <= ze) {
                h = Math.min(h, Math.max(0, liveD) / 2.0);
            }
        }
        return h;
    }

    /** Цель-сфера: пунктирная окружность R. */
    private void drawSphere(Canvas canvas, float cx, float cy, double r, float s) {
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorSphere);
        linePaint.setStrokeWidth(2.5f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setPathEffect(new DashPathEffect(new float[]{14, 10}, 0));
        canvas.drawCircle(cx, cy, (float) (r * s), linePaint);
        linePaint.setPathEffect(null);
    }

    /** Готовые канавки: зелёная подложка снятого. */
    private void drawGrooves(Canvas canvas, float cx, float cy, double r, float s) {
        if (completed == null) return;
        fillPaint.reset();
        fillPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.argb(0x50, Color.red(colorDone), Color.green(colorDone), Color.blue(colorDone)));
        for (int i = 0; i < model.grooves.size() && i < completed.length; i++) {
            if (!completed[i]) continue;
            drawNotch(canvas, cx, cy, s, model.grooves.get(i));
        }
    }

    private void drawNotch(Canvas canvas, float cx, float cy, float s,
                           BallPassCalculator.GrooveInfo g) {
        float x1 = (float) (cx + g.zStart * s);
        float x2 = (float) (cx + g.zEnd * s);
        float yTop = (float) (cy - model.ballDiameter / 2.0 * s);
        float yBot = (float) (cy + model.ballDiameter / 2.0 * s);
        float yD = (float) (cy - g.targetD / 2.0 * s);
        float yDb = (float) (cy + g.targetD / 2.0 * s);
        canvas.drawRect(x1, yTop, x2, yD, fillPaint);
        canvas.drawRect(x1, yDb, x2, yBot, fillPaint);
    }

    /** Текущая канавка: жёлтая подложка + пульсирующая стрелка. */
    private void drawCurrentGroove(Canvas canvas, float cx, float cy, double r, float s) {
        if (currentIndex < 0 || currentIndex >= model.grooves.size()) return;
        BallPassCalculator.GrooveInfo g = model.grooves.get(currentIndex);

        fillPaint.reset();
        fillPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.argb(0x60, 0xFF, 0xFF, 0x00));
        drawNotch(canvas, cx, cy, s, g);

        // Стрелка над канавкой
        int alpha = Math.round(90 + 165 * pulsePhase);
        int c = (colorCurrent & 0xFFFFFF) | (alpha << 24);
        fillPaint.setColor(c);
        float x = (float) (cx + g.zCenter * s);
        float apex = (float) (cy - (r + 0.06 * r) * s);
        float base = (float) (cy - (r + 0.26 * r) * s);
        float halfW = (float) (0.09 * r * s);
        path.reset();
        path.moveTo(x, apex);
        path.lineTo(x - halfW, base);
        path.lineTo(x + halfW, base);
        path.close();
        canvas.drawPath(path, fillPaint);
    }

    /** Резец на живых координатах: полотно шириной w, лезвие на живом D. */
    private void drawLiveTool(Canvas canvas, float cx, float cy, double r, float s) {
        if (Double.isNaN(liveZ) || Double.isNaN(liveD)) return;
        double rTool = model.ballDiameter / 2.0 + 0.45 * r; // полотно над заготовкой
        double zs = liveZ - model.toolWidth / 2.0;
        double ze = liveZ + model.toolWidth / 2.0;
        if (ze < -r * (1 + Z_PAD) || zs > r * (1 + Z_PAD)) return; // вне чертежа

        float x1 = (float) (cx + zs * s);
        float x2 = (float) (cx + ze * s);
        double d = Math.max(0, Math.min(liveD, model.ballDiameter));
        float yBlade = (float) (cy - d / 2.0 * s);
        float yTop = (float) (cy - rTool * s);

        fillPaint.reset();
        fillPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.argb(0x28, 0xFF, 0xFF, 0xFF));
        canvas.drawRect(x1, yTop, x2, yBlade, fillPaint);
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorSteel);
        linePaint.setStrokeWidth(2f);
        linePaint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(x1, yTop, x2, yBlade, linePaint);
    }

    /** Подписи: диаметр, центр, торец, ось Z, ход. */
    private void drawLabels(Canvas canvas, float cx, float cy, double r, float s) {
        float ts = sp(13);
        textPaint.setTextSize(ts);
        textPaint.setColor(colorDim);

        // Диаметр шара над сферой слева
        textPaint.setColor(colorSphere);
        canvas.drawText(String.format(java.util.Locale.US, "Ø%.1f", model.ballDiameter),
                (float) (cx - 0.55 * r * s), (float) (cy - (r + 0.10 * r) * s), textPaint);

        textPaint.setColor(colorDim);
        // Метка центра
        float x0 = cx;
        canvas.drawLine(x0, (float) (cy - r * s), x0, (float) (cy + r * s), thin());
        canvas.drawText("центр (Z=0)", x0, (float) (cy + (r + 0.22 * r) * s), textPaint);
        // Метка торца
        float xr = (float) (cx + r * s);
        canvas.drawText("торец", xr, (float) (cy + (r + 0.22 * r) * s), textPaint);
        // Ось
        canvas.drawText("Z", (float) (cx + r * (1 + Z_PAD) * s), cy - ts * 0.8f, textPaint);
    }

    private Paint thin() {
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorDim);
        linePaint.setStrokeWidth(1f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setPathEffect(new DashPathEffect(new float[]{6, 6}, 0));
        return linePaint;
    }

    /** Счётчик хода в углу чертежа. */
    private void drawStatus(Canvas canvas, float w, float h) {
        int total = model.grooves.size();
        int done = 0;
        if (completed != null) {
            for (int i = 0; i < Math.min(completed.length, total); i++) {
                if (completed[i]) done++;
            }
        }
        textPaint.setTextSize(sp(14));
        textPaint.setColor(done >= total ? colorDone : colorBright);
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(String.format(java.util.Locale.US, "выполнено %d/%d", done, total),
                sp(10), sp(10) + 14 * getResources().getDisplayMetrics().scaledDensity / 3f, textPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** Подсказка, когда параметры ещё не заданы. */
    private void drawHint(Canvas canvas, float w, float h) {
        textPaint.setTextSize(sp(16));
        textPaint.setColor(colorDim);
        canvas.drawText("Задайте Ø шара, ширину резца", w / 2f, h / 2f - sp(10), textPaint);
        canvas.drawText("и число итераций, затем «Начать»", w / 2f, h / 2f + sp(14), textPaint);
    }

    private float sp(int value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }
}
