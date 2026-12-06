package com.grandeur5w.activesound;

/**
 * Pure Kia K8 1.6T Hybrid (A6MF2H-2 6-speed AT) virtual RPM & gear model for N Active Sound Studio.
 * Matches K8 N Performance Dash identically so exhaust sound and dashboard stay 100% synchronized.
 */
public final class K8VirtualRpmModel {
    public static final double[] GEAR_RATIOS = {4.639, 2.826, 1.841, 1.386, 1.000, 0.772};
    public static final double FINAL_DRIVE = 3.648;
    public static final double REVERSE_RATIO = 3.385;
    public static final double TIRE_CIRCUMFERENCE_M = 2.130;
    public static final double IDLE_RPM = 780.0;
    public static final double MAX_RPM = 6500.0;
    private static final long MIN_UPSHIFT_DWELL_NS = 320_000_000L;
    private static final long MIN_DOWNSHIFT_DWELL_NS = 280_000_000L;

    public static final class Result {
        public final double virtualRpm;
        public final int gear;
        public final boolean evActive;

        Result(double virtualRpm, int gear, boolean evActive) {
            this.virtualRpm = virtualRpm;
            this.gear = gear;
            this.evActive = evActive;
        }
    }

    private int estimatedGear = 0;
    private long lastShiftNs = -1L;
    private double smoothedVirtualRpm = Double.NaN;
    private long lastUpdateNs = -1L;

    public static double rpmForSpeedAndGear(double speedKmh, int gear) {
        if (Double.isNaN(speedKmh) || Double.isInfinite(speedKmh) || speedKmh <= 0.0) return IDLE_RPM;
        if (gear < 1 || gear > GEAR_RATIOS.length) return IDLE_RPM;
        double wheelRpm = (speedKmh / 3.6) / TIRE_CIRCUMFERENCE_M * 60.0;
        return wheelRpm * GEAR_RATIOS[gear - 1] * FINAL_DRIVE;
    }

    public static double rpmForReverse(double speedKmh) {
        if (Double.isNaN(speedKmh) || Double.isInfinite(speedKmh) || speedKmh <= 0.0) return IDLE_RPM;
        double wheelRpm = (speedKmh / 3.6) / TIRE_CIRCUMFERENCE_M * 60.0;
        return Math.min(3200.0, Math.max(IDLE_RPM, wheelRpm * REVERSE_RATIO * FINAL_DRIVE));
    }

    public synchronized void reset() {
        estimatedGear = 0;
        lastShiftNs = -1L;
        smoothedVirtualRpm = Double.NaN;
        lastUpdateNs = -1L;
    }

    public synchronized Result update(double speedKmh, double realRpm, double pedalPct,
                                      int selector, boolean sportMode, long nowNs) {
        double speed = (!Double.isNaN(speedKmh) && !Double.isInfinite(speedKmh) && speedKmh >= 0.0) ? speedKmh : 0.0;
        double pedal = (!Double.isNaN(pedalPct) && !Double.isInfinite(pedalPct)) ? clamp(pedalPct, 0.0, 100.0) : 0.0;
        double t = pedal / 100.0;

        boolean forward = selector == 5 || selector == 12 || (selector < 0 && speed >= 0.5);
        boolean reverse = selector == 7;
        boolean parkOrNeutral = selector == 0 || selector == 6;

        int gear = 0;
        double targetRpm = IDLE_RPM;

        if (forward) {
            gear = selectGear(speed, t, sportMode, nowNs);
            double locked = rpmForSpeedAndGear(speed, gear);
            if (gear == 1 && speed < 20.0) {
                double slipFloor = IDLE_RPM + t * 1450.0;
                double blend = clamp(speed / 20.0, 0.0, 1.0);
                targetRpm = Math.max(locked, slipFloor * (1.0 - blend) + locked * blend);
            } else {
                targetRpm = Math.max(IDLE_RPM, locked);
            }
            targetRpm = clamp(targetRpm, IDLE_RPM, MAX_RPM);
        } else if (reverse) {
            estimatedGear = 0;
            double revRpm = rpmForReverse(speed);
            if (speed < 10.0) {
                double slipFloor = IDLE_RPM + t * 900.0;
                double blend = clamp(speed / 10.0, 0.0, 1.0);
                targetRpm = Math.max(revRpm, slipFloor * (1.0 - blend) + revRpm * blend);
            } else {
                targetRpm = revRpm;
            }
            targetRpm = clamp(targetRpm, IDLE_RPM, 3200.0);
        } else if (parkOrNeutral) {
            estimatedGear = 0;
            if (!Double.isNaN(realRpm) && realRpm >= 450.0) {
                targetRpm = clamp(realRpm, IDLE_RPM, MAX_RPM);
            } else {
                targetRpm = clamp(IDLE_RPM + t * 2800.0, IDLE_RPM, 4500.0);
            }
        } else {
            estimatedGear = 0;
            targetRpm = clamp(IDLE_RPM + t * 1800.0, IDLE_RPM, 4000.0);
        }

        if (Double.isNaN(smoothedVirtualRpm) || lastUpdateNs < 0L || nowNs < lastUpdateNs) {
            smoothedVirtualRpm = targetRpm;
        } else {
            double dtSec = clamp((nowNs - lastUpdateNs) / 1_000_000_000.0, 0.005, 0.25);
            double tau = targetRpm >= smoothedVirtualRpm ? 0.055 : 0.115;
            double alpha = 1.0 - Math.exp(-dtSec / tau);
            smoothedVirtualRpm = clamp(smoothedVirtualRpm + (targetRpm - smoothedVirtualRpm) * alpha, IDLE_RPM, MAX_RPM);
        }
        lastUpdateNs = nowNs;

        boolean evActive = !Double.isNaN(realRpm) && realRpm <= 50.0 && (speed >= 0.5 || selector == 5 || selector == 7 || selector == 12);
        return new Result(smoothedVirtualRpm, gear, evActive);
    }

    private int selectGear(double speedKmh, double throttle, boolean sportMode, long nowNs) {
        if (speedKmh < 3.0) {
            if (estimatedGear != 1) {
                estimatedGear = 1;
                lastShiftNs = nowNs;
            }
            return 1;
        }
        if (estimatedGear < 1 || estimatedGear > 6) {
            estimatedGear = initialGearForSpeed(speedKmh, sportMode);
            lastShiftNs = nowNs;
            return estimatedGear;
        }
        double upshiftRpm = sportMode ? (3150.0 + throttle * 3050.0) : (2350.0 + throttle * 3550.0);
        double downshiftRpm = sportMode ? (1650.0 + throttle * 2250.0) : (1250.0 + throttle * 1950.0);
        long dwellNs = (lastShiftNs >= 0L && nowNs >= lastShiftNs) ? (nowNs - lastShiftNs) : Long.MAX_VALUE;

        double curRpm = rpmForSpeedAndGear(speedKmh, estimatedGear);
        if (estimatedGear < 6 && curRpm >= upshiftRpm
                && (dwellNs >= MIN_UPSHIFT_DWELL_NS || curRpm >= 6250.0)) {
            int next = estimatedGear;
            while (next < 6 && rpmForSpeedAndGear(speedKmh, next) >= upshiftRpm) {
                next++;
                if (curRpm < 6250.0) break;
            }
            estimatedGear = next;
            lastShiftNs = nowNs;
        } else if (estimatedGear > 1 && curRpm <= downshiftRpm
                && (dwellNs >= MIN_DOWNSHIFT_DWELL_NS || throttle >= 0.75)) {
            int next = estimatedGear;
            while (next > 1 && rpmForSpeedAndGear(speedKmh, next) <= downshiftRpm
                    && rpmForSpeedAndGear(speedKmh, next - 1) <= 6100.0) {
                next--;
                if (throttle < 0.75) break;
            }
            if (next != estimatedGear) {
                estimatedGear = next;
                lastShiftNs = nowNs;
            }
        }
        return estimatedGear;
    }

    private static int initialGearForSpeed(double speedKmh, boolean sportMode) {
        double targetMinRpm = sportMode ? 2300.0 : 1750.0;
        for (int g = 6; g >= 1; g--) {
            if (rpmForSpeedAndGear(speedKmh, g) >= targetMinRpm) return g;
        }
        return 1;
    }

    private static double clamp(double value, double lo, double hi) {
        return value < lo ? lo : (value > hi ? hi : value);
    }
}
