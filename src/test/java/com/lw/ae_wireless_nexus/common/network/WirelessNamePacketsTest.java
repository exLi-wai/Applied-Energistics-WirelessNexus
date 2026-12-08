package com.lw.ae_wireless_nexus.common.network;

import java.util.UUID;
import java.util.stream.Stream;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class WirelessNamePacketsTest {
    private static final UUID NETWORK_ID = UUID.fromString("12345678-1234-1234-1234-123456789abc");

    public static Stream<String> networkNames() {
        return Stream.of(repeat("a", 32), repeat("b", 33), repeat("c", 64), repeat("\uD83D\uDE80", 64));
    }

    @ParameterizedTest(name = "network list name {index}")
    @MethodSource("networkNames")
    public void networkListPreservesNamesAndChannelCounts(String name) {
        ByteBuf wire = Unpooled.buffer();
        try {
            PacketBuffer packet = new PacketBuffer(wire);
            packet.writeVarInt(1);
            packet.writeLong(NETWORK_ID.getMostSignificantBits());
            packet.writeLong(NETWORK_ID.getLeastSignificantBits());
            packet.writeString(name);
            packet.writeVarInt(96);
            packet.writeVarInt(32);
            assertRoundTrip(wire, new PacketWirelessNetworks());
        } finally {
            wire.release();
        }
    }

    @ParameterizedTest(name = "rename name {index}")
    @MethodSource("networkNames")
    public void renamePreservesNamesWithoutSplittingUnicodeCodePoints(String name) {
        assertRoundTrip(new PacketWirelessRename(new BlockPos(1, 64, -2), name), new PacketWirelessRename());
    }

    @ParameterizedTest(name = "controller state name {index}")
    @MethodSource("networkNames")
    public void controllerStatePreservesNames(String name) {
        PacketWirelessState.State state = new PacketWirelessState.State(0, new BlockPos(1, 64, -2),
            NETWORK_ID, name, 96, 32, 10, true);
        assertRoundTrip(new PacketWirelessState(state), new PacketWirelessState());
    }

    private static void assertRoundTrip(IMessage original, IMessage decoded) {
        ByteBuf wire = Unpooled.buffer();
        try {
            original.toBytes(wire);
            assertRoundTrip(wire, decoded);
        } finally {
            wire.release();
        }
    }

    private static void assertRoundTrip(ByteBuf wire, IMessage decoded) {
        ByteBuf encoded = Unpooled.buffer();
        try {
            ByteBuf input = wire.duplicate();
            decoded.fromBytes(input);
            assertEquals(0, input.readableBytes());
            decoded.toBytes(encoded);
            assertEquals(wire, encoded);
        } finally {
            encoded.release();
        }
    }

    private static String repeat(String value, int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) result.append(value);
        return result.toString();
    }
}
