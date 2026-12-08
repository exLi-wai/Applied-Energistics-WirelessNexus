package com.lw.ae_wireless_nexus.network;

import com.lw.ae_wireless_nexus.config.WirelessConfig;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class WirelessNetworkNamesTest {

    @Test
    public void stripsControlCharactersAndTrims() {
        assertEquals("AlphaBeta", WirelessNetworkNames.sanitize("  Alpha\nBeta\t"));
    }

    @Test
    public void defaultNameContainsStablePrefix() {
        assertTrue(WirelessNetworkNames.defaultName(UUID.randomUUID()).startsWith("ME Wireless Network "));
    }

    @Test
    public void nameLimitCountsUnicodeCodePointsAndCapsAtProtocolMaximum() {
        int oldLimit = WirelessConfig.maxNetworkNameLength;
        try {
            WirelessConfig.maxNetworkNameLength = 64;
            StringBuilder value = new StringBuilder();
            for (int i = 0; i < 65; i++) value.appendCodePoint(0x1F680);
            String name = WirelessNetworkNames.sanitize(value.toString());
            assertEquals(64, name.codePointCount(0, name.length()));
            assertEquals(WirelessNetworkNames.MAX_UTF16_LENGTH, name.length());
            WirelessConfig.maxNetworkNameLength = 1000;
            assertEquals(name, WirelessNetworkNames.sanitize(value.toString()));
        } finally {
            WirelessConfig.maxNetworkNameLength = oldLimit;
        }
    }
}
