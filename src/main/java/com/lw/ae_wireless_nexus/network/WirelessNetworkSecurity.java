package com.lw.ae_wireless_nexus.network;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.ISecurityProvider;

/** Reads wireless access from biometric cards without global BUILD permission overrides. */
final class WirelessNetworkSecurity {
    private static final WirelessNetworkSecurity PUBLIC = new WirelessNetworkSecurity(true, -1,
        Collections.<Integer, EnumSet<SecurityPermissions>>emptyMap());
    private static final WirelessNetworkSecurity DENIED = new WirelessNetworkSecurity(false, -1,
        Collections.<Integer, EnumSet<SecurityPermissions>>emptyMap());

    private final boolean publicAccess;
    private final int owner;
    private final Map<Integer, EnumSet<SecurityPermissions>> permissions;

    private WirelessNetworkSecurity(boolean publicAccess, int owner,
        Map<Integer, EnumSet<SecurityPermissions>> permissions) {
        this.publicAccess = publicAccess;
        this.owner = owner;
        this.permissions = permissions;
    }

    static WirelessNetworkSecurity read(IGrid grid) {
        return read(grid, null);
    }

    /** Reads the authorization that will apply after the two grids are merged. */
    static WirelessNetworkSecurity read(IGrid first, IGrid second) {
        if (first == null && second == null) return DENIED;
        Set<IGridNode> providers = getSecurityNodes(first, second);
        if (providers.isEmpty()) return PUBLIC;
        if (providers.size() > 1) return DENIED;
        IGridHost machine = providers.iterator().next().getMachine();
        if (!(machine instanceof ISecurityProvider)) return DENIED;
        ISecurityProvider provider = (ISecurityProvider) machine;

        // Wireless edges restart pathing, temporarily disabling the station while AE2 boots.
        // Keep enforcing its saved cards during boot or power loss instead of dropping the edge.
        Map<Integer, EnumSet<SecurityPermissions>> cards = new HashMap<Integer, EnumSet<SecurityPermissions>>();
        provider.readPermissions(cards);
        Map<Integer, EnumSet<SecurityPermissions>> snapshot = new HashMap<Integer, EnumSet<SecurityPermissions>>();
        for (Map.Entry<Integer, EnumSet<SecurityPermissions>> entry : cards.entrySet()) {
            if (entry.getValue() != null) snapshot.put(entry.getKey(), EnumSet.copyOf(entry.getValue()));
        }
        return new WirelessNetworkSecurity(false, provider.getOwner(), snapshot);
    }

    /** Reject conflicting stations before a wireless edge can merge their grids. */
    static boolean canMerge(IGrid first, IGrid second) {
        return getSecurityNodes(first, second).size() <= 1;
    }

    private static Set<IGridNode> getSecurityNodes(IGrid first, IGrid second) {
        Set<IGridNode> providers = Collections.newSetFromMap(new IdentityHashMap<IGridNode, Boolean>());
        for (IGrid grid : new IGrid[]{first, second == first ? null : second}) {
            if (grid == null) continue;
            for (Class<? extends IGridHost> machineClass : grid.getMachinesClasses()) {
                if (!ISecurityProvider.class.isAssignableFrom(machineClass)) continue;
                for (IGridNode node : grid.getMachines(machineClass)) {
                    providers.add(node);
                    if (providers.size() > 1) return providers;
                }
            }
        }
        return providers;
    }

    boolean hasPermission(int playerId) {
        if (playerId < 0) return false;
        if (publicAccess || playerId == owner) return true;
        EnumSet<SecurityPermissions> card = permissions.get(playerId);
        if (card == null) card = permissions.get(-1);
        return card != null && card.contains(SecurityPermissions.BUILD);
    }
}
