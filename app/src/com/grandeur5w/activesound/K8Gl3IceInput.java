package com.grandeur5w.activesound;

import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Read-only Kia K8 Gasoline / LPi (GL3 8-speed AT) Gen3 CAN-FD input adapter.
 * Uses real engine RPM (EMS_01_10ms_3, fnFD 0x0049) directly for sound synthesis
 * and infers 8-speed engaged gear (1..8) from real RPM and speed.
 */
final class K8Gl3IceInput extends VehicleInputSource {
    static final Factory FACTORY = new Factory("hscan-v039-k8-ice", VehiclePlatforms.Powertrain.ICE,
            "measured", "modeled") {
        @Override VehicleInputSource create(VehicleReader reader, VehiclePlatforms.Platform platform) {
            return new K8Gl3IceInput(reader);
        }
    };

    // Gen3 CAN-FD General ICE micomFunctionFD codes (CanGEN3GeneralMessage / CanGEN3Csm)
    static final int FN_CLU_01_1 = 0x0029; // speed (10-bit * 0.5 km/h)
    static final int FN_EMS_01_3 = 0x0049; // real engine RPM (16-bit * 0.25)
    static final int FN_EMS_02_2 = 0x004c; // 10-bit accelerator pedal (* 0.09784 %)
    static final int FN_ESC_01_3 = 0x0070; // 12-bit brake pressure (* 0.1 bar)
    static final int FN_TCU_01_1 = 0x00b3; // gear selector (p[4] & 0x0f)
    static final double K8_BCM_SPEED_DIVISOR = 2.0;

    private static final String BCM_SERVICE = "com.hkmc.micom.bcm";
    private static final String BCM_DESCRIPTOR = "com.hkmc.bcm.IBCMService";
    private static final String HSCAN_SERVICE = "tm_hscan_service";
    private static final String HSCAN_DESCRIPTOR = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
    private static final AtomicBoolean AUX_LEASE = new AtomicBoolean();

    private final VehicleReader reader;
    private final SoundLog log;
    private final AtomicBoolean active;
    private final SignalState signals;
    private final LiveModel motion;
    private final K8GasolineGearModel gearModel = new K8GasolineGearModel();
    private final Object stateLock = new Object();

    private double latestSpeedKph = Double.NaN;
    private long latestSpeedAt = -1L;
    private double latestRealRpm = Double.NaN;
    private long latestRpmAt = -1L;
    private double latestPedalPct = Double.NaN;
    private long latestPedalAt = -1L;
    private int latestSelector = -1;
    private int latestGear = 0;

    private volatile SocketCapture socket;
    private volatile Thread auxWorker;
    private volatile long canBatches, speedPolls, speedSuccess;
    private volatile String auxStatus = "차속·기어 대기";

    K8Gl3IceInput(VehicleReader reader) {
        this.reader = reader;
        this.active = reader.active;
        this.signals = reader.signals;
        this.motion = reader.motion;
        this.log = reader.log;
    }

    private static void inputPriority() {
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY); }
        catch (RuntimeException denied) { }
    }

    @Override void close() {
        Thread aux = auxWorker;
        if (aux != null) aux.interrupt();
        SocketCapture capture = socket;
        if (capture != null) capture.close("sound_session_stopped");
    }

    /** Pure Gen3 CAN-FD ICE batch handler (host-JVM unit testable without Android Binder/socket). */
    void onCanFdBatch(int sender, int receiver, int type, int function, boolean fd,
                      boolean complete, int count, byte[] bytes, int offset, long at) {
        if (!active.get() || sender != 0x0b || receiver != 0x8e || type != 1
                || function != 0x8bc7 || !fd || !complete) return;

        motion.stream(at);
        canBatches++;
        int p = offset + 3;
        boolean updatedDrive = false;
        synchronized (stateLock) {
            for (int n = 0; n < count; n++) {
                int fn = ((bytes[p] & 255) << 8) | (bytes[p + 1] & 255);
                p += 2;
                int length = bytes[p++] & 255;
                if (length == 8) {
                    if (fn == FN_CLU_01_1) {
                        int rawSpeed = ((bytes[p + 7] & 0x03) << 8) | (bytes[p + 6] & 255);
                        if (rawSpeed != 0x3ff) {
                            latestSpeedKph = rawSpeed * 0.5d;
                            latestSpeedAt = at;
                            motion.speedKph(latestSpeedKph, at);
                            updatedDrive = true;
                        }
                    } else if (fn == FN_EMS_01_3) {
                        int rawRpm = ((bytes[p + 7] & 255) << 8) | (bytes[p + 6] & 255);
                        if (rawRpm != 0xffff) {
                            double r = rawRpm * 0.25d;
                            if (r >= 0.0 && r <= 8000.0) {
                                latestRealRpm = r;
                                latestRpmAt = at;
                                updatedDrive = true;
                            }
                        }
                    } else if (fn == FN_EMS_02_2) {
                        int rawPedal = ((bytes[p + 4] & 0x03) << 8) | (bytes[p + 3] & 255);
                        if (rawPedal != 0x3ff) {
                            latestPedalPct = Math.min(100.0d, rawPedal * 0.09784d);
                            latestPedalAt = at;
                            updatedDrive = true;
                        }
                    } else if (fn == FN_ESC_01_3) {
                        int rawBrake = ((bytes[p + 1] & 0x0f) << 8) | (bytes[p] & 255);
                        if (rawBrake != 0xfff) {
                            motion.brakeBar(rawBrake * 0.1d, at);
                        }
                    } else if (fn == FN_TCU_01_1) {
                        int sel = bytes[p + 4] & 0x0f;
                        latestSelector = sel;
                        motion.selector(sel, at);
                        updatedDrive = true;
                    }
                }
                p += length;
            }
            if (updatedDrive) {
                publishIceDriveLocked(at);
            }
        }
    }

    private void publishIceDriveLocked(long at) {
        boolean rpmFresh = latestRpmAt >= 0L && at >= latestRpmAt && at - latestRpmAt <= SignalState.MAX_AGE_NS;
        boolean pedalFresh = latestPedalAt >= 0L && at >= latestPedalAt && at - latestPedalAt <= SignalState.MAX_AGE_NS;
        boolean speedFresh = latestSpeedAt >= 0L && at >= latestSpeedAt && at - latestSpeedAt <= SignalState.MAX_AGE_NS;
        double spd = speedFresh && !Double.isNaN(latestSpeedKph) ? latestSpeedKph : Double.NaN;
        double rpmVal = rpmFresh && !Double.isNaN(latestRealRpm) ? latestRealRpm : Double.NaN;

        if (!Double.isNaN(rpmVal)) {
            motion.rpm(Double.valueOf(rpmVal), latestRpmAt);
            int gear = gearModel.update(spd, rpmVal, latestSelector, at);
            latestGear = gear;
            if (gear >= 1 && gear <= K8Gl3IceV039.FORWARD_GEARS) {
                motion.modeledGear(gear, at);
            }
            if (pedalFresh && !Double.isNaN(latestPedalPct)) {
                signals.observeDrive(rpmVal, latestRpmAt, latestPedalPct, latestPedalAt, at);
            }
        }
    }

    @Override void read() throws Exception {
        inputPriority();
        HscanFrameDecoder decoder = HscanFrameDecoder.forCanFdBatches(new HscanFrameDecoder.BatchSink() {
            public void onBatch(int sender, int receiver, int type, int function, boolean fd,
                                boolean complete, int count, byte[] bytes, int offset, long at) {
                onCanFdBatch(sender, receiver, type, function, fd, complete, count, bytes, offset, at);
            }
        });
        try {
            if (!active.get()) return;
            SocketCapture capture = SocketCapture.borrowed(active);
            socket = capture;
            if (!capture.start()) throw new IllegalStateException("K8 ICE HSCAN input socket unavailable");
            startAuxReader();
            reader.status = "K8 가솔린 CAN-FD 수신 대기";

            while (active.get() && !capture.stopped()) {
                SocketCapture.Chunk chunk;
                int drained = 0;
                while (active.get() && drained++ < SocketCapture.QUEUE_CAPACITY && (chunk = capture.poll()) != null) {
                    try {
                        if (!decoder.feed(chunk.bytes, 0, chunk.length, chunk.arrivalNs)) {
                            throw new IllegalStateException("K8 ICE CAN-FD parse overflow");
                        }
                    } finally {
                        capture.release(chunk);
                    }
                }
                boolean ready = signals.audioReady(SignalClock.INSTANCE);
                reader.status = ready ? "K8 가솔린 · 실측 RPM 8단 연동" : "K8 가솔린 신호 대기";
                Thread.sleep(5);
            }
        } finally {
            active.set(false);
            signals.close();
            motion.stop();
            gearModel.reset();
            Thread aw = auxWorker;
            if (aw != null) {
                aw.interrupt();
                try { aw.join(250); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            SocketCapture s = socket;
            if (s != null) {
                s.close("reader_end");
                s.awaitClosed();
                s.discardPending();
                if (log != null) log.event("socket_end", s.stats());
            }
            decoder.gap();
        }
    }

    private void startAuxReader() {
        if (!active.get() || !AUX_LEASE.compareAndSet(false, true)) return;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    Method getService = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
                    IBinder bcm = lookupBinder(getService, BCM_SERVICE, BCM_DESCRIPTOR);
                    IBinder hscan = lookupBinder(getService, HSCAN_SERVICE, HSCAN_DESCRIPTOR);
                    long lastGearCheck = -1L;
                    while (active.get()) {
                        long began = SystemClock.elapsedRealtimeNanos();
                        if (bcm != null && bcm.isBinderAlive()) {
                            speedPolls++;
                            try {
                                float rawKmh = readFloat(bcm, BCM_DESCRIPTOR, 47);
                                long end = SystemClock.elapsedRealtimeNanos();
                                if (active.get() && !Float.isNaN(rawKmh) && !Float.isInfinite(rawKmh) && rawKmh >= 0) {
                                    double kph = rawKmh / K8_BCM_SPEED_DIVISOR;
                                    synchronized (stateLock) {
                                        if (latestSpeedAt < 0 || end - latestSpeedAt > 120_000_000L) {
                                            latestSpeedKph = kph;
                                            latestSpeedAt = end;
                                            motion.speedKph(kph, end);
                                        }
                                    }
                                    speedSuccess++;
                                    auxStatus = "차속·기어 수신";
                                }
                            } catch (Exception ignored) { }
                        }
                        if (lastGearCheck < 0 || began - lastGearCheck >= 250_000_000L) {
                            lastGearCheck = began;
                            if (hscan != null && hscan.isBinderAlive()) {
                                int gp = readInt(hscan, HSCAN_DESCRIPTOR, 120, -1);
                                if (gp >= 0) {
                                    synchronized (stateLock) {
                                        if (latestSelector < 0) {
                                            latestSelector = gp;
                                            motion.selector(gp, SystemClock.elapsedRealtimeNanos());
                                        }
                                    }
                                }
                            }
                        }
                        long waitMs = 50 - (SystemClock.elapsedRealtimeNanos() - began) / 1000000L;
                        if (waitMs > 0) Thread.sleep(waitMs);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    auxStatus = "보조 수신 대기 · " + e.getClass().getSimpleName();
                } finally {
                    AUX_LEASE.set(false);
                }
            }
        }, "k8-ice-aux-reader");
        auxWorker = t;
        t.setDaemon(true);
        try { t.start(); } catch (RuntimeException failure) { AUX_LEASE.set(false); }
    }

    private static IBinder lookupBinder(Method getService, String name, String descriptor) {
        try {
            Object obj = getService.invoke(null, name);
            if (!(obj instanceof IBinder)) return null;
            IBinder b = (IBinder) obj;
            return descriptor.equals(b.getInterfaceDescriptor()) ? b : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static float readFloat(IBinder binder, String desc, int code) throws Exception {
        Parcel req = Parcel.obtain(), rep = Parcel.obtain();
        try {
            req.writeInterfaceToken(desc);
            if (!binder.transact(code, req, rep, 0)) return Float.NaN;
            rep.readException();
            return rep.dataAvail() == 4 ? rep.readFloat() : Float.NaN;
        } finally { req.recycle(); rep.recycle(); }
    }

    private static int readInt(IBinder binder, String desc, int code, int fallback) {
        Parcel req = Parcel.obtain(), rep = Parcel.obtain();
        try {
            req.writeInterfaceToken(desc);
            if (!binder.transact(code, req, rep, 0)) return fallback;
            rep.readException();
            return rep.dataAvail() == 4 ? rep.readInt() : fallback;
        } catch (Exception ignored) {
            return fallback;
        } finally { req.recycle(); rep.recycle(); }
    }

    @Override JSONObject diagnostics(SignalState.Snapshot values) {
        JSONObject data = new JSONObject();
        try {
            data.put("sound_rpm_source", "k8_ice_measured_rpm");
            data.put("can_fd_batches", canBatches);
            data.put("real_engine_rpm", finiteOrNull(latestRealRpm));
            data.put("inferred_8at_gear", latestGear);
            data.put("pedal_percent", finiteOrNull(values.pedal));
            data.put("inputs_valid", values.inputsValid);
            data.put("ready", values.ready);
            data.put("speed_polls", speedPolls);
            data.put("speed_successful_polls", speedSuccess);
            data.put("aux_status", auxStatus);
        } catch (Exception ignored) { }
        return data;
    }

    private static Object finiteOrNull(double value) {
        return Double.isNaN(value) || Double.isInfinite(value) ? JSONObject.NULL : Double.valueOf(value);
    }
}
