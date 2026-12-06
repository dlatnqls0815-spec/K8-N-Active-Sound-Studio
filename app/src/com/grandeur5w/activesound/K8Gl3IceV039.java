package com.grandeur5w.activesound;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Installation profile for Kia K8 Gasoline / LPi (GL3 Gen5W, 8-speed AT, Gen3 CAN-FD ICE). */
public final class K8Gl3IceV039 {
    static final int FORWARD_GEARS = 8;

    static final String[] REQUIRED_FRAMEWORK_PATHS = new String[] {
        "/system/framework/automotive.odex",
        "/system/framework/com.hkmc.ext.hcan.odex",
        "/system/framework/com.infobank.odex",
        "/system/framework/framework2.odex",
        "/system/bin/hscand",
        "/system/framework/automotive-service.jar",
        "/system/framework/automotive-service.odex"
    };

    private K8Gl3IceV039() { }

    static boolean matchesFacts(Map<String, String> facts, int observedSdk) {
        if (observedSdk != 19 || facts == null) return false;
        String fp = facts.get("ro.build.fingerprint");
        String prodName = facts.get("ro.product.name");
        String release = facts.get("ro.build.version.release");
        String hw = facts.get("ro.hardware");
        String buildProd = facts.get("ro.build.product");
        if (fp == null || prodName == null || release == null || hw == null || buildProd == null) return false;
        String prodLower = prodName.toLowerCase(Locale.US);
        String buildUpper = buildProd.toUpperCase(Locale.US);
        boolean isKiaGen5W = "4.4.2".equals(release)
                && "tcc803x".equals(hw)
                && fp.startsWith("kia/wp_daudioplus_kia_kr/");
        boolean isGl3IceName = prodLower.startsWith("wp_daudioplus_gl3")
                && !prodLower.contains("hev")
                && !prodLower.contains("ev");
        boolean isGl3IceBuild = (buildUpper.startsWith("GL3.") || buildUpper.startsWith("GL3_"))
                && !buildUpper.startsWith("GL3HEV");
        return isKiaGen5W && isGl3IceName && isGl3IceBuild;
    }

    static VehiclePlatforms.Platform create() {
        Map<String, String> referenceIdentity = new LinkedHashMap<String, String>();
        referenceIdentity.put("ro.build.fingerprint", "kia/wp_daudioplus_kia_kr/wp_daudioplus_kia_kr:4.4.2/KVT49L/eng.vmadmin.20260902.181250:user/dev-keys");
        referenceIdentity.put("ro.product.name", "wp_daudioplus_gl3_kr");
        referenceIdentity.put("ro.build.version.incremental", "eng.vmadmin.20260902.181250");
        referenceIdentity.put("ro.build.version.release", "4.4.2");
        referenceIdentity.put("ro.hardware", "tcc803x");
        referenceIdentity.put("ro.build.product", "GL3.KOR.0000.V039.001.260902");
        referenceIdentity.put("sys.product.partnumber", "96560N0000");

        return new VehiclePlatforms.Platform(
                "gl3-ice-kor-gen5w", "Kia K8 Gasoline/LPi (8AT)",
                VehiclePlatforms.Powertrain.ICE, 19, referenceIdentity,
                K8Gl3HevV039.FRAMEWORK, REQUIRED_FRAMEWORK_PATHS,
                new VehiclePlatforms.Matcher() {
                    public boolean matches(Map<String, String> facts, int observedSdk) {
                        return matchesFacts(facts, observedSdk);
                    }
                },
                K8Gl3IceInput.FACTORY, FORWARD_GEARS, FORWARD_GEARS,
                VehicleAudioOutput.OEM_MIX_V039, VehiclePerformance.STANDARD,
                Collections.<String>emptySet());
    }
}
