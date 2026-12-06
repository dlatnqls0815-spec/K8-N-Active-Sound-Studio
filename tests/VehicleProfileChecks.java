package com.grandeur5w.activesound;

import com.grandeur5w.systemcompat.FrameworkStateVerifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Host-only fixtures exercise the same registry and drive values used by the app. */
final class VehicleProfileChecks {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    // This identity is intentionally independent of the platform definition under test.
    private static Map<String, String> referenceUnit() {
        Map<String, String> facts = new HashMap<>();
        facts.put("ro.build.fingerprint", "hyundai/wp_daudioplus_hyundai_kr/wp_daudioplus_hyundai_kr:4.4.2/KVT49L/eng.vmadmin.20260902.183132:user/dev-keys");
        facts.put("ro.product.name", "wp_daudioplus_igpe21_kr");
        facts.put("ro.build.version.incremental", "eng.vmadmin.20260902.183132");
        facts.put("ro.build.version.release", "4.4.2");
        facts.put("ro.hardware", "tcc897x");
        facts.put("ro.build.product", "IGPE21.KOR.0000.V039.001.260902");
        facts.put("sys.product.partnumber", "96560G8JA0");
        return facts;
    }

    private static SignalState.Clock clock(final long now) {
        return new SignalState.Clock() { public long nowNs() { return now; } };
    }

    private static void referenceProfile() {
        Map<String, String> facts = referenceUnit();
        VehiclePlatforms.Platform car = VehiclePlatforms.resolve(facts, 19);
        check(car != null && car.powertrain == VehiclePlatforms.Powertrain.ICE, "V039 ICE identity");
        check(car.actualForwardGears == 6, "V039 has six measured forward gears");
        check(car.audioAdapter == VehicleAudioOutput.OEM_MIX_V039 && car.audioAdapter.pcmStream == 9,
              "V039 audio output policy");
        check(car.audioAdapter.newRoute(null) instanceof OemMixRoute, "V039 route factory");
        check("measured".equals(car.input.rpmSource) && "measured".equals(car.input.gearSource)
                        && car.modeledForwardGears == 0,
              "V039 uses measured RPM and gears");
        check(car.performanceAdapter == VehiclePerformance.KITKAT_CPU_V1
                        && car.rootVersions.equals(Collections.singleton("1.17.1")),
              "V039 scheduling policy");

        for (String key : facts.keySet()) {
            Map<String, String> other = new HashMap<>(facts);
            other.remove(key);
            check(VehiclePlatforms.resolve(other, 19) == null, "Incomplete V039 identity: " + key);
            other.put(key, facts.get(key) + "-different");
            check(VehiclePlatforms.resolve(other, 19) == null, "Wrong V039 identity: " + key);
        }
        check(VehiclePlatforms.resolve(facts, 20) == null, "Different Android API");
        check(VehiclePlatforms.resolve(Arrays.asList(car, car), facts, 19) == null, "Ambiguous match");
    }

    private static void measuredGearBounds(int gears) {
        LiveModel model = new LiveModel(gears);
        model.stream(1);
        model.selector(LiveModel.Selector.DRIVE, 2);
        model.current(gears, 3);
        AudioMotionState.Reading audio = new AudioMotionState.Reading();
        Integer displayed = model.snapshot(3).currentGear;
        check(displayed != null && displayed == gears, "UI accepts this profile's highest gear");
        check(model.audio.read(audio, 3) && audio.gear == gears, "Audio accepts the same gear");
        model.current(gears + 1, 4);
        check(model.snapshot(4).currentGear == null, "Out-of-range gear is unavailable");
        check(model.audio.read(audio, 4) && audio.gear == 0, "Audio rejects the same gear");

        DriveTransitions changes = new DriveTransitions(gears);
        changes.accept(gears - 1, 1);
        changes.accept(gears, 2);
        changes.accept(gears + 1, 3);
        check(changes.sequence == 1 && changes.previous == null, "No extra shift outside the profile range");
    }

    private static FrameworkStateVerifier.Manifest fixtureManifest() {
        final String pin = "0000000000000000000000000000000000000000000000000000000000000000";
        return new FrameworkStateVerifier.Manifest(
                new FrameworkStateVerifier.Entry[] {
                    new FrameworkStateVerifier.Entry("/system/framework/fixture.jar", pin, 1)
                },
                new FrameworkStateVerifier.Entry("/system/framework/automotive-service.jar", pin, 1),
                new FrameworkStateVerifier.Entry("/system/framework/automotive-service.odex", pin, 1),
                null);
    }

    private static VehicleInputSource.Factory fixtureInput(VehiclePlatforms.Powertrain type) {
        boolean ev = type == VehiclePlatforms.Powertrain.EV;
        String rpmSource = ev ? "modeled" : type == VehiclePlatforms.Powertrain.HEV ? "mixed" : "measured";
        return new VehicleInputSource.Factory("fixture-" + type, type, rpmSource, ev ? "modeled" : "measured") {
            @Override VehicleInputSource create(final VehicleReader reader, VehiclePlatforms.Platform platform) {
                return new VehicleInputSource() {
                    @Override void read() {
                        reader.signals.observeDrive(1800, 10, 24, 11, 12);
                        reader.motion.stream(12);
                        reader.motion.selector(LiveModel.Selector.DRIVE, 12);
                        if ("modeled".equals(gearSource)) reader.motion.modeledGear(6, 12);
                        else reader.motion.current(6, 12);
                    }
                    @Override void close() { }
                };
            }
        };
    }

    private static VehiclePlatforms.Platform fixtureProfile(VehiclePlatforms.Powertrain type,
            Map<String, String> identity, VehicleInputSource.Factory input) {
        boolean ev = type == VehiclePlatforms.Powertrain.EV;
        return new VehiclePlatforms.Platform("test-" + type, "Test " + type, type, 19,
                identity, fixtureManifest(), input, ev ? 0 : 6, ev ? 6 : 0,
                VehicleAudioOutput.OEM_MIX_V039, VehiclePerformance.STANDARD, Collections.<String>emptySet());
    }

    private static void contributions(VehiclePlatforms.Powertrain type) throws Exception {
        Map<String, String> identity = referenceUnit();
        identity.put("ro.build.product", "test-" + type);
        identity.put("sys.product.partnumber", "test-part-" + type);
        VehiclePlatforms.Platform car = fixtureProfile(type, identity, fixtureInput(type));
        check(VehiclePlatforms.resolve(identity, 19) == null, "Fixture excluded from production");
        check(VehiclePlatforms.resolve(Collections.singleton(car), identity, 19) == car,
                "A contributor can register a distinct test-only platform");
        check(car.performanceAdapter == VehiclePerformance.STANDARD && car.rootVersions.isEmpty(),
                "An adapter need not inherit V039 CPU scheduling");
        identity.clear();
        check(!car.properties.isEmpty(), "Profile owns its identification properties");

        VehicleReader reader = new VehicleReader(null, null, car);
        // Invoke only the fixture provider. Opening an Android service requires a real unit.
        VehicleInputSource source = car.input.create(reader, car);
        source.read();
        check(reader.signals.audioReady(clock(12)), "Normalized fresh observations reach audio");
        check(!reader.signals.audioReady(clock(11)), "A future observation cannot activate audio");
        check(!reader.signals.audioReady(clock(11 + SignalState.MAX_AGE_NS)),
                "Audio rejects a stale RPM observation");
        LiveModel.Snapshot data = reader.motion(12);
        boolean ev = type == VehiclePlatforms.Powertrain.EV;
        check(ev ? data.currentGear == null : Integer.valueOf(6).equals(data.currentGear),
                "Measured and modeled gears retain their distinct provenance");
        AudioMotionState.Reading audio = new AudioMotionState.Reading();
        check(data.soundGear == 6 && reader.motion.audio.read(audio, 12) && audio.gear == 6,
                "Modeled and measured sixth gear reach the audio reader");
        if (ev) {
            reader.motion.modeledGear(7, 13);
            check(reader.motion(13).soundGear == 0 && reader.motion.audio.read(audio, 13) && audio.gear == 0,
                    "Modeled gear uses this EV's six-step ceiling even with zero actual gears");
            reader.motion.modeledGear(5, 14);
            reader.motion.selector(LiveModel.Selector.PARK, 15);
            reader.motion.selector(LiveModel.Selector.DRIVE, 16);
            check(reader.motion(16).soundGear == 0, "Re-engaging drive requires a new modeled gear");
        }
        reader.inputGap(17);
        source.read();
        check(!reader.signals.audioReady(clock(18)) && reader.motion(18).soundGear == 0,
                "A delayed sample cannot reopen a closed observation window");
        reader.signals.observeDrive(1800, 20, 24, 20, 20);
        check(reader.signals.audioReady(clock(20)), "Fresh data resumes after a stream gap");
        reader.close();
        reader.signals.observeDrive(1800, 21, 24, 21, 21);
        check(!reader.signals.audioReady(clock(21)), "Late callbacks cannot reactivate a closed reader");
        source.close();
    }

    private static Map<String, String> k8Unit() {
        Map<String, String> facts = new HashMap<>();
        facts.put("ro.build.fingerprint", "kia/wp_daudioplus_kia_kr/wp_daudioplus_kia_kr:4.4.2/KVT49L/eng.vmadmin.20260902.181250:user/dev-keys");
        facts.put("ro.product.name", "wp_daudioplus_gl3hev_kr");
        facts.put("ro.build.version.incremental", "eng.vmadmin.20260902.181250");
        facts.put("ro.build.version.release", "4.4.2");
        facts.put("ro.hardware", "tcc803x");
        facts.put("ro.build.product", "GL3HEV.KOR.0000.V039.001.260902");
        facts.put("sys.product.partnumber", "96560N0000");
        return facts;
    }

    private static byte[] buildK8CanFdFrame(int[][] records) {
        byte[] raw = new byte[264];
        raw[0] = (byte) 0xff; raw[1] = 0x0b; raw[2] = (byte) 0x8e; raw[3] = 0x01;
        raw[4] = (byte) 0x8b; raw[5] = (byte) 0xc7; raw[6] = 0x01; raw[7] = 0x00;
        raw[8] = (byte) 0xc7;
        raw[9] = (byte) (records.length & 255);
        raw[10] = (byte) ((records.length >>> 8) & 255);
        int at = 11;
        for (int[] rec : records) {
            raw[at++] = (byte) ((rec[0] >>> 8) & 255);
            raw[at++] = (byte) (rec[0] & 255);
            raw[at++] = 8;
            for (int i = 0; i < 8; i++) raw[at++] = (byte) (rec[i + 1] & 255);
        }
        raw[263] = (byte) HscanFrameDecoder.xor8(raw, 0, 263);
        return raw;
    }

    private static void k8Gl3HevProfile() {
        Map<String, String> facts = k8Unit();
        VehiclePlatforms.Platform k8 = VehiclePlatforms.resolve(facts, 19);
        check(k8 != null && k8.powertrain == VehiclePlatforms.Powertrain.HEV, "K8 GL3HEV identity");
        check("gl3hev-kor-v039-260902".equals(k8.id), "K8 profile id");
        check(k8.actualForwardGears == 6 && k8.modeledForwardGears == 6, "K8 6-speed forward gears");
        check("mixed".equals(k8.input.rpmSource) && "modeled".equals(k8.input.gearSource), "K8 mixed virtual RPM & modeled 6-speed gear");
        check(k8.audioAdapter == VehicleAudioOutput.OEM_MIX_V039 && k8.audioAdapter.pcmStream == 9, "K8 audio output");
        check(k8.performanceAdapter == VehiclePerformance.STANDARD, "K8 standard performance adapter");
        check(VehiclePlatforms.family(facts, 19, "armeabi-v7a"), "K8 belongs to Gen5W tcc803x family");

        for (String key : facts.keySet()) {
            Map<String, String> bad = new HashMap<>(facts);
            bad.put(key, facts.get(key) + "-wrong");
            check(VehiclePlatforms.resolve(bad, 19) == null, "Wrong K8 identity rejected: " + key);
        }

        // Feed K8 Gen3 CAN-FD frame during EV driving (real RPM = 0, speed = 64 km/h, pedal = 40%, D gear, brake = 12.5 bar)
        VehicleReader reader = new VehicleReader(null, null, k8);
        final K8Gl3HevInput input = (K8Gl3HevInput) k8.input.create(reader, k8);
        HscanFrameDecoder decoder = HscanFrameDecoder.forCanFdBatches(new HscanFrameDecoder.BatchSink() {
            public void onBatch(int sender, int receiver, int type, int function, boolean fd,
                                boolean complete, int count, byte[] bytes, int offset, long at) {
                input.onCanFdBatch(sender, receiver, type, function, fd, complete, count, bytes, offset, at);
            }
        });
        // Speed 64.0 km/h -> raw10 = 128 = 0x80
        int[] clu01 = {K8Gl3HevInput.FN_CLU_01_1, 0, 0, 0, 0, 0, 0, 0x80, 0x00};
        // Real RPM = 0 (EV mode!), pedal = ~40% (raw10 = 409 = 0x199 -> p[6]=0, p[5]=0xCC, p[4]=0x80)
        int[] ems07 = {K8Gl3HevInput.FN_EMS_07_2, 0, 0, 0, 0, 0x80, 0xCC, 0x00, 0};
        // Gear D (5) -> p[5]=0x50
        int[] htcu04 = {K8Gl3HevInput.FN_HTCU_04_1, 0, 0, 0, 0, 0, 0x50, 0, 0};
        // Brake 12.5 bar -> raw10 = 125 = 0x7D
        int[] esc01 = {K8Gl3HevInput.FN_ESC_01_3, 0x7D, 0x00, 0x10, 0, 0, 0, 0, 0};

        byte[] frame = buildK8CanFdFrame(new int[][]{clu01, ems07, htcu04, esc01});
        long ts = 10_000_000_000L;
        check(decoder.feed(frame, 0, frame.length, ts), "K8 CAN-FD frame decoded");
        check(reader.signals.audioReady(clock(ts)), "Audio stays READY during K8 EV driving (virtual 6-speed RPM)");
        SignalState.Snapshot snap = reader.signals.snapshot(ts);
        check(snap.rpm >= 1500.0 && snap.rpm <= 6500.0, "K8 EV virtual RPM active: " + snap.rpm);
        check(snap.pedal >= 39.0 && snap.pedal <= 41.0, "K8 10-bit pedal ~40%: " + snap.pedal);
        LiveModel.Snapshot motion = reader.motion(ts);
        check(motion.speedKph != null && Math.abs(motion.speedKph - 64.0) < 0.01, "K8 speed 64.0 km/h");
        check(motion.soundGear >= 1 && motion.soundGear <= 6, "K8 6-speed soundGear: " + motion.soundGear);
        check(motion.brakeBar != null && Math.abs(motion.brakeBar - 12.5) < 0.05, "K8 brake 12.5 bar");
        check(reader.gearLabel(ts).startsWith("D") && reader.gearLabel(ts).length() == 2, "K8 gear label D1..D6: " + reader.gearLabel(ts));
        reader.close();
    }

    private static Map<String, String> k8IceUnit() {
        Map<String, String> facts = new HashMap<>();
        facts.put("ro.build.fingerprint", "kia/wp_daudioplus_kia_kr/wp_daudioplus_kia_kr:4.4.2/KVT49L/eng.vmadmin.20260902.181250:user/dev-keys");
        facts.put("ro.product.name", "wp_daudioplus_gl3_kr");
        facts.put("ro.build.version.incremental", "eng.vmadmin.20260902.181250");
        facts.put("ro.build.version.release", "4.4.2");
        facts.put("ro.hardware", "tcc803x");
        facts.put("ro.build.product", "GL3.KOR.0000.V039.001.260902");
        facts.put("sys.product.partnumber", "96560N0100");
        return facts;
    }

    private static void k8Gl3IceProfile() {
        Map<String, String> facts = k8IceUnit();
        VehiclePlatforms.Platform ice = VehiclePlatforms.resolve(facts, 19);
        check(ice != null && ice.powertrain == VehiclePlatforms.Powertrain.ICE, "K8 GL3 ICE identity");
        check("gl3-ice-kor-gen5w".equals(ice.id), "K8 ICE profile id");
        check(ice.actualForwardGears == 8 && ice.modeledForwardGears == 8, "K8 ICE 8-speed forward gears");
        check("measured".equals(ice.input.rpmSource) && "modeled".equals(ice.input.gearSource),
                "K8 ICE measured RPM + 8-speed gear estimator");
        check(ice.audioAdapter == VehicleAudioOutput.OEM_MIX_V039 && ice.audioAdapter.pcmStream == 9, "K8 ICE audio output");
        check(ice.performanceAdapter == VehiclePerformance.STANDARD, "K8 ICE standard performance adapter");
        check(VehiclePlatforms.family(facts, 19, "armeabi-v7a"), "K8 ICE belongs to Gen5W tcc803x family");

        // Ensure no ambiguity with HEV or non-K8 cars
        Map<String, String> nonK8 = new HashMap<>(facts);
        nonK8.put("ro.product.name", "wp_daudioplus_dl3_kr");
        check(VehiclePlatforms.resolve(nonK8, 19) == null, "Non-K8 Kia rejected");

        VehicleReader reader = new VehicleReader(null, null, ice);
        final K8Gl3IceInput input = (K8Gl3IceInput) ice.input.create(reader, ice);
        HscanFrameDecoder decoder = HscanFrameDecoder.forCanFdBatches(new HscanFrameDecoder.BatchSink() {
            public void onBatch(int sender, int receiver, int type, int function, boolean fd,
                                boolean complete, int count, byte[] bytes, int offset, long at) {
                input.onCanFdBatch(sender, receiver, type, function, fd, complete, count, bytes, offset, at);
            }
        });

        // Highway cruise: 110.0 km/h @ 2,020 rpm (8th gear), pedal ~35%, D, brake 150.0 bar
        int[] clu = {K8Gl3IceInput.FN_CLU_01_1, 0, 0, 0, 0, 0, 0, 0xDC, 0x00};
        int[] ems01 = {K8Gl3IceInput.FN_EMS_01_3, 0, 0, 0, 0, 0, 0, 0x90, 0x1F}; // 8080 * 0.25 = 2020 rpm
        int[] ems02 = {K8Gl3IceInput.FN_EMS_02_2, 0, 0, 0, 0x66, 0x01, 0, 0, 0};  // 358 * 0.09784 = 35.0%
        int[] tcu01 = {K8Gl3IceInput.FN_TCU_01_1, 0, 0, 0, 0, 0x05, 0, 0, 0};    // D
        int[] esc01 = {K8Gl3IceInput.FN_ESC_01_3, 0xDC, 0x05, 0, 0, 0, 0, 0, 0}; // 1500 * 0.1 = 150.0 bar

        byte[] f1 = buildK8CanFdFrame(new int[][]{clu, ems01, ems02, tcu01, esc01});
        long ts1 = 20_000_000_000L;
        check(decoder.feed(f1, 0, f1.length, ts1), "K8 ICE CAN-FD frame 1 decoded");
        check(reader.signals.audioReady(clock(ts1)), "K8 ICE audio READY on real RPM + pedal");
        SignalState.Snapshot sig1 = reader.signals.snapshot(ts1);
        check(Math.abs(sig1.rpm - 2020.0) < 0.01, "K8 ICE feeds exact real RPM 2020.0: " + sig1.rpm);
        check(sig1.pedal >= 34.5 && sig1.pedal <= 35.5, "K8 ICE 10-bit pedal ~35%: " + sig1.pedal);
        LiveModel.Snapshot mot1 = reader.motion(ts1);
        check(mot1.speedKph != null && Math.abs(mot1.speedKph - 110.0) < 0.01, "K8 ICE speed 110.0 km/h");
        check(mot1.soundGear == 8, "K8 ICE infers 8th gear: " + mot1.soundGear);
        check("D8".equals(reader.gearLabel(ts1)), "K8 ICE gear label D8: " + reader.gearLabel(ts1));
        check(mot1.brakeBar != null && Math.abs(mot1.brakeBar - 150.0) < 0.05, "K8 ICE 12-bit brake 150.0 bar");

        // Downshift: 70.0 km/h @ 3,650 rpm (3rd gear: wheelRpm=547.7, 547.7*1.864*3.578 = 3653 rpm!)
        int[] clu2 = {K8Gl3IceInput.FN_CLU_01_1, 0, 0, 0, 0, 0, 0, 0x8C, 0x00}; // 140 * 0.5 = 70 km/h
        int[] ems01_2 = {K8Gl3IceInput.FN_EMS_01_3, 0, 0, 0, 0, 0, 0, 0x08, 0x39}; // 14600 * 0.25 = 3650 rpm
        byte[] f2 = buildK8CanFdFrame(new int[][]{clu2, ems01_2, ems02, tcu01});
        long ts2 = ts1 + 500_000_000L;
        check(decoder.feed(f2, 0, f2.length, ts2), "K8 ICE CAN-FD frame 2 decoded");
        SignalState.Snapshot sig2 = reader.signals.snapshot(ts2);
        check(Math.abs(sig2.rpm - 3650.0) < 0.01, "K8 ICE downshift real RPM 3650.0: " + sig2.rpm);
        check("D3".equals(reader.gearLabel(ts2)), "K8 ICE downshift gear label D3: " + reader.gearLabel(ts2));
        reader.close();
    }

    static void run() throws Exception {
        referenceProfile();
        k8Gl3HevProfile();
        k8Gl3IceProfile();
        measuredGearBounds(6);
        measuredGearBounds(8);
        for (VehiclePlatforms.Powertrain type : VehiclePlatforms.Powertrain.values()) contributions(type);
        try {
            fixtureProfile(VehiclePlatforms.Powertrain.ICE, referenceUnit(), fixtureInput(VehiclePlatforms.Powertrain.EV));
            throw new AssertionError("A mismatched powertrain adapter must be rejected");
        } catch (IllegalArgumentException expected) { }
    }
}
