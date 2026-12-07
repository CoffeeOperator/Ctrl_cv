package com.example.addon.util;

import java.lang.reflect.Method;

public final class ProtocolCompat {
    private static final int V1_20_6 = 766;
    private static final int V1_21_4 = 769;
    private static final int V1_21_5 = 770;

    private static boolean resolved;
    private static Method getTargetVersion;
    private static Method getVersion;

    private ProtocolCompat() {
    }

    public static boolean olderEq1_20_6() {
        return getTargetProtocol() <= V1_20_6;
    }

    public static boolean olderEq1_21_4() {
        return getTargetProtocol() <= V1_21_4;
    }

    public static boolean olderEq1_21_5() {
        return getTargetProtocol() <= V1_21_5;
    }

    /** Protocol number of the server version ViaFabricPlus is translating to; MAX_VALUE if not translating. */
    public static int getTargetProtocol() {
        try {
            if (!resolved) {
                resolved = true;
                Class<?> translator = Class.forName("com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator");
                Class<?> version = Class.forName("com.viaversion.viaversion.api.protocol.version.ProtocolVersion");
                getTargetVersion = translator.getMethod("getTargetVersion");
                getVersion = version.getMethod("getVersion");
            }

            if (getTargetVersion == null || getVersion == null) return Integer.MAX_VALUE;

            Object target = getTargetVersion.invoke(null);
            if (target == null) return Integer.MAX_VALUE;

            return (int) getVersion.invoke(target);
        } catch (Throwable ignored) {
            return Integer.MAX_VALUE;
        }
    }
}
