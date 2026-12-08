package com.lw.ae_wireless_nexus.network;

import java.util.UUID;
import com.lw.ae_wireless_nexus.config.WirelessConfig;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class WirelessNetworkRecordTest {
    @Test
    public void nbtRoundTripPreservesPersistentFields() {
        UUID id = UUID.randomUUID();
        WirelessNetworkRecord original = new WirelessNetworkRecord(id);
        original.setName("Test Network");
        original.setAnchor(7, 10, 64, -12);
        original.setTotalChannels(96);
        original.setAllocatedChannels(32);
        original.setOnline(true);
        WirelessNetworkRecord restored = WirelessNetworkRecord.readFromNBT(original.writeToNBT());
        assertNotNull(restored);
        assertEquals(id, restored.getId());
        assertEquals("Test Network", restored.getName());
        assertEquals(7, restored.getDimension());
        assertEquals(10, restored.getX());
        assertEquals(64, restored.getY());
        assertEquals(-12, restored.getZ());
        assertEquals(96, restored.getTotalChannels());
        assertEquals(0, restored.getAllocatedChannels());
        assertFalse(restored.isOnline());
    }

    @Test
    public void invalidUuidIsRejected() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("Id", "invalid");
        assertNull(WirelessNetworkRecord.readFromNBT(tag));
    }

    @Test
    public void historicalNamesAreLimitedWhenLoadedFromNbt() {
        int oldLimit = WirelessConfig.maxNetworkNameLength;
        try {
            WirelessConfig.maxNetworkNameLength = 64;
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("Id", UUID.randomUUID().toString());
            StringBuilder name = new StringBuilder();
            for (int i = 0; i < 100; i++) name.append('a');
            tag.setString("Name", name.toString());
            WirelessNetworkRecord restored = WirelessNetworkRecord.readFromNBT(tag);
            assertNotNull(restored);
            assertEquals(WirelessNetworkNames.MAX_LENGTH, restored.getName().length());
        } finally {
            WirelessConfig.maxNetworkNameLength = oldLimit;
        }
    }
}
