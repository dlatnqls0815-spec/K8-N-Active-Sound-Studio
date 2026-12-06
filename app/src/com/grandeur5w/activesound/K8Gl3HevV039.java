package com.grandeur5w.activesound;

import com.grandeur5w.systemcompat.FrameworkStateVerifier;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Installation profile for Kia K8 1.6T Hybrid (GL3HEV Gen5W V039, Gen3 CAN-FD). */
public final class K8Gl3HevV039 {
    static final int FORWARD_GEARS = 6;

    private K8Gl3HevV039() { }

    public static final FrameworkStateVerifier.Manifest FRAMEWORK = new FrameworkStateVerifier.Manifest(
        new FrameworkStateVerifier.Entry[]{
            new FrameworkStateVerifier.Entry("/system/framework/automotive.odex", "b4fdce93607f3a2fb7cbd9cdb49d8bf85a40fa1277f454b43f4ebf08c0c03128", 5338976L),
            new FrameworkStateVerifier.Entry("/system/framework/com.hkmc.ext.hcan.odex", "f3d21da9bb41a047c8180f345944de96241021ab8ef754e655d02ea46f325bba", 219312L),
            new FrameworkStateVerifier.Entry("/system/framework/com.infobank.odex", "2e427e528553a3af48381c330afa9cddc5cd6ef816c1ea569435347b3f4bdcce", 3407272L),
            new FrameworkStateVerifier.Entry("/system/framework/framework2.odex", "a84e2a775b701132b04a1861730a1bb3cfc2e27fc93e20bcc6308a9ddc5d6a6e", 1921272L),
            new FrameworkStateVerifier.Entry("/system/bin/hscand", "04ad3867bfc4a7382c5c5fb5430916bcaa1646ab5cb78eacfdef6a3c72116f0f", 13584L)
        },
        new FrameworkStateVerifier.Entry("/system/framework/automotive-service.jar", "7827452d33cbf3627ec9994bee8038ab83725e306a80bd342c3cd1a2f0d93e85", 313L),
        new FrameworkStateVerifier.Entry("/system/framework/automotive-service.odex", "0d35300010e898380bd9fa47426e9d6bcf957554c9d61e73e15150c162fba405", 4931848L),
        null
    );

    static VehiclePlatforms.Platform create() {
        Map<String, String> identity = new LinkedHashMap<String, String>();
        identity.put("ro.build.fingerprint", "kia/wp_daudioplus_kia_kr/wp_daudioplus_kia_kr:4.4.2/KVT49L/eng.vmadmin.20260902.181250:user/dev-keys");
        identity.put("ro.product.name", "wp_daudioplus_gl3hev_kr");
        identity.put("ro.build.version.incremental", "eng.vmadmin.20260902.181250");
        identity.put("ro.build.version.release", "4.4.2");
        identity.put("ro.hardware", "tcc803x");
        identity.put("ro.build.product", "GL3HEV.KOR.0000.V039.001.260902");
        identity.put("sys.product.partnumber", "96560N0000");

        return new VehiclePlatforms.Platform("gl3hev-kor-v039-260902", "Kia K8 1.6T Hybrid",
                VehiclePlatforms.Powertrain.HEV, 19, identity, FRAMEWORK, K8Gl3HevInput.FACTORY,
                FORWARD_GEARS, FORWARD_GEARS, VehicleAudioOutput.OEM_MIX_V039, VehiclePerformance.STANDARD,
                Collections.<String>emptySet());
    }
}
