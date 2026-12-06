package com.grandeur5w.activesound;

import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Read-only Kia K8 1.6T Hybrid Gen3 CAN-FD input adapter.
 * Computes continuous 6-speed virtual RPM from speed + 6-speed gear ratio + 10-bit pedal
 * so engine & exhaust sound responds smoothly even during EV mode.
 */
final class K8Gl3HevInput extends VehicleInputSource {
    static final Factory FACTORY = new Factory("hscan-v039-k8-hev", VehiclePlatforms.Powertrain.HEV,
            "mixed", "modeled") {
        @Override VehicleInputSource create(VehicleReader reader, VehiclePlatforms.Platform platform) {
            return new K8Gl3HevInput(reader);
        }
    };

    static final int FN_CLU_01_1 = 0x0044;  // speed (10-bit * 0.5 km/h)
    static final int FN_EMS_07_2 = 0x0063;  // real engine RPM (16-bit * 0.25) + 10-bit pedal
    static final int FN_ESC_01_3 = 0x007d;  // brake pressure bar (10-bit * 0.1 bar)
    static final int FN_HTCU_04_1 = 0x00c4; // gear selector ((p[5] >>> 4) & 0xF)
    static final double K8_BCM_SPEED_DIVISOR = 2.0;

    private static final String BCM_SERVICE = "com.hkmc.micom.bcm";
    private static final String BCM_DESCRIPTOR = "com.hkmc.bcm.IBCMService";
    private static final String SYSTEM_SERVICE = "com.hkmc.micom.system";
    private static final String SYSTEM_DESCRIPTOR = "com.hkmc.micom.ISystemService";
    private static final String HSCAN_SERVICE = "tm_hscan_service";
    private static final String HSCAN_DESCRIPTOR = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
    private static final AtomicBoolean AUX_LEASE = new AtomicBoolean();

    private final VehicleReader reader;
    private final SoundLog log;
    private final AtomicBoolean active;
    private final SignalState signals;
    private final LiveModel motion;
    private final K8VirtualRpmModel virtualModel = new K8VirtualRpmModel();
    private final Object stateLock = new Object();

    private double latestSpeedKph = Double.NaN;
    private long latestSpeedAt = -1L;
    private double latestRealRpm = Double.NaN;
    private double latestPedalPct = Double.NaN;
    private long latestPedalAt = -1L;
    private int latestSelector = -1;
    private boolean latestSportMode = false;
    private boolean latestEvActive = false;
    private double latestVirtualRpm = Double.NaN;
    private int latestGear = 0;

    private volatile SocketCapture socket;
    private volatile Thread auxWorker;
    private volatile long canBatches, speedPolls, speedSuccess;
    private volatile String auxStatus = "차속·모드 대기";

    K8Gl3HevInput(VehicleReader reader) {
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

    /** Pure CAN-FD batch handler (also unit-testable on host JVM without Android Binder/socket). */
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
                    } else if (fn == FN_EMS_07_2) {
                        int rawRpm = ((bytes[p + 3] & 0x0f) << 12) | ((bytes[p + 2] & 255) << 4) | ((bytes[p + 1] & 255) >>> 4);
                        if (rawRpm != 0xffff) {
                            double r = rawRpm * 0.25d;
                            if (r >= 0.0 && r <= 8000.0) latestRealRpm = r;
                        }
                        int rawPedal = ((bytes[p + 6] & 0x01) << 9) | ((bytes[p + 5] & 255) << 1) | ((bytes[p + 4] & 255) >>> 7);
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
                    } else if (fn == FN_HTCU_04_1) {
                        int sel = (bytes[p + 5] >>> 4) & 0x0f;
                        latestSelector = sel;
                        motion.selector(sel, at);
                        updatedDrive = true;
                    }
                }
                p += length;
            }
            if (updatedDrive) {
                publishVirtualDriveLocked(at);
            }
        }
    }

    private void publishVirtualDriveLocked(long at) {
        if (latestPedalAt < 0L || Double.isNaN(latestPedalPct)) return;
        boolean speedFresh = latestSpeedAt >= 0L && at >= latestSpeedAt && at - latestSpeedAt <= SignalState.MAX_AGE_NS;
        double spd = speedFresh && !Double.isNaN(latestSpeedKph) ? latestSpeedKph : 0.0;
        K8VirtualRpmModel.Result res = virtualModel.update(spd, latestRealRpm, latestPedalPct,
                latestSelector, latestSportMode, at);
        latestVirtualRpm = res.virtualRpm;
        latestGear = res.gear;
        latestEvActive = res.evActive;

        long rpmTime = speedFresh ? Math.min(latestSpeedAt, at) : at;
        signals.observeDrive(res.virtualRpm, rpmTime, latestPedalPct, latestPedalAt, at);
        motion.rpm(Double.valueOf(res.virtualRpm), at);
        if (res.gear >= 1 && res.gear <= K8Gl3HevV039.FORWARD_GEARS) {
            motion.modeledGear(res.gear, at);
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
            if (!capture.start()) throw new IllegalStateException("K8 HSCAN input socket unavailable");
            startAuxReader();
            reader.status = "K8 HEV CAN-FD 수신 대기";

            while (active.get() && !capture.stopped()) {
                SocketCapture.Chunk chunk;
                int drained = 0;
                while (active.get() && drained++ < SocketCapture.QUEUE_CAPACITY && (chunk = capture.poll()) != null) {
                    try {
                        if (!decoder.feed(chunk.bytes, 0, chunk.length, chunk.arrivalNs)) {
                            throw new IllegalStateException("K8 CAN-FD parse overflow");
                        }
                    } finally {
                        capture.release(chunk);
                    }
                }
                boolean ready = signals.audioReady(SignalClock.INSTANCE);
                reader.status = ready
                        ? (latestEvActive ? "K8 HEV · EV 가상 6단 연동" : "K8 HEV · 6단 가상 RPM 연동")
                        : "K8 HEV 신호 대기";
                Thread.sleep(5);
            }
        } finally {
            active.set(false);
            signals.close();
            motion.stop();
            virtualModel.reset();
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
                    IBinder sys = lookupBinder(getService, SYSTEM_SERVICE, SYSTEM_DESCRIPTOR);
                    IBinder hscan = lookupBinder(getService, HSCAN_SERVICE, HSCAN_DESCRIPTOR);
                    int gen = sys == null ? 1 : readSystemInt(sys, 34, 1);
                    long lastModeCheck = -1L;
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
                                        // Use BCM speed when CAN CLU_01 speed is older than 120ms.
                                        if (latestSpeedAt < 0 || end - latestSpeedAt > 120_000_000L) {
                                            latestSpeedKph = kph;
                                            latestSpeedAt = end;
                                            motion.speedKph(kph, end);
                                        }
                                    }
                                    speedSuccess++;
                                    auxStatus = "차속·모드 수신";
                                }
                            } catch (Exception ignored) { }
                        }
                        if (lastModeCheck < 0 || began - lastModeCheck >= 250_000_000L) {
                            lastModeCheck = began;
                            if (sys != null && sys.isBinderAlive()) {
                                Boolean sport = readK8SportMode(sys, gen);
                                if (sport != null) {
                                    synchronized (stateLock) { latestSportMode = sport.booleanValue(); }
                                }
                            }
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
        }, "k8-hev-aux-reader");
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

    private static int readSystemInt(IBinder sys, int code, int fallback) {
        return readInt(sys, SYSTEM_DESCRIPTOR, code, fallback);
    }

    /** Read-only ISystemService.getIndividualDriveMode() (tx 49) to detect SPORT or My Drive Engine=SPORT. */
    private static Boolean readK8SportMode(IBinder sys, int generation) {
        Parcel req = Parcel.obtain(), rep = Parcel.obtain();
        try {
            req.writeInterfaceToken(SYSTEM_DESCRIPTOR);
            if (!sys.transact(49, req, rep, 0)) return null;
            rep.readException();
            if (rep.readInt() == 0) return null;
            rep.readInt(); // asd
            rep.readInt(); // isAsd
            int valid = rep.readInt() & 255;
            int current = rep.readInt() & 255;
            rep.readInt(); // type
            byte[] on = rep.createByteArray();
            byte[] fb = rep.createByteArray();
            if (valid == 0 || on == null || fb == null || fb.length < 3) return null;
            if (generation > 0) {
                if (current == 3 || current == 4) return Boolean.TRUE;
                if (current == 6) return Boolean.valueOf((fb[0] & 255) == 5);
                return Boolean.FALSE;
            }
            return Boolean.valueOf(current == 1 || current == 3);
        } catch (Exception ignored) {
            return null;
        } finally {
            req.recycle();
            rep.recycle();
        }
    }

    @Override JSONObject diagnostics(SignalState.Snapshot values) {
        JSONObject data = new JSONObject();
        try {
            data.put("sound_rpm_source", "k8_6speed_virtual_rpm");
            data.put("can_fd_batches", canBatches);
            data.put("virtual_rpm", finiteOrNull(latestVirtualRpm));
            data.put("real_engine_rpm", finiteOrNull(latestRealRpm));
            data.put("ev_active", latestEvActive);
            data.put("sport_shift_map", latestSportMode);
            data.put("modeled_gear", latestGear);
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
