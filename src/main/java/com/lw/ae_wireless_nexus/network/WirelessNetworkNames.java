package com.lw.ae_wireless_nexus.network;

import com.lw.ae_wireless_nexus.config.WirelessConfig;

import java.util.UUID;

public final class WirelessNetworkNames {
    public static final int MAX_LENGTH = 64;
    // PacketBuffer counts UTF-16 code units; a Unicode code point may occupy two.
    public static final int MAX_UTF16_LENGTH = MAX_LENGTH * 2;

    private WirelessNetworkNames() {}

    public static String sanitize(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder();
        int codePoints = 0;
        int limit = Math.max(1, Math.min(MAX_LENGTH, WirelessConfig.maxNetworkNameLength));
        for (int offset = 0; offset < value.length() && codePoints < limit;) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (Character.isISOControl(codePoint) || codePoint == '\n' || codePoint == '\r') continue;
            result.appendCodePoint(codePoint);
            codePoints++;
        }
        return result.toString().trim();
    }

    public static String defaultName(UUID id) {
        return "ME Wireless Network " + id.toString().substring(0, 8);
    }
}
