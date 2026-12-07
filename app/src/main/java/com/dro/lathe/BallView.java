package com.dro.lathe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.List;

/**
 * Живой чертёж шара в работе.
 *
 * Показывается только четверть сечения, которая точится прямо сейчас:
 * Z от экватора до вершинки (сторона к торцу) либо от экватора до полюса
 * (сторона к шпинделю), по вертикали - от оси до R. Четверть вписана в
 * вид крупно - как масштабирование рабочей зоны. Противоположная сторона
 * не рисуется. Когда сторона закончена, чертёж плавно переезжает на
 * другую сторону; когда готовы обе - отъезжает и показывает шар целиком
 * (нижняя половина «разворачивается» из оси).
 *
 * Координаты: Z вправо, Z=0 - экватор, торец на Z=+R, к шпинделю - минус.
 * Резец идёт сверху; сечение осесимметричное, поэтому в рабочей четверти
 * зеркалить вниз нечего - снизу ось заготовки.
 */
public class BallView extends View {

    /** Камера: окно в координатах модели задаётся долями от R. */
    private static final int MODE_NONE = 0;       // ещё не рисовали
    private static final int MODE_HINT = 1;       // параметры не заданы
    private static final int MODE_Q_FACE = 2;     // четверть: сторона к торцу
    private static final int MODE_Q_SPINDLE = 3;  // четверть: сторона к шпинделю
    private static final int MODE_FULL = 4;       // всё готово - шар целиком

    // {zLeft, zRight, rTop, rBottom, mirror} в долях R
    private static final float[] CAM_HINT =      {-1.32f, 1.32f, 1.44f, -1.44f, 1f};
    private static final float[] CAM_Q_FACE =    {-0.16f, 1.18f, 1.58f, -0.20f, 0f};
    private static final float[] CAM_Q_SPINDLE = {-1.18f, 0.16f, 1.58f, -0.20f, 0f};
    private static final float[] CAM_FULL =      {-1.32f, 1.32f, 1.44f, -1.44f, 1f};

    private static final int PROFILE_SAMPLES = 720; // сэмплов профиля на обновление
    private static final long CAM_ANIM_MS = 600;    // переезд камеры, мс

    private BallPassCalculator model;
    private boolean[] completed;      // завершённые канавки
    private int currentIndex = -1;    // текущая канавка
    private double liveZ = Double.NaN;
    private double liveD = Double.NaN;
    private float pulsePhase = 1f;    // 0..1, пульс стрелки

    // Камера (текущие значения, анимируются)
    private int camMode = MODE_NONE;
    private final float[] cam = new float[5];
    private final float[] camFrom = new float[5];
    private final float[] camTo = new float[5];
    private ValueAnimator camAnim;

    // Кэш профиля материала: радиус по сэмплам Z от profZ0 до profZ1
    private float[] profile;      // текущий профиль: готовые + текущая + живой резец
    private float[] profileDone;  // только завершённые канавки (зелёная подложка)
    private double profZ0, profZD;

    // Текущее преобразование модель->пиксели (заполняется в onDraw)
    private float mZl, mZr, mS, mOx, mRt, mOy;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        rebuildProfile();
        retargetCamera();
        updatePulse();
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (pulse != null) pulse.cancel();
        if (camAnim != null) camAnim.cancel();
    }

    // --- камера ---

    /** Выбрать целевой режим камеры и при смене плавно переехать. */
    private void retargetCamera() {
        int target;
        float[] params;
        if (model == null || model.grooves.isEmpty()) {
            target = MODE_HINT;
            params = CAM_HINT;
        } else if (currentIndex < 0 || currentIndex >= model.grooves.size()) {
            target = MODE_FULL;
            params = CAM_FULL;
        } else if (model.grooves.get(currentIndex).side == BallPassCalculator.SIDE_SPINDLE) {
            target = MODE_Q_SPINDLE;
            params = CAM_Q_SPINDLE;
        } else {
            target = MODE_Q_FACE;
            params = CAM_Q_FACE;
        }
        if (target == camMode) return;

        boolean first = (camMode == MODE_NONE);
        camMode = target;
        if (first) {
            // Первое появление: начать с полного вида и приблизиться к цели
            System.arraycopy(CAM_FULL, 0, cam, 0, 5);
            if (target == MODE_HINT) {
                System.arraycopy(params, 0, cam, 0, 5);
                return;
            }
        }
        System.arraycopy(cam, 0, camFrom, 0, 5);
        System.arraycopy(params, 0, camTo, 0, 5);
        if (camAnim != null) camAnim.cancel();
        camAnim = ValueAnimator.ofFloat(0f, 1f);
        camAnim.setDuration(CAM_ANIM_MS);
        camAnim.setInterpolator(new DecelerateInterpolator());
        camAnim.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            for (int i = 0; i < 5; i++) {
                cam[i] = camFrom[i] + (camTo[i] - camFrom[i]) * f;
            }
            invalidate();
        });
        camAnim.start();
    }

    private void updatePulse() {
        boolean need = model != null && currentIndex >= 0
                && currentIndex < model.grooves.size() && isAttachedToWindowCompat();
        if (need && pulse == null) {
            pulse = ValueAnimator.ofFloat(0.25f, 1f);
            pulse.setDuration(800);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setInterpolator(new android.view.animation.LinearInterpolator());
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

    // --- профиль материала ---

    /** Пересчитать кэши радиуса материала по сэмплам Z (оба края с запасом). */
    private void rebuildProfile() {
        if (model == null || model.grooves.isEmpty()) {
            profile = null;
            profileDone = null;
            return;
        }
        double r = model.ballDiameter / 2.0;
        profZ0 = -1.35 * r;
        profZD = 2.70 * r / (PROFILE_SAMPLES - 1);
        if (profile == null) {
            profile = new float[PROFILE_SAMPLES];
            profileDone = new float[PROFILE_SAMPLES];
        }
        for (int i = 0; i < PROFILE_SAMPLES; i++) {
            double z = profZ0 + i * profZD;
            profile[i] = (float) materialRadius(z, true);
            profileDone[i] = (float) materialRadius(z, false);
        }
    }

    /**
     * Радиус материала в сечении z. withCurrent: учитывать текущую канавку
     * и живой резец (для поверхности материала); без него - только готовые
     * канавки (для зелёной подложки снятого).
     */
    private double materialRadius(double z, boolean withCurrent) {
        double r = model.ballDiameter / 2.0;
        if (z > r) return 0; // правее торца материала нет
        double h = r;
        List<BallPassCalculator.GrooveInfo> gs = model.grooves;
        for (int i = 0; i < gs.size(); i++) {
            boolean active = withCurrent && i == currentIndex;
            if (active || (completed != null && i < completed.length && completed[i])) {
                BallPassCalculator.GrooveInfo g = gs.get(i);
                if (z >= g.zStart && z <= g.zEnd) {
                    double d = g.targetD;
                    if (active && !Double.isNaN(liveD)) {
                        // текущая режется вживую: глубина по фактическому D
                        d = Math.min(model.ballDiameter, Math.max(liveD, g.targetD));
                    }
                    h = Math.min(h, d / 2.0);
                }
            }
        }
        // Живой резец режет там, где он есть и куда врезан
        if (withCurrent && !Double.isNaN(liveD) && !Double.isNaN(liveZ)
                && liveD < model.ballDiameter - 0.05) {
            double zs = liveZ - model.toolWidth / 2.0;
            double ze = liveZ + model.toolWidth / 2.0;
            if (z >= zs && z <= ze && z <= r) {
                h = Math.min(h, Math.max(0, liveD) / 2.0);
            }
        }
        return h;
    }

    /** Радиус текущего профиля в сечении z из кэша (с интерполяцией). */
    private double profileAt(double z) {
        return sampleAt(profile, z);
    }

    /** Радиус профиля завершённых канавок в сечении z из кэша. */
    private double profileDoneAt(double z) {
        return sampleAt(profileDone, z);
    }

    private double sampleAt(float[] arr, double z) {
        if (arr == null) return 0;
        double t = (z - profZ0) / profZD;
        if (t <= 0) return arr[0];
        if (t >= PROFILE_SAMPLES - 1) return arr[PROFILE_SAMPLES - 1];
        int i = (int) t;
        double f = t - i;
        return arr[i] * (1 - f) + arr[i + 1] * f;
    }

    // --- отрисовка ---

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawColor(colorBg);

        if (model == null || model.grooves.isEmpty() || profile == null) {
            drawHint(canvas, w, h);
            return;
        }

        double r = model.ballDiameter / 2.0;
        // Окно камеры в мм и масштаб модель->пиксели
        mZl = cam[0] * (float) r;
        mZr = cam[1] * (float) r;
        mRt = cam[2] * (float) r;
        float rb = cam[3] * (float) r;
        float mirror = cam[4];
        mS = Math.min(w / (mZr - mZl), h / (mRt - rb));
        mOx = (w - (mZr - mZl) * mS) / 2f;
        mOy = (h - (mRt - rb) * mS) / 2f;

        drawMaterial(canvas, mirror, r);
        drawRemoved(canvas, mirror, r);
        drawSphere(canvas, r, mirror);
        drawShankFade(canvas, w, h, r);
        drawAxis(canvas, w, r, mirror);
        drawCurrentGroove(canvas, r);
        drawLiveTool(canvas, r);
        drawLabels(canvas, w, r, mirror);
        drawStatus(canvas, w);
    }

    /** Модельный Z -> пиксель X. */
    private float xOf(double z) {
        return mOx + (float) (z - mZl) * mS;
    }

    /** Модельный радиус (вверх - минус) -> пиксель Y. */
    private float yOf(double rad) {
        return mOy + (float) (mRt - rad) * mS;
    }

    /**
     * Материал: профиль сверху, вниз до оси; в полном виде нижняя половина
     * зеркалится с множителем mirror (0..1) - при отъезде камеры она
     * «разворачивается» из оси. Всё строго внутри окна камеры: материал,
     * продолжающийся за край окна, обрезается рамкой.
     */
    private void drawMaterial(Canvas canvas, float mirror, double r) {
        double zEnd = Math.min(mZr, r); // торец или правый край окна
        double zA = mZl;
        int steps = 260;
        path.reset();
        path.moveTo(xOf(zA), yOf(profileAt(zA)));
        for (int i = 1; i <= steps; i++) {
            double z = zA + (zEnd - zA) * i / steps;
            path.lineTo(xOf(z), yOf(profileAt(z)));
        }
        // Правая граница: торец (вертикальная грань) или край окна,
        // если материал продолжается дальше (экватор/шток не в кадре).
        double hEnd = profileAt(zEnd);
        path.lineTo(xOf(zEnd), yOf(-mirror * hEnd));
        for (int i = steps; i >= 0; i--) {
            double z = zA + (zEnd - zA) * i / steps;
            path.lineTo(xOf(z), yOf(-mirror * profileAt(z)));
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

    /**
     * Шток за полюсом к шпинделю - отходы, его отрежут в конце.
     * Затемняем от края окна до полюса, чтобы читалось «дальше запас».
     * Пока полюс не в кадре, затемнения нет - всё видимое обрабатывается.
     */
    private void drawShankFade(Canvas canvas, float w, float h, double r) {
        float x0 = Math.max(0f, xOf(mZl));
        float xEnd = xOf(-r);
        if (xEnd <= x0 + 1f) return;
        fadePaint.reset();
        fadePaint.setAntiAlias(true);
        fadePaint.setStyle(Paint.Style.FILL);
        fadePaint.setShader(new LinearGradient(x0, 0, xEnd, 0,
                colorBg, colorBg & 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRect(x0, 0, xEnd, h, fadePaint);
        fadePaint.setShader(null);
    }

    /** Ось заготовки (Z) и плоскость центра (экватор). */
    private void drawAxis(Canvas canvas, float w, double r, float mirror) {
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorDim);
        linePaint.setStrokeWidth(1.5f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setPathEffect(new DashPathEffect(new float[]{10, 8}, 0));
        canvas.drawLine(0, yOf(0), w, yOf(0), linePaint);
        // Плоскость центра - от верха сферы вниз до зеркальной границы
        linePaint.setPathEffect(new DashPathEffect(new float[]{6, 6}, 0));
        canvas.drawLine(xOf(0), yOf(r), xOf(0), yOf(-mirror * r), linePaint);
        linePaint.setPathEffect(null);
    }

    /**
     * Цель-сфера: пунктирная дуга R в пределах окна камеры. Верхняя
     * половина - полная дуга; нижняя разворачивается из оси множителем
     * mirror вместе с профилем (в четверти mirror = 0 - низ не рисуется).
     * У экватора линия сферы продолжается в сторону запаса и растворяется
     * затемнением штока; при переезде камеры дуга плавно уезжает вместе
     * с окном, без исчезновений.
     */
    private void drawSphere(Canvas canvas, double r, float mirror) {
        double zLo = Math.max(mZl, -r);
        double zHi = Math.min(mZr, r);
        if (zHi <= zLo) return;
        linePaint.reset();
        linePaint.setAntiAlias(true);
        linePaint.setColor(colorSphere);
        linePaint.setStrokeWidth(2.5f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setPathEffect(new DashPathEffect(new float[]{14, 10}, 0));
        int steps = 160;
        path.reset();
        for (int i = 0; i <= steps; i++) { // верхняя дуга: слева направо
            double z = zLo + (zHi - zLo) * i / steps;
            double y = Math.sqrt(Math.max(0.0, r * r - z * z));
            if (i == 0) path.moveTo(xOf(z), yOf(y));
            else path.lineTo(xOf(z), yOf(y));
        }
        if (mirror > 0.001f) { // нижняя дуга: разворот из оси, справа налево
            for (int i = steps; i >= 0; i--) {
                double z = zLo + (zHi - zLo) * i / steps;
                double y = Math.sqrt(Math.max(0.0, r * r - z * z));
                path.lineTo(xOf(z), yOf(-mirror * y));
            }
        }
        canvas.drawPath(path, linePaint);
        linePaint.setPathEffect(null);
    }

    /**
     * Снятое черновое: зелёная подложка между исходной поверхностью
     * заготовки и профилем завершённых канавок. Одна фигура вместо
     * прямоугольников на канавку - на стыках перекрывающихся канавок
     * нет швов от двойной полупрозрачности.
     */
    private void drawRemoved(Canvas canvas, float mirror, double r) {
        double zEnd = Math.min(mZr, r);
        double zA = mZl;
        if (zEnd <= zA) return;
        int steps = 200;
        float xEnd = xOf(zEnd); // правая граница - окно камеры

        fillPaint.reset();
        fillPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.argb(0x50, Color.red(colorDone),
                Color.green(colorDone), Color.blue(colorDone)));

        path.reset();
        path.moveTo(xOf(zA), yOf(r));
        path.lineTo(xEnd, yOf(r));
        path.lineTo(xEnd, yOf(profileDoneAt(zEnd)));
        for (int i = steps; i >= 0; i--) {
            double z = zA + (zEnd - zA) * i / steps;
            path.lineTo(xOf(z), yOf(profileDoneAt(z)));
        }
        path.close();
        canvas.drawPath(path, fillPaint);

        if (mirror > 0.01f) { // в полном виде - зеркально вниз
            path.reset();
            path.moveTo(xOf(zA), yOf(-mirror * r));
            path.lineTo(xEnd, yOf(-mirror * r));
            path.lineTo(xEnd, yOf(-mirror * profileDoneAt(zEnd)));
            for (int i = steps; i >= 0; i--) {
                double z = zA + (zEnd - zA) * i / steps;
                path.lineTo(xOf(z), yOf(-mirror * profileDoneAt(z)));
            }
            path.close();
            canvas.drawPath(path, fillPaint);
        }
    }

    /** Текущая канавка: жёлтая полоса до целевого дна + пульсирующая стрелка. */
    private void drawCurrentGroove(Canvas canvas, double r) {
        if (currentIndex < 0 || currentIndex >= model.grooves.size()) return;
        BallPassCalculator.GrooveInfo g = model.grooves.get(currentIndex);

        // Жёлтая полоса - объём канавки: от исходной поверхности до целевого дна
        fillPaint.reset();
        fillPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.argb(0x60, 0xFF, 0xFF, 0x00));
        float x1 = Math.max(xOf(mZl), xOf(g.zStart));
        float x2 = Math.min(xOf(mZr), xOf(g.zEnd));
        if (x2 > x1) {
            canvas.drawRect(x1, yOf(r), x2, yOf(g.targetD / 2.0), fillPaint);
            if (cam[4] > 0.01f) {
                canvas.drawRect(x1, yOf(-cam[4] * g.targetD / 2.0),
                        x2, yOf(-cam[4] * r), fillPaint);
            }
        }

        // Стрелка над канавкой (не шире полотна резца)
        int alpha = Math.round(90 + 165 * pulsePhase);
        int c = (colorCurrent & 0xFFFFFF) | (alpha << 24);
        fillPaint.setColor(c);
        float x = xOf(g.zCenter);
        float apex = yOf(r + 0.05 * r);
        float base = yOf(r + 0.25 * r);
        float halfW = (float) Math.min(0.09 * r, model.toolWidth * 0.5) * mS;
        path.reset();
        path.moveTo(x, apex);
        path.lineTo(x - halfW, base);
        path.lineTo(x + halfW, base);
        path.close();
        canvas.drawPath(path, fillPaint);
    }

    /** Резец на живых координатах: полотно шириной w, лезвие на живом D. */
    private void drawLiveTool(Canvas canvas, double r) {
        if (Double.isNaN(liveZ) || Double.isNaN(liveD)) return;
        double rTool = r * 1.45; // полотно над заготовкой
        double zs = liveZ - model.toolWidth / 2.0;
        double ze = liveZ + model.toolWidth / 2.0;
        if (ze < mZl || zs > mZr) return; // вне окна камеры

        float x1 = Math.max(xOf(mZl), xOf(zs));
        float x2 = Math.min(xOf(mZr), xOf(ze));
        if (x2 <= x1) return;
        double d = Math.max(0, Math.min(liveD, model.ballDiameter));
        float yBlade = yOf(d / 2.0);
        float yTop = yOf(rTool);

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

    /** Подписи: Ø, центр, торец/полюс, ось Z. */
    private void drawLabels(Canvas canvas, float w, double r, float mirror) {
        float ts = sp(13);
        textPaint.setTextSize(ts);
        textPaint.setColor(colorDim);

        // Диаметр шара - в углу чертежа
        textPaint.setColor(colorSphere);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(sp(14));
        canvas.drawText(String.format(java.util.Locale.US, "Ø%.1f", model.ballDiameter),
                sp(10), sp(10) + sp(14), textPaint);

        textPaint.setTextSize(ts);
        textPaint.setColor(colorDim);
        // Метки под осью (в полном виде - под зеркальной нижней половиной)
        float yLabels = yOf(-mirror * r) + sp(18);
        textPaint.setTextAlign(Paint.Align.CENTER);
        drawCentered(canvas, "центр (Z=0)", xOf(0), yLabels, w);
        if (cam[1] * r >= r - 1e-6) {
            drawCentered(canvas, "торец", xOf(r), yLabels, w);
        }
        if (mZl <= -r + 1e-6) {
            drawCentered(canvas, "полюс", xOf(-r), yLabels, w);
        }
        // Ось
        textPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("Z", w - sp(6), yOf(0) - sp(8), textPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** Подпись по центру, но не даём ей вылезти за края вида. */
    private void drawCentered(Canvas canvas, String text, float x, float y, float w) {
        float half = textPaint.measureText(text) / 2f;
        x = Math.max(half + sp(4), Math.min(w - half - sp(4), x));
        canvas.drawText(text, x, y, textPaint);
    }

    /** Счётчик по сторонам в углу чертежа. */
    private void drawStatus(Canvas canvas, float w) {
        int faceTotal = 0, faceDone = 0, spinTotal = 0, spinDone = 0;
        List<BallPassCalculator.GrooveInfo> gs = model.grooves;
        for (int i = 0; i < gs.size(); i++) {
            boolean done = completed != null && i < completed.length && completed[i];
            if (gs.get(i).side == BallPassCalculator.SIDE_FACE) {
                faceTotal++;
                if (done) faceDone++;
            } else {
                spinTotal++;
                if (done) spinDone++;
            }
        }
        int activeSide = (currentIndex >= 0 && currentIndex < gs.size())
                ? gs.get(currentIndex).side : -1;

        textPaint.setTextSize(sp(13));
        textPaint.setTextAlign(Paint.Align.RIGHT);
        float ts = sp(13);
        textPaint.setColor(faceDone >= faceTotal && faceTotal > 0 ? colorDone
                : activeSide == BallPassCalculator.SIDE_FACE ? colorBright : colorDim);
        canvas.drawText(String.format(java.util.Locale.US, "к торцу %d/%d", faceDone, faceTotal),
                w - sp(10), sp(10) + ts, textPaint);
        textPaint.setColor(spinDone >= spinTotal && spinTotal > 0 ? colorDone
                : activeSide == BallPassCalculator.SIDE_SPINDLE ? colorBright : colorDim);
        canvas.drawText(String.format(java.util.Locale.US, "к шпинделю %d/%d", spinDone, spinTotal),
                w - sp(10), sp(10) + 2 * ts + sp(4), textPaint);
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
