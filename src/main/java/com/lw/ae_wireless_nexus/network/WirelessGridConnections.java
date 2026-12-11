package com.lw.ae_wireless_nexus.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Queue;
import java.util.Set;

import appeng.api.networking.GridFlags;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridMultiblock;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGrid;
import appeng.tile.networking.TileController;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;

public final class WirelessGridConnections {
    private WirelessGridConnections() {}

    public static boolean isConnected(IGridConnection connection, IGridNode source, IGridNode target) {
        return connection != null && source != null && target != null
            && ((connection.a() == source && connection.b() == target)
                || (connection.b() == source && connection.a() == target))
            && source.getConnections().contains(connection)
            && target.getConnections().contains(connection);
    }

    public static void destroy(IGridConnection connection) {
        if (connection != null && (connection.a().getConnections().contains(connection)
            || connection.b().getConnections().contains(connection))) {
            connection.destroy();
        }
    }

    /**
     * Prevents a wireless edge from joining conflicting controllers or security stations.
     * Existing controller nodes on the endpoint grid are accepted only when they belong to the target's
     * physical controller multiblock.
     */
    public static boolean canConnect(IGridNode source, IGridNode target,
        Collection<? extends TileController> allowedControllers) {
        if (source == null || target == null || allowedControllers == null) return false;
        Set<IGridNode> allowedNodes = new HashSet<IGridNode>();
        for (TileController controller : allowedControllers) {
            if (controller == null || controller.isInvalid()) continue;
            IGridNode node = controller.getGridNode(appeng.api.util.AEPartLocation.INTERNAL);
            if (node != null) allowedNodes.add(node);
        }
        if (!allowedNodes.contains(target)) return false;

        IGrid grid = source.getGrid();
        if (!WirelessNetworkSecurity.canMerge(grid, target.getGrid())) return false;
        if (grid == null) return true;
        return containsOnlyAllowedControllers(grid.getMachines(TileController.class), allowedNodes);
    }

    static boolean containsOnlyAllowedControllers(Iterable<? extends IGridNode> gridControllers,
        Set<IGridNode> allowedNodes) {
        for (IGridNode controllerNode : gridControllers) {
            if (!allowedNodes.contains(controllerNode)) return false;
        }
        return true;
    }

    public static boolean canConnect(IGridNode source, IGridNode target,
        Iterable<? extends TileController> allowedControllers) {
        if (allowedControllers == null) return false;
        Collection<TileController> snapshot = new ArrayList<TileController>();
        for (TileController controller : allowedControllers) snapshot.add(controller);
        return canConnect(source, target, snapshot);
    }

    public static boolean canConnect(IGridNode source, TileWirelessController target) {
        if (target == null) return false;
        IGridNode targetNode = target.getProxy() == null ? null : target.getProxy().getNode();
        return canConnect(source, targetNode, WirelessNetworkService.collectControllers(target));
    }

    public static int getRequestedChannels(IGridNode source, IGridConnection remoteConnection) {
        if (source == null) return 0;
        int minimum = source.hasFlag(GridFlags.REQUIRE_CHANNEL) ? 1 : 0;
        int maximum = source.hasFlag(GridFlags.CANNOT_CARRY)
            ? minimum : source.hasFlag(GridFlags.DENSE_CAPACITY) ? 32 : 8;
        if (remoteConnection != null) {
            IGridNode target = remoteConnection.a() == source ? remoteConnection.b() : remoteConnection.a();
            if (isConnected(remoteConnection, source, target)) {
                int usedChannels = remoteConnection.getUsedChannels();
                if (usedChannels > 0) return Math.max(minimum, Math.min(maximum, usedChannels));
            }
        }
        return Math.max(minimum, countBranchChannels(source, remoteConnection, maximum));
    }

    private static int countBranchChannels(IGridNode source, IGridConnection remoteConnection, int maximum) {
        Queue<IGridNode> pending = new ArrayDeque<IGridNode>();
        Set<IGridNode> visited = new HashSet<IGridNode>();
        Set<IGridNode> counted = new HashSet<IGridNode>();
        pending.add(source);
        int channels = 0;
        while (!pending.isEmpty() && channels < maximum) {
            IGridNode node = pending.remove();
            if (!visited.add(node)) continue;
            if (node.hasFlag(GridFlags.REQUIRE_CHANNEL) && counted.add(node)) {
                channels++;
                if (node.hasFlag(GridFlags.MULTIBLOCK) && node.getGridBlock() instanceof IGridMultiblock) {
                    Iterator<IGridNode> members = ((IGridMultiblock) node.getGridBlock()).getMultiblockNodes();
                    while (members.hasNext()) counted.add(members.next());
                }
            }
            if (node.hasFlag(GridFlags.CANNOT_CARRY)) continue;
            for (IGridConnection connection : node.getConnections()) {
                // The controller side must never contribute to this endpoint's disconnected demand.
                if (connection == remoteConnection) continue;
                IGridNode other = connection.getOtherSide(node);
                if (!visited.contains(other)) pending.add(other);
            }
        }
        return channels;
    }

}
