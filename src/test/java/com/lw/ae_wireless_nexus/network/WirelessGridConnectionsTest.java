package com.lw.ae_wireless_nexus.network;

import java.lang.reflect.Proxy;
import java.util.*;

import appeng.api.networking.GridFlags;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridMultiblock;
import appeng.api.networking.IGridNode;
import appeng.api.util.AEPartLocation;
import appeng.util.ReadOnlyCollection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WirelessGridConnectionsTest {
    @Test
    void rejectsDestroyedAndPartiallyDetachedConnections() {
        Node source = new Node(GridFlags.DENSE_CAPACITY);
        Node target = new Node();
        Connection connection = new Connection(source, target, 32);
        assertTrue(WirelessGridConnections.isConnected(connection, source.node, target.node));
        assertTrue(WirelessGridConnections.isConnected(connection, target.node, source.node));
        assertFalse(WirelessGridConnections.isConnected(connection, new Node().node, target.node));

        target.connections.remove(connection);
        assertFalse(WirelessGridConnections.isConnected(connection, source.node, target.node));
        WirelessGridConnections.destroy(connection);
        assertTrue(source.connections.isEmpty());
        assertTrue(target.connections.isEmpty());
        assertEquals(1, connection.destroyCalls);
        WirelessGridConnections.destroy(connection);
        assertEquals(1, connection.destroyCalls);
    }

    @Test
    void recomputesDemandAfterCapacityDisconnectAndDeviceRemoval() {
        Node source = new Node(GridFlags.DENSE_CAPACITY);
        Node controller = new Node();
        Connection remote = new Connection(source, controller, 32);
        List<Connection> devices = new ArrayList<Connection>();
        for (int i = 0; i < 32; i++) {
            devices.add(new Connection(source, new Node(GridFlags.REQUIRE_CHANNEL, GridFlags.CANNOT_CARRY), 0));
        }
        assertEquals(32, WirelessGridConnections.getRequestedChannels(source.node, remote));
        remote.destroy();
        assertEquals(32, WirelessGridConnections.getRequestedChannels(source.node, null));
        for (int i = 1; i < devices.size(); i++) devices.get(i).destroy();

        assertEquals(1, WirelessGridConnections.getRequestedChannels(source.node, null));
        assertEquals(1, WirelessGridConnections.getRequestedChannels(source.node, remote));
    }

    @Test
    void countsMultiblockDemandOnceAndTerminatesOnCycles() {
        Node source = new Node(GridFlags.DENSE_CAPACITY);
        Node cable = new Node();
        Node first = new Node(GridFlags.REQUIRE_CHANNEL, GridFlags.MULTIBLOCK);
        Node second = new Node(GridFlags.REQUIRE_CHANNEL, GridFlags.MULTIBLOCK);
        first.multiblockMembers = second.multiblockMembers = Arrays.asList(first.node, second.node);
        new Connection(source, cable, 0);
        new Connection(source, first, 0);
        new Connection(cable, first, 0);
        new Connection(cable, second, 0);
        assertEquals(1, WirelessGridConnections.getRequestedChannels(source.node, null));
    }

    @Test
    void cannotCarryEndpointOnlyRequestsItsOwnChannel() {
        Node endpoint = new Node(GridFlags.REQUIRE_CHANNEL, GridFlags.CANNOT_CARRY);
        new Connection(endpoint, new Node(GridFlags.REQUIRE_CHANNEL), 0);
        assertEquals(1, WirelessGridConnections.getRequestedChannels(endpoint.node, null));
    }

    @Test
    void rejectsJoiningAnUnrelatedControllerButAllowsTheTargetStructure() {
        IGridNode target = new Node().node;
        IGridNode targetGroupMember = new Node().node;
        IGridNode localController = new Node().node;
        Set<IGridNode> allowed = new HashSet<IGridNode>(Arrays.asList(target, targetGroupMember));

        assertTrue(WirelessGridConnections.containsOnlyAllowedControllers(
            Arrays.asList(target, targetGroupMember), allowed));
        assertFalse(WirelessGridConnections.containsOnlyAllowedControllers(
            Arrays.asList(target, targetGroupMember, localController), allowed));
        assertTrue(WirelessGridConnections.containsOnlyAllowedControllers(
            java.util.Collections.<IGridNode>emptyList(), allowed));
    }

    @Test
    void recomputesConnectedDemandWhenAEReportsZeroDuringPathRebuild() {
        Node source = new Node(GridFlags.DENSE_CAPACITY);
        Node controller = new Node();
        Connection remote = new Connection(source, controller, 0);
        for (int i = 0; i < 7; i++) {
            new Connection(source, new Node(GridFlags.REQUIRE_CHANNEL, GridFlags.CANNOT_CARRY), 0);
        }

        assertEquals(7, WirelessGridConnections.getRequestedChannels(source.node, remote));
    }

    private static final class Node {
        final List<IGridConnection> connections = new ArrayList<IGridConnection>();
        final IGridNode node;
        List<IGridNode> multiblockMembers;

        Node(GridFlags... flags) {
            final EnumSet<GridFlags> nodeFlags = EnumSet.noneOf(GridFlags.class);
            nodeFlags.addAll(Arrays.asList(flags));
            final IGridMultiblock block = (IGridMultiblock) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{IGridMultiblock.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getMultiblockNodes")) return multiblockMembers.iterator();
                    if (method.getName().equals("getFlags")) return nodeFlags;
                    throw new UnsupportedOperationException(method.getName());
                });
            node = (IGridNode) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{IGridNode.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hasFlag": return nodeFlags.contains(args[0]);
                        case "getConnections": return new ReadOnlyCollection<IGridConnection>(connections);
                        case "getGridBlock": return block;
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });
        }
    }

    private static final class Connection implements IGridConnection {
        final Node source;
        final Node target;
        final int usedChannels;
        int destroyCalls;

        Connection(Node source, Node target, int usedChannels) {
            this.source = source;
            this.target = target;
            this.usedChannels = usedChannels;
            source.connections.add(this);
            target.connections.add(this);
        }

        @Override public IGridNode a() { return source.node; }
        @Override public IGridNode b() { return target.node; }
        @Override public int getUsedChannels() { return usedChannels; }
        @Override public boolean hasDirection() { return false; }
        @Override public AEPartLocation getDirection(IGridNode side) { return AEPartLocation.INTERNAL; }
        @Override public IGridNode getOtherSide(IGridNode side) {
            if (side == source.node) return target.node;
            if (side == target.node) return source.node;
            throw new IllegalArgumentException("Node is not attached to this connection");
        }
        @Override public void destroy() {
            destroyCalls++;
            source.connections.remove(this);
            target.connections.remove(this);
        }
    }
}
