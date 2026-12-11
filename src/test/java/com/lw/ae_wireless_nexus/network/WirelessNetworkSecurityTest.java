package com.lw.ae_wireless_nexus.network;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IMachineSet;
import appeng.api.networking.security.ISecurityProvider;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.util.ReadOnlyCollection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WirelessNetworkSecurityTest {
    @Test
    void rejectsPlayersWithoutCardsWhileAllowingTheOwner() {
        Provider provider = new Provider(7);
        WirelessNetworkSecurity security = WirelessNetworkSecurity.read(grid(provider));

        assertTrue(security.hasPermission(7));
        assertFalse(security.hasPermission(8));
        assertFalse(security.hasPermission(-1));
    }

    @Test
    void grantsAndRevokesBuildPermissionFromTheActualCard() {
        Provider provider = new Provider(7);
        provider.cards.put(8, EnumSet.of(SecurityPermissions.BUILD));
        IGrid grid = grid(provider);
        WirelessNetworkSecurity granted = WirelessNetworkSecurity.read(grid);
        assertTrue(granted.hasPermission(8));

        provider.cards.get(8).clear();
        assertFalse(WirelessNetworkSecurity.read(grid).hasPermission(8));
        assertTrue(granted.hasPermission(8));

        provider.cards.put(8, EnumSet.of(SecurityPermissions.INJECT));
        assertFalse(WirelessNetworkSecurity.read(grid).hasPermission(8));
    }

    @Test
    void usesTheDefaultCardUnlessThePlayerHasAnExplicitCard() {
        Provider provider = new Provider(7);
        provider.cards.put(-1, EnumSet.of(SecurityPermissions.BUILD));
        provider.cards.put(8, EnumSet.noneOf(SecurityPermissions.class));
        WirelessNetworkSecurity security = WirelessNetworkSecurity.read(grid(provider));
        assertTrue(security.hasPermission(9));
        assertFalse(security.hasPermission(8));

        provider.cards.get(-1).clear();
        provider.cards.get(8).add(SecurityPermissions.BUILD);
        security = WirelessNetworkSecurity.read(grid(provider));
        assertFalse(security.hasPermission(9));
        assertTrue(security.hasPermission(8));
        assertFalse(security.hasPermission(-1));
    }

    @Test
    void keepsNetworksWithoutSecurityPublicButRejectsUnknownPlayersAndUnavailableGrids() {
        WirelessNetworkSecurity publicNetwork = WirelessNetworkSecurity.read(grid(new Host()));
        assertTrue(publicNetwork.hasPermission(8));
        assertFalse(publicNetwork.hasPermission(-1));
        assertFalse(publicNetwork.hasPermission(-2));
        assertTrue(WirelessNetworkSecurity.read(grid()).hasPermission(8));
        assertFalse(WirelessNetworkSecurity.read(null).hasPermission(8));
    }

    @Test
    void keepsEnforcingCardsWhileTheSecurityProviderIsTemporarilyInactive() {
        Provider provider = new Provider(7);
        provider.cards.put(8, EnumSet.of(SecurityPermissions.BUILD));
        provider.enabled = false;
        WirelessNetworkSecurity disabled = WirelessNetworkSecurity.read(grid(provider));
        assertTrue(disabled.hasPermission(7));
        assertTrue(disabled.hasPermission(8));
        assertFalse(disabled.hasPermission(9));
    }

    @Test
    void rejectsMultipleSecurityProvidersIncludingTheirOwners() {
        Provider provider = new Provider(7);
        provider.cards.put(8, EnumSet.of(SecurityPermissions.BUILD));
        WirelessNetworkSecurity multiple = WirelessNetworkSecurity.read(grid(provider, new Provider(9)));
        assertFalse(multiple.hasPermission(7));
        assertFalse(multiple.hasPermission(8));
        assertFalse(multiple.hasPermission(9));
    }

    @Test
    void rejectsJoiningTwoInactiveStationsBeforeTheGridsCanMerge() {
        Provider mainStation = new Provider(7);
        Provider branchStation = new Provider(9);
        mainStation.enabled = false;
        branchStation.enabled = false;
        IGrid main = grid(mainStation);
        IGrid branch = grid(branchStation);

        assertTrue(WirelessNetworkSecurity.read(main).hasPermission(7));
        for (int tick = 0; tick < 80; tick++) {
            assertFalse(WirelessNetworkSecurity.canMerge(branch, main), "Conflict must remain rejected at tick " + tick);
        }

        IGrid branchWithoutStation = grid(new Host());
        assertTrue(WirelessNetworkSecurity.canMerge(branchWithoutStation, main));
        assertTrue(WirelessNetworkSecurity.canMerge(main, branchWithoutStation));
    }

    @Test
    void countsAnAlreadySharedGridOnlyOnce() {
        IGrid secured = grid(new Provider(7));
        assertTrue(WirelessNetworkSecurity.canMerge(secured, secured));

        IGrid conflicting = grid(new Provider(7), new Provider(9));
        assertFalse(WirelessNetworkSecurity.canMerge(conflicting, conflicting));
        assertFalse(WirelessNetworkSecurity.canMerge(conflicting, grid()));
        assertFalse(WirelessNetworkSecurity.canMerge(grid(), conflicting));
    }

    @Test
    void permitsMergingWhenOnlyOneSideHasAStation() {
        IGrid unsecured = grid(new Host());
        IGrid secured = grid(new Provider(7));
        assertTrue(WirelessNetworkSecurity.canMerge(unsecured, grid()));
        assertTrue(WirelessNetworkSecurity.canMerge(secured, unsecured));
        assertTrue(WirelessNetworkSecurity.canMerge(unsecured, secured));
        assertTrue(WirelessNetworkSecurity.canMerge(null, secured));
        assertTrue(WirelessNetworkSecurity.canMerge(secured, null));
        assertTrue(WirelessNetworkSecurity.canMerge(null, null));
    }

    @Test
    void readsBranchCardPermissionsBeforeJoiningAnUnsecuredMainNetwork() {
        IGrid main = grid(new Host());
        Provider branchStation = new Provider(7);
        branchStation.enabled = false;
        branchStation.cards.put(8, EnumSet.of(SecurityPermissions.BUILD));
        IGrid branch = grid(branchStation);

        assertTrue(WirelessNetworkSecurity.read(main).hasPermission(9));
        WirelessNetworkSecurity merged = WirelessNetworkSecurity.read(main, branch);
        assertTrue(merged.hasPermission(7));
        assertTrue(merged.hasPermission(8));
        assertFalse(merged.hasPermission(9));
        assertFalse(WirelessNetworkSecurity.read(branch, main).hasPermission(9));
    }

    @Test
    void preservesCardPermissionsForSharedGridsButRejectsConflictingFutureGrids() {
        Provider station = new Provider(7);
        IGrid secured = grid(station);
        WirelessNetworkSecurity shared = WirelessNetworkSecurity.read(secured, secured);
        assertTrue(shared.hasPermission(7));
        assertFalse(shared.hasPermission(9));

        WirelessNetworkSecurity conflicting = WirelessNetworkSecurity.read(secured, grid(new Provider(9)));
        assertFalse(conflicting.hasPermission(7));
        assertFalse(conflicting.hasPermission(9));

        IGrid alreadyConflicting = grid(station, new Provider(9));
        assertFalse(WirelessNetworkSecurity.read(alreadyConflicting, alreadyConflicting).hasPermission(7));
        assertFalse(WirelessNetworkSecurity.read(grid(), alreadyConflicting).hasPermission(9));
    }

    private static IGrid grid(IGridHost... hosts) {
        Map<Class<? extends IGridHost>, List<IGridNode>> machines =
            new LinkedHashMap<Class<? extends IGridHost>, List<IGridNode>>();
        for (IGridHost host : hosts) {
            IGridNode node = (IGridNode) Proxy.newProxyInstance(
                WirelessNetworkSecurityTest.class.getClassLoader(), new Class<?>[]{IGridNode.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getMachine")) return host;
                    throw new UnsupportedOperationException(method.getName());
                });
            List<IGridNode> nodes = machines.get(host.getClass());
            if (nodes == null) {
                nodes = new ArrayList<IGridNode>();
                machines.put(host.getClass(), nodes);
            }
            nodes.add(node);
        }
        return (IGrid) Proxy.newProxyInstance(WirelessNetworkSecurityTest.class.getClassLoader(),
            new Class<?>[]{IGrid.class}, (proxy, method, args) -> {
                if (method.getName().equals("getMachinesClasses")) {
                    return new ReadOnlyCollection<Class<? extends IGridHost>>(machines.keySet());
                }
                if (method.getName().equals("getMachines")) {
                    Class<?> type = (Class<?>) args[0];
                    assertTrue(ISecurityProvider.class.isAssignableFrom(type));
                    List<IGridNode> nodes = machines.get(type);
                    return Proxy.newProxyInstance(WirelessNetworkSecurityTest.class.getClassLoader(),
                        new Class<?>[]{IMachineSet.class}, (set, setMethod, setArgs) -> {
                            switch (setMethod.getName()) {
                                case "iterator": return nodes.iterator();
                                case "size": return nodes.size();
                                case "isEmpty": return nodes.isEmpty();
                                case "contains": return nodes.contains(setArgs[0]);
                                case "getMachineClass": return type;
                                default: throw new UnsupportedOperationException(setMethod.getName());
                            }
                        });
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    private static class Host implements IGridHost {
        @Override public IGridNode getGridNode(AEPartLocation side) { return null; }
        @Override public AECableType getCableConnectionType(AEPartLocation side) { return AECableType.NONE; }
        @Override public void securityBreak() {}
    }

    private static final class Provider extends Host implements ISecurityProvider {
        final int owner;
        final Map<Integer, EnumSet<SecurityPermissions>> cards =
            new LinkedHashMap<Integer, EnumSet<SecurityPermissions>>();
        boolean enabled = true;

        Provider(int owner) { this.owner = owner; }

        @Override public long getSecurityKey() { return owner; }
        @Override public void readPermissions(Map<Integer, EnumSet<SecurityPermissions>> target) {
            target.putAll(cards);
        }
        @Override public boolean isSecurityEnabled() { return enabled; }
        @Override public int getOwner() { return owner; }
    }
}
