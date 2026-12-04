package com.dro.lathe;

import java.util.ArrayList;
import java.util.List;

/**
 * Расчёт канавок для точения шара отрезным резцом.
 *
 * Модель: заготовка - цилиндр диаметром шара D, торец на Z = R (вершинка
 * шара), Z = 0 - плоскость центра (экватор). Отрезной резец шириной w
 * режет канавку вдоль оси [z - w/2, z + w/2], врезаясь по диаметру.
 *
 * Дно канавки опускаем до касания со сферой у ближнего к экватору края
 * резца: targetD = 2*sqrt(R^2 - max(0, z - w/2)^2). Тогда резец не
 * врезается в готовый шар ни на одном шаге - сфера всюду остаётся внутри
 * материала, а между канавками остаётся гребешок на ручную чистовую.
 *
 * Канавки идут от экватора к вершинке, N штук равным шагом s = R/N
 * (центр первой на s/2, последней на R - s/2). Канавки у самого экватора,
 * где съём меньше 0.1 мм, отбрасываются как холостые.
 */
public class BallPassCalculator {

    /** Одна канавка отрезного резца. */
    public static class GrooveInfo {
        public final int index;      // номер по порядку (1..)
        public final double zCenter; // центр канавки по Z, мм
        public final double zStart;  // ближний к экватору край, мм
        public final double zEnd;    // дальний край, мм
        public final double targetD; // дно канавки: целевой диаметр, мм
        public final double depth;   // глубина врезания по радиусу, мм

        GrooveInfo(int index, double zCenter, double width, double ballDiameter, double targetD) {
            this.index = index;
            this.zCenter = zCenter;
            this.zStart = zCenter - width / 2.0;
            this.zEnd = zCenter + width / 2.0;
            this.targetD = targetD;
            this.depth = (ballDiameter - targetD) / 2.0;
        }
    }

    public final double ballDiameter;      // D шара, мм
    public final double toolWidth;         // ширина резца, мм
    public final int iterations;           // запрошено итераций
    public final int requestedGrooves;     // запрошено канавок (= iterations)
    public final List<GrooveInfo> grooves; // рабочие канавки (без холостых)
    public final double crestMax;          // макс. остаток на чистовую, мм
    public final double tipStubDiameter;   // несрезанный стержень у вершинки, Ø мм

    private BallPassCalculator(double ballDiameter, double toolWidth, int iterations,
                               List<GrooveInfo> grooves, double crestMax, double tipStubDiameter) {
        this.ballDiameter = ballDiameter;
        this.toolWidth = toolWidth;
        this.iterations = iterations;
        this.requestedGrooves = iterations;
        this.grooves = grooves;
        this.crestMax = crestMax;
        this.tipStubDiameter = tipStubDiameter;
    }

    /**
     * Рассчитать канавки. Валидность входа проверяет вызывающий:
     * 0 < w < D, N от 2 до 99.
     */
    public static BallPassCalculator calculate(double ballDiameter, double toolWidth, int iterations) {
        double r = ballDiameter / 2.0;
        double step = r / iterations;
        List<GrooveInfo> grooves = new ArrayList<>();
        for (int i = 1; i <= iterations; i++) {
            double z = (i - 0.5) * step;                          // центр канавки
            double zNear = Math.max(0.0, z - toolWidth / 2.0);    // край к экватору
            double targetD = 2.0 * Math.sqrt(r * r - zNear * zNear);
            if (ballDiameter - targetD < 0.1) {
                continue; // у экватора съём ~0 - холостая канавка
            }
            grooves.add(new GrooveInfo(grooves.size() + 1, z, toolWidth, ballDiameter, targetD));
        }

        // Остаток на чистовую: насколько фактический ступенчатый профиль
        // выше сферы. Численно, по сечениям от экватора до вершинки.
        // Стержень у вершинки - то, что осталось над плоским дном последней
        // канавки (прямой резец сферу у самого кончика не догоняет).
        double crest = 0.0;
        int samples = 600;
        for (int k = 0; k <= samples; k++) {
            double z = r * k / samples;
            double h = profileRadius(z, grooves, ballDiameter);
            double sphere = Math.sqrt(r * r - z * z);
            crest = Math.max(crest, h - sphere);
        }
        double tipStub = 2.0 * profileRadius(r - 1e-6, grooves, ballDiameter);
        return new BallPassCalculator(ballDiameter, toolWidth, iterations, grooves, crest, tipStub);
    }

    /** Фактический радиус заготовки в сечении z после прорезанных канавок. */
    public double profileRadius(double z) {
        return profileRadius(z, grooves, ballDiameter);
    }

    /** Ключ сохранения прогресса: параметры полностью его определяют. */
    public String progressKey() {
        return "ball_" + String.format(java.util.Locale.US, "%.3f_%.3f_%d",
                ballDiameter, toolWidth, iterations);
    }

    private static double profileRadius(double z, List<GrooveInfo> grooves, double ballDiameter) {
        double h = ballDiameter / 2.0;
        for (GrooveInfo g : grooves) {
            if (z >= g.zStart && z <= g.zEnd) {
                h = Math.min(h, g.targetD / 2.0);
            }
        }
        return h;
    }
}
