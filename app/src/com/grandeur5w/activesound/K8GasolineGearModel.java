package com.grandeur5w.activesound;

/**
 * Pure Kia K8 Gasoline/LPi (A8LF1 / A8MF1 8-speed AT) real-RPM gear estimator.
 * Infers engaged forward gear 1..8 from real engine RPM and vehicle speed so
 * N Active Sound Studio produces accurate 8-speed shift effects alongside real RPM.
 */
final class K8GasolineGearModel {
    static final double[] GEAR_RATIOS = {4.808, 2.901, 1.864, 1.424, 1.219, 1.000, 0.799, 0.648};
    static final double FINAL_DRIVE = 3.578; // Geometric mean of 3.510 (3.5 FWD) and 3.648 (2.5 / 3.5 AWD)
    static final double TIRE_CIRCUMFERENCE_M = 2.130;
    private static final double MIN_MATCH_SPEED_KMH = 6.0;
    private static final double MIN_MATCH_RPM = 500.0;
    private static final double MAX_LOG_ERROR = 0.28;
    private static final double HOLD_LOG_ERROR = 0.095;
    private static final double SWITCH_MARGIN = 0.045;
    private static final long MIN_SHIFT_DWELL_NS = 180_000_000L;

    private int estimatedGear = 0;
    private long lastShiftNs = -1L;

    static double expectedTotalRatio(int gear) {
        if (gear < 1 || gear > GEAR_RATIOS.length) return Double.NaN;
        return GEAR_RATIOS[gear - 1] * FINAL_DRIVE;
    }

    static double expectedRpmForSpeedAndGear(double speedKmh, int gear) {
        if (Double.isNaN(speedKmh) || Double.isInfinite(speedKmh) || speedKmh <= 0.0) return 0.0;
        if (gear < 1 || gear > GEAR_RATIOS.length) return 0.0;
        double wheelRpm = (speedKmh / 3.6) / TIRE_CIRCUMFERENCE_M * 60.0;
        return wheelRpm * expectedTotalRatio(gear);
    }

    synchronized void reset() {
        estimatedGear = 0;
        lastShiftNs = -1L;
    }

    synchronized int update(double speedKmh, double realRpm, int selector, long nowNs) {
        boolean hasSpeed = !Double.isNaN(speedKmh) && !Double.isInfinite(speedKmh) && speedKmh >= 0.0;
        boolean hasRpm = !Double.isNaN(realRpm) && !Double.isInfinite(realRpm) && realRpm >= 0.0;
        boolean forward = selector == 5 || selector == 12 || (selector < 0 && hasSpeed && speedKmh >= 0.5);
        if (!forward) {
            estimatedGear = 0;
            lastShiftNs = -1L;
            return 0;
        }
        if (!hasSpeed) return estimatedGear;
        if (speedKmh < MIN_MATCH_SPEED_KMH) {
            if (estimatedGear != 1) { estimatedGear = 1; lastShiftNs = nowNs; }
            return 1;
        }
        if (!hasRpm || realRpm < MIN_MATCH_RPM) {
            return estimatedGear >= 1 && estimatedGear <= 8 ? estimatedGear : 1;
        }
        double wheelRpm = (speedKmh / 3.6) / TIRE_CIRCUMFERENCE_M * 60.0;
        if (wheelRpm <= 1.0) {
            estimatedGear = 1;
            return 1;
        }
        double observedRatio = realRpm / wheelRpm;
        if (speedKmh < 25.0 && observedRatio > expectedTotalRatio(1)) {
            if (estimatedGear != 1) { estimatedGear = 1; lastShiftNs = nowNs; }
            return 1;
        }
        double logObs = Math.log(observedRatio);
        int candidate = 0;
        double candidateErr = Double.POSITIVE_INFINITY;
        for (int g = 1; g <= GEAR_RATIOS.length; g++) {
            double err = Math.abs(logObs - Math.log(expectedTotalRatio(g)));
            if (err < candidateErr) {
                candidateErr = err;
                candidate = g;
            }
        }
        if (candidate == 0 || candidateErr > MAX_LOG_ERROR) {
            return estimatedGear >= 1 && estimatedGear <= 8 ? estimatedGear : 0;
        }
        if (estimatedGear < 1 || estimatedGear > 8) {
            estimatedGear = candidate;
            lastShiftNs = nowNs;
            return estimatedGear;
        }
        if (candidate != estimatedGear) {
            double currentErr = Math.abs(logObs - Math.log(expectedTotalRatio(estimatedGear)));
            boolean dwelled = lastShiftNs < 0L || nowNs < lastShiftNs || (nowNs - lastShiftNs) >= MIN_SHIFT_DWELL_NS;
            boolean clearlyBetter = candidateErr + SWITCH_MARGIN < currentErr;
            if ((currentErr > HOLD_LOG_ERROR && clearlyBetter) || (dwelled && clearlyBetter)) {
                estimatedGear = candidate;
                lastShiftNs = nowNs;
            }
        }
        return estimatedGear;
    }
}
