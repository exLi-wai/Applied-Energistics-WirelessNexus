package com.lw.ae_wireless_nexus.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;

import appeng.api.networking.IGridHost;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.ControllerState;
import appeng.me.GridAccessException;
import appeng.tile.networking.TileController;
import appeng.core.worlddata.WorldData;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import com.lw.ae_wireless_nexus.tile.TileWirelessConnector;
import com.lw.ae_wireless_nexus.config.WirelessConfig;
import com.lw.ae_wireless_nexus.ae_wireless_nexus;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

@Mod.EventBusSubscriber(modid = ae_wireless_nexus.MOD_ID)
public final class WirelessNetworkService {
    public static final int CHANNELS_PER_EXPOSED_FACE = 32;
    private WirelessNetworkService() {}
    private static final Map<String, WirelessRuntimeEndpoint> ENDPOINTS = new HashMap<String, WirelessRuntimeEndpoint>();
    private static final Set<TileController> DIRTY_CONTROLLERS = Collections.newSetFromMap(
        new IdentityHashMap<TileController, Boolean>());
    private static final WirelessRuntimeScheduler SCHEDULER = new WirelessRuntimeScheduler();
    private static final Map<UUID, Set<String>> NETWORK_ENDPOINTS = new HashMap<UUID, Set<String>>();
    private static final Set<UUID> DIRTY_NETWORKS = new LinkedHashSet<UUID>();
    private static final Map<IGrid, Set<String>> GRID_ENDPOINTS = new IdentityHashMap<IGrid, Set<String>>();
    private static final Map<IGridNode, String> NODE_ENDPOINTS = new IdentityHashMap<IGridNode, String>();
    private static final Map<String, UUID> ENDPOINT_NETWORKS = new HashMap<String, UUID>();
    private static final Map<String, IGrid> ENDPOINT_GRIDS = new HashMap<String, IGrid>();
    private static final Map<String, IGridNode> ENDPOINT_NODES = new HashMap<String, IGridNode>();
    private static final Map<IGrid, Set<UUID>> CONTROLLER_NETWORKS = new IdentityHashMap<IGrid, Set<UUID>>();
    private static final Map<UUID, IGrid> CONTROLLER_GRIDS = new HashMap<UUID, IGrid>();

    public static boolean hasMultipleWirelessControllers(Iterable<? extends TileController> controllers) {
        int found = 0;
        if (controllers != null) for (TileController controller : controllers) {
            if (controller instanceof TileWirelessController && ++found > 1) return true;
        }
        return false;
    }

    public static void onControllerChanged(TileWirelessController controller) {
        requestControllerRefresh(controller);
    }

    public static void requestControllerRefresh(TileController controller) {
        if (isServer(controller)) DIRTY_CONTROLLERS.add(controller);
    }

    public static void onGridNodeChanged(IGridNode node) {
        if (node == null) return;
        IGrid previousGrid = null;
        String endpointKey = NODE_ENDPOINTS.get(node);
        WirelessRuntimeEndpoint endpoint = endpointKey == null ? null : ENDPOINTS.get(endpointKey);
        if (endpoint != null) {
            previousGrid = ENDPOINT_GRIDS.get(endpointKey);
            reindexEndpoint(endpoint);
            wakeEndpoint(endpointKey);
        }
        IGrid grid = node.getGrid();
        if (previousGrid != null) requestGridRefresh(previousGrid, true);
        if (grid != null) requestGridRefresh(grid, true);
        if (node.getMachine() instanceof TileWirelessController) {
            requestControllerRefresh((TileWirelessController) node.getMachine());
        }
    }

    public static void onGridConnectionChanged(IGridNode first, IGridNode second) {
        requestEndpointNode(first);
        requestEndpointNode(second);
        if (first != null) {
            if (first.getGrid() != null) requestGridRefresh(first.getGrid(), true);
            if (first.getMachine() instanceof TileWirelessController) {
                requestControllerRefresh((TileWirelessController) first.getMachine());
            }
        }
        if (second != null) {
            if (second.getGrid() != null) requestGridRefresh(second.getGrid(), true);
            if (second.getMachine() instanceof TileWirelessController) {
                requestControllerRefresh((TileWirelessController) second.getMachine());
            }
        }
    }

    public static void onGridPathChanged(IGrid grid) {
        if (grid != null) requestGridRefresh(grid, true);
    }

    private static void requestEndpointNode(IGridNode node) {
        if (node == null) return;
        String endpointKey = NODE_ENDPOINTS.get(node);
        WirelessRuntimeEndpoint endpoint = endpointKey == null ? null : ENDPOINTS.get(endpointKey);
        if (endpoint == null) return;
        reindexEndpoint(endpoint);
        wakeEndpoint(endpointKey);
    }

    private static void requestGridRefresh(IGrid grid, boolean wakeRetries) {
        Set<String> endpointKeys = GRID_ENDPOINTS.get(grid);
        if (endpointKeys != null) {
            for (String key : new ArrayList<String>(endpointKeys)) {
                WirelessRuntimeEndpoint endpoint = ENDPOINTS.get(key);
                if (endpoint != null) {
                    reindexEndpoint(endpoint);
                    if (wakeRetries) wakeEndpoint(key);
                    else requestNetwork(endpoint.getWirelessNetworkId());
                }
            }
        }
        for (IGridNode node : grid.getMachines(TileController.class)) {
            if (!(node.getMachine() instanceof TileWirelessController)) continue;
            TileWirelessController controller = (TileWirelessController) node.getMachine();
            indexControllerNetwork(controller);
            if (wakeRetries) wakeNetwork(controller.getNetworkId());
            else requestNetwork(controller.getNetworkId());
        }
        Set<UUID> controllerNetworks = CONTROLLER_NETWORKS.get(grid);
        if (controllerNetworks != null) {
            for (UUID networkId : new ArrayList<UUID>(controllerNetworks)) {
                if (wakeRetries) wakeNetwork(networkId);
                else requestNetwork(networkId);
            }
        }
    }

    private static void unindexControllerNetwork(UUID networkId) {
        IGrid grid = CONTROLLER_GRIDS.remove(networkId);
        if (grid == null) return;
        Set<UUID> networkIds = CONTROLLER_NETWORKS.get(grid);
        if (networkIds == null) return;
        networkIds.remove(networkId);
        if (networkIds.isEmpty()) CONTROLLER_NETWORKS.remove(grid);
    }

    private static void indexControllerNetwork(TileWirelessController controller) {
        UUID networkId = controller.getNetworkId();
        unindexControllerNetwork(networkId);
        IGridNode node = controller.getProxy() == null ? null : controller.getProxy().getNode();
        IGrid grid = node == null ? null : node.getGrid();
        if (grid == null) return;
        CONTROLLER_GRIDS.put(networkId, grid);
        Set<UUID> networkIds = CONTROLLER_NETWORKS.get(grid);
        if (networkIds == null) {
            networkIds = new LinkedHashSet<UUID>();
            CONTROLLER_NETWORKS.put(grid, networkIds);
        }
        networkIds.add(networkId);
    }

    private static void unindexEndpoint(String key) {
        UUID oldNetwork = ENDPOINT_NETWORKS.remove(key);
        if (oldNetwork != null) {
            Set<String> keys = NETWORK_ENDPOINTS.get(oldNetwork);
            if (keys != null) {
                keys.remove(key);
                if (keys.isEmpty()) NETWORK_ENDPOINTS.remove(oldNetwork);
            }
        }
        IGrid oldGrid = ENDPOINT_GRIDS.remove(key);
        if (oldGrid != null) {
            Set<String> keys = GRID_ENDPOINTS.get(oldGrid);
            if (keys != null) {
                keys.remove(key);
                if (keys.isEmpty()) GRID_ENDPOINTS.remove(oldGrid);
            }
        }
        IGridNode oldNode = ENDPOINT_NODES.remove(key);
        if (oldNode != null && key.equals(NODE_ENDPOINTS.get(oldNode))) NODE_ENDPOINTS.remove(oldNode);
    }

    private static void indexEndpoint(WirelessRuntimeEndpoint endpoint) {
        String key = endpoint.getWirelessEndpointKey();
        UUID networkId = endpoint.getWirelessNetworkId();
        IGridNode node = endpoint.getWirelessGridNode();
        IGrid grid = node == null ? null : node.getGrid();
        if (networkId != null) ENDPOINT_NETWORKS.put(key, networkId);
        if (networkId != null) {
            Set<String> keys = NETWORK_ENDPOINTS.get(networkId);
            if (keys == null) {
                keys = new LinkedHashSet<String>();
                NETWORK_ENDPOINTS.put(networkId, keys);
            }
            keys.add(key);
        }
        if (node != null) {
            ENDPOINT_NODES.put(key, node);
            NODE_ENDPOINTS.put(node, key);
        }
        if (grid != null && networkId != null) {
            ENDPOINT_GRIDS.put(key, grid);
            Set<String> keys = GRID_ENDPOINTS.get(grid);
            if (keys == null) {
                keys = new LinkedHashSet<String>();
                GRID_ENDPOINTS.put(grid, keys);
            }
            keys.add(key);
        }
    }

    private static void reindexEndpoint(WirelessRuntimeEndpoint endpoint) {
        String key = endpoint.getWirelessEndpointKey();
        UUID oldNetwork = ENDPOINT_NETWORKS.get(key);
        IGrid oldGrid = ENDPOINT_GRIDS.get(key);
        IGridNode oldNode = ENDPOINT_NODES.get(key);
        IGridNode node = endpoint.getWirelessGridNode();
        IGrid grid = node == null ? null : node.getGrid();
        UUID network = endpoint.getWirelessNetworkId();
        if ((oldNetwork == null ? network == null : oldNetwork.equals(network))
            && oldGrid == grid && oldNode == node) return;
        unindexEndpoint(key);
        indexEndpoint(endpoint);
    }

    private static void requestNetwork(UUID networkId) {
        if (networkId == null) return;
        DIRTY_NETWORKS.add(networkId);
    }

    private static void wakeNetwork(UUID networkId) {
        if (networkId == null) return;
        SCHEDULER.wakeNetwork(networkId);
        DIRTY_NETWORKS.add(networkId);
    }

    private static void wakeEndpoint(String key) {
        if (key == null) return;
        SCHEDULER.forget(key);
        requestNetwork(ENDPOINT_NETWORKS.get(key));
    }

    private static void refreshControllerGroup(List<TileController> group) {
        if (group.isEmpty()) return;
        TileWirelessController wireless = null;
        int count = 0;
        for (TileController tile : group) if (tile instanceof TileWirelessController) { wireless = (TileWirelessController) tile; count++; }
        if (wireless == null) return;
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(wireless.getWorld());
        boolean conflict = count != 1 || hasControllerConflict(wireless);
        int capacity = conflict ? 0 : scanCapacity(group);
        for (TileController tile : group) {
            if (!(tile instanceof TileWirelessController)) continue;
            TileWirelessController member = (TileWirelessController) tile;
            WirelessNetworkRecord record = data.getOrCreate(member.getNetworkId());
            record.setAnchor(member.getWorld().provider.getDimension(),
                member.getPos().getX(), member.getPos().getY(), member.getPos().getZ());
            record.setTotalChannels(capacity);
            record.setOnline(!conflict);
            indexControllerNetwork(member);
            wakeNetwork(member.getNetworkId());
        }
        data.markDirty();
    }

    public static void onControllerRemoved(TileWirelessController controller) {
        if (!isServer(controller)) return;
        Set<TileWirelessController> neighbours = new HashSet<TileWirelessController>();
        for (EnumFacing side : EnumFacing.values()) {
            BlockPos adjacent = controller.getPos().offset(side);
            if (!controller.getWorld().isBlockLoaded(adjacent)) continue;
            TileEntity tile = controller.getWorld().getTileEntity(adjacent);
            if (tile instanceof TileController) {
                for (TileController member : collectControllersFrom((TileController) tile)) {
                    if (member instanceof TileWirelessController) neighbours.add((TileWirelessController) member);
                }
            }
        }
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(controller.getWorld());
        data.remove(controller.getNetworkId());
        data.markDirty();
        unindexControllerNetwork(controller.getNetworkId());
        wakeNetwork(controller.getNetworkId());
        for (TileWirelessController neighbour : neighbours) onControllerChanged(neighbour);
    }

    public static void onControllerUnloaded(TileController controller) {
        if (!isServer(controller)) return;
        IGridNode controllerNode = controller.getGridNode(appeng.api.util.AEPartLocation.INTERNAL);
        IGrid grid = controllerNode == null ? null : controllerNode.getGrid();
        if (grid != null) {
            for (IGridNode node : grid.getMachines(TileController.class)) {
                if (!(node.getMachine() instanceof TileWirelessController)) continue;
                TileWirelessController wireless = (TileWirelessController) node.getMachine();
                if (wireless == controller) {
                    WirelessNetworkRecord record = WirelessNetworkSavedData.get(controller.getWorld()).get(wireless.getNetworkId());
                    if (record != null) {
                        record.setOnline(false);
                        record.setTotalChannels(0);
                        WirelessNetworkSavedData.get(controller.getWorld()).markDirty();
                    }
                    unindexControllerNetwork(wireless.getNetworkId());
                } else {
                    DIRTY_CONTROLLERS.add(wireless);
                }
                wakeNetwork(wireless.getNetworkId());
            }
        }
        List<TileController> group = collectControllersFrom(controller);
        for (TileController member : group) {
            if (!(member instanceof TileWirelessController)) continue;
            TileWirelessController wireless = (TileWirelessController) member;
            UUID networkId = wireless.getNetworkId();
            if (member == controller) {
                WirelessNetworkRecord record = WirelessNetworkSavedData.get(controller.getWorld()).get(networkId);
                if (record != null) {
                    record.setOnline(false);
                    record.setTotalChannels(0);
                    WirelessNetworkSavedData.get(controller.getWorld()).markDirty();
                }
                unindexControllerNetwork(networkId);
            } else if (grid == null) {
                DIRTY_CONTROLLERS.add(member);
                wakeNetwork(networkId);
            }
        }
    }

    public static String getNetworkName(TileWirelessController controller) {
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(controller.getWorld());
        WirelessNetworkRecord record = data.getOrCreate(controller.getNetworkId());
        return record.getName();
    }

    public static WirelessNetworkRecord getRecord(TileWirelessController controller) {
        if (controller == null || controller.getWorld() == null) return null;
        return WirelessNetworkSavedData.get(controller.getWorld()).get(controller.getNetworkId());
    }

    public static void setNetworkName(TileWirelessController controller, String name) {
        if (!isServer(controller)) return;
        WirelessNetworkSavedData.get(controller.getWorld()).getOrCreate(controller.getNetworkId()).setName(name);
        WirelessNetworkSavedData.get(controller.getWorld()).markDirty();
    }
    public static boolean setNetworkName(TileWirelessController controller, String name, EntityPlayer player) {
        if (!isServer(controller) || player == null || !hasPermission(controller, player)) return false;
        setNetworkName(controller, name);
        return true;
    }

    public static boolean hasPermission(TileWirelessController controller, EntityPlayer player) {
        if (controller == null || player == null) return false;
        int playerId = WorldData.instance().playerData().getPlayerID(player.getGameProfile());
        return getSecurity(controller).hasPermission(playerId);
    }

    public static boolean bindConnector(TileWirelessConnector connector,
        UUID networkId, EntityPlayer player) {
        return bindEndpoint(connector, networkId, player);
    }

    public static boolean bindEndpoint(WirelessRuntimeEndpoint endpoint,
        UUID networkId, EntityPlayer player) {
        if (endpoint == null || networkId == null || player == null) return false;
        if (endpoint.getWirelessNetworkId() != null && !canModifyEndpoint(endpoint, player)) return false;
        World world = endpoint.getWirelessEndpointWorld();
        if (world == null || world.isRemote) return false;
        WirelessNetworkRecord record = WirelessNetworkSavedData.get(world).get(networkId);
        TileWirelessController controller = findController(record);
        if (record == null || !record.isOnline() || controller == null
            || !hasPermission(controller, player)) return false;
        endpoint.bindWirelessNetwork(networkId, player.getUniqueID());
        SCHEDULER.forget(endpoint.getWirelessEndpointKey());
        registerEndpoint(endpoint);
        return true;
    }


    public static boolean bindEndpointPersisted(WirelessRuntimeEndpoint endpoint,
        UUID networkId, EntityPlayer player) {
        if (endpoint == null || networkId == null || player == null) {
            ae_wireless_nexus.LOGGER.info("Persisted wireless bind rejected: missing endpoint/network/player");
            return false;
        }
        World world = endpoint.getWirelessEndpointWorld();
        if (world == null || world.isRemote) {
            ae_wireless_nexus.LOGGER.info("Persisted wireless bind rejected: invalid world (remote={})",
                world != null && world.isRemote);
            return false;
        }
        if (endpoint.getWirelessNetworkId() != null && !canModifyEndpoint(endpoint, player)) {
            ae_wireless_nexus.LOGGER.info("Persisted wireless bind rejected: player {} cannot modify endpoint {}",
                player.getName(), endpoint.getWirelessEndpointKey());
            return false;
        }
        WirelessNetworkRecord record = WirelessNetworkSavedData.get(world).get(networkId);
        if (record == null) {
            ae_wireless_nexus.LOGGER.info("Persisted wireless bind rejected: network {} not found in dimension {}",
                networkId, world.provider.getDimension());
            return false;
        }
        TileWirelessController controller = findController(record);
        if (controller == null || !hasPermission(controller, player)) {
            ae_wireless_nexus.LOGGER.info("Persisted wireless bind rejected: network {} is unavailable or player {} lacks permission",
                networkId, player.getName());
            return false;
        }
        endpoint.bindWirelessNetwork(networkId, player.getUniqueID());
        SCHEDULER.forget(endpoint.getWirelessEndpointKey());
        registerEndpoint(endpoint);
        return true;
    }

    public static boolean canModifyEndpoint(WirelessRuntimeEndpoint endpoint,
        EntityPlayer player) {
        if (endpoint == null || player == null) return false;
        int playerId = WorldData.instance().playerData().getPlayerID(player.getGameProfile());
        if (playerId >= 0 && playerId == endpoint.getWirelessBindingPlayerId()) return true;
        World world = endpoint.getWirelessEndpointWorld();
        UUID networkId = endpoint.getWirelessNetworkId();
        if (world == null || networkId == null) return false;
        WirelessNetworkRecord record = WirelessNetworkSavedData.get(world).get(networkId);
        TileWirelessController controller = findController(record);
        return controller != null && hasPermission(controller, player);
    }

    public static void registerConnector(TileWirelessConnector connector) {
        registerEndpoint(connector);
    }

    public static void unregisterConnector(TileWirelessConnector connector) {
        unregisterEndpoint(connector);
    }

    public static void registerEndpoint(WirelessRuntimeEndpoint endpoint) {
        if (endpoint == null || endpoint.getWirelessEndpointWorld() == null
            || endpoint.getWirelessEndpointWorld().isRemote || !endpoint.isWirelessEndpointValid()) return;
        String key = endpoint.getWirelessEndpointKey();
        WirelessRuntimeEndpoint previous = ENDPOINTS.get(key);
        UUID previousNetwork = ENDPOINT_NETWORKS.get(key);
        IGridNode previousNode = ENDPOINT_NODES.get(key);
        if (previous != null && previous != endpoint) {
            unindexEndpoint(key);
            previous.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
        }
        ENDPOINTS.put(key, endpoint);
        reindexEndpoint(endpoint);
        UUID currentNetwork = endpoint.getWirelessNetworkId();
        boolean changed = previous != endpoint || previousNode != endpoint.getWirelessGridNode()
            || (previousNetwork == null ? currentNetwork != null : !previousNetwork.equals(currentNetwork));
        if (previousNetwork != null && !previousNetwork.equals(currentNetwork)) {
            SCHEDULER.forget(key);
            wakeNetwork(previousNetwork);
        }
        if (changed) wakeNetwork(currentNetwork);
        else requestNetwork(currentNetwork);
    }

    public static void unregisterEndpoint(WirelessRuntimeEndpoint endpoint) {
        if (endpoint == null) return;
        String key = endpoint.getWirelessEndpointKey();
        UUID networkId = ENDPOINT_NETWORKS.get(key);
        if (ENDPOINTS.remove(key, endpoint)) unindexEndpoint(key);
        SCHEDULER.forget(key);
        endpoint.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
        wakeNetwork(networkId);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        SCHEDULER.advanceTick();
        Set<TileController> refreshed = Collections.newSetFromMap(new IdentityHashMap<TileController, Boolean>());
        List<TileController> pending = new ArrayList<TileController>(DIRTY_CONTROLLERS);
        DIRTY_CONTROLLERS.clear();
        for (TileController controller : pending) {
            if (refreshed.contains(controller) || !isServer(controller) || controller.isInvalid()
                || !controller.getWorld().isBlockLoaded(controller.getPos())) continue;
            List<TileController> group = collectControllersFrom(controller);
            refreshed.addAll(group);
            refreshControllerGroup(group);
        }
        Set<UUID> networks = new LinkedHashSet<UUID>();
        networks.addAll(DIRTY_NETWORKS);
        DIRTY_NETWORKS.clear();
        networks.addAll(SCHEDULER.getDueNetworks());
        if (networks.isEmpty()) return;
        World world = DimensionManager.getWorld(0);
        if (world == null) {
            World[] worlds = DimensionManager.getWorlds();
            if (worlds.length == 0) return;
            world = worlds[0];
        }
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(world);
        for (UUID networkId : networks) allocateNetwork(data, networkId);
    }

    private static void allocateNetwork(WirelessNetworkSavedData data, UUID networkId) {
        WirelessNetworkRecord record = data.get(networkId);
        Set<String> endpointKeys = NETWORK_ENDPOINTS.get(networkId);
        List<WirelessRuntimeEndpoint> endpoints = new ArrayList<WirelessRuntimeEndpoint>();
        if (endpointKeys != null) {
            for (String key : new ArrayList<String>(endpointKeys)) {
                WirelessRuntimeEndpoint endpoint = ENDPOINTS.get(key);
                if (endpoint != null) endpoints.add(endpoint);
            }
        }
        for (WirelessRuntimeEndpoint endpoint : new ArrayList<WirelessRuntimeEndpoint>(endpoints)) {
            if (!endpoint.isWirelessEndpointValid()) {
                unregisterEndpoint(endpoint);
                endpoints.remove(endpoint);
            }
        }
        Collections.sort(endpoints, new Comparator<WirelessRuntimeEndpoint>() {
            @Override
            public int compare(WirelessRuntimeEndpoint a, WirelessRuntimeEndpoint b) {
                int priority = Integer.compare(b.getWirelessPriority(), a.getWirelessPriority());
                return priority != 0 ? priority : a.getWirelessEndpointKey().compareTo(b.getWirelessEndpointKey());
            }
        });
        if (record == null) {
            for (WirelessRuntimeEndpoint endpoint : endpoints) {
                endpoint.setWirelessLease(WirelessLeaseStatus.TARGET_OFFLINE, null);
                SCHEDULER.forget(endpoint.getWirelessEndpointKey());
            }
            return;
        }
        record.setAllocatedChannels(0);
        TileWirelessController target = findController(record);
        if (target == null) {
            for (WirelessRuntimeEndpoint endpoint : endpoints) {
                endpoint.setWirelessLease(WirelessLeaseStatus.TARGET_OFFLINE, null);
                SCHEDULER.forget(endpoint.getWirelessEndpointKey());
            }
            data.markDirty();
            return;
        }

        IGridNode targetNode = target.getProxy() == null ? null : target.getProxy().getNode();
        for (WirelessRuntimeEndpoint endpoint : endpoints) {
            String key = endpoint.getWirelessEndpointKey();
            if (!endpoint.isWirelessEndpointValid()) {
                unregisterEndpoint(endpoint);
                continue;
            }
            if (!networkId.equals(endpoint.getWirelessNetworkId())) {
                UUID updatedNetwork = endpoint.getWirelessNetworkId();
                reindexEndpoint(endpoint);
                SCHEDULER.forget(key);
                requestNetwork(updatedNetwork);
                continue;
            }
            IGridNode sourceNode = endpoint.getWirelessGridNode();
            IGrid sourceGrid = sourceNode == null ? null : sourceNode.getGrid();
            IGrid targetGrid = targetNode == null ? null : targetNode.getGrid();
            WirelessNetworkSecurity security = WirelessNetworkSecurity.read(targetGrid, sourceGrid);
            if (!security.hasPermission(endpoint.getWirelessBindingPlayerId())) {
                endpoint.setWirelessLease(WirelessLeaseStatus.NO_PERMISSION, null);
                SCHEDULER.forget(key);
                continue;
            }

            int requested = Math.max(0, Math.min(32, endpoint.getRequestedWirelessChannels()));
            if (record.getAllocatedChannels() + requested > record.getTotalChannels()) {
                endpoint.setWirelessLease(WirelessLeaseStatus.CAPACITY_EXHAUSTED, null);
                SCHEDULER.forget(key);
                continue;
            }

            if (!WirelessGridConnections.canConnect(sourceNode, target)) {
                endpoint.setWirelessLease(WirelessLeaseStatus.CONNECTING, target);
                SCHEDULER.block(key, endpoint, targetNode, networkId);
                continue;
            }

            if (WirelessGridConnections.isConnected(endpoint.getWirelessConnection(), sourceNode, targetNode)) {
                SCHEDULER.forget(key);
                record.setAllocatedChannels(record.getAllocatedChannels() + requested);
                continue;
            }

            if (!SCHEDULER.canAttempt(key, endpoint, targetNode)) {
                endpoint.setWirelessLease(WirelessLeaseStatus.CONNECTING, null);
                continue;
            }
            endpoint.setWirelessLease(WirelessLeaseStatus.CONNECTING, target);
            if (WirelessGridConnections.isConnected(endpoint.getWirelessConnection(),
                endpoint.getWirelessGridNode(), targetNode)) {
                SCHEDULER.forget(key);
                record.setAllocatedChannels(record.getAllocatedChannels() + requested);
            } else {
                SCHEDULER.failed(key, endpoint, targetNode, networkId);
            }
        }
        data.markDirty();
    }

    public static void clearRuntime() {
        for (WirelessRuntimeEndpoint connector : new ArrayList<WirelessRuntimeEndpoint>(ENDPOINTS.values())) {
            connector.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
        }
        ENDPOINTS.clear();
        DIRTY_CONTROLLERS.clear();
        DIRTY_NETWORKS.clear();
        NETWORK_ENDPOINTS.clear();
        GRID_ENDPOINTS.clear();
        NODE_ENDPOINTS.clear();
        ENDPOINT_NETWORKS.clear();
        ENDPOINT_GRIDS.clear();
        ENDPOINT_NODES.clear();
        CONTROLLER_NETWORKS.clear();
        CONTROLLER_GRIDS.clear();
        SCHEDULER.clear();
    }

    public static void refreshRuntime(World world) {
        if (world == null || world.isRemote) return;
        for (WirelessNetworkRecord record : WirelessNetworkSavedData.get(world).records()) {
            wakeNetwork(record.getId());
        }
    }

    private static WirelessNetworkSecurity getSecurity(TileWirelessController controller) {
        if (controller == null || controller.getProxy() == null) return WirelessNetworkSecurity.read(null);
        try {
            return WirelessNetworkSecurity.read(controller.getProxy().getGrid());
        } catch (GridAccessException ex) {
            return WirelessNetworkSecurity.read(null);
        }
    }

    private static TileWirelessController findController(WirelessNetworkRecord record) {
        if (record == null || !record.isOnline()) return null;
        World world = DimensionManager.getWorld(record.getDimension());
        if (world == null) return null;
        BlockPos position = new BlockPos(record.getX(), record.getY(), record.getZ());
        if (!world.isBlockLoaded(position)) return null;
        TileEntity tile = world.getTileEntity(position);
        return tile instanceof TileWirelessController ? (TileWirelessController) tile : null;
    }

    public static List<WirelessNetworkRecord> getVisibleNetworks(World world, EntityPlayer player) {
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(world);
        List<WirelessNetworkRecord> result = new ArrayList<WirelessNetworkRecord>();
        for (WirelessNetworkRecord record : data.records()) {
            TileWirelessController controller = findController(record);
            if (controller != null && hasPermission(controller, player)) result.add(record);
        }
        Collections.sort(result, new Comparator<WirelessNetworkRecord>() {
            @Override
            public int compare(WirelessNetworkRecord a, WirelessNetworkRecord b) {
                int result = a.getName().compareTo(b.getName());
                return result == 0 ? a.getId().toString().compareTo(b.getId().toString()) : result;
            }
        });
        return result;
    }

    public static int scanCapacity(TileWirelessController controller) {
        return scanCapacity(collectControllers(controller));
    }

    private static int scanCapacity(List<TileController> group) {
        Set<BlockPos> positions = new HashSet<BlockPos>();
        for (TileController tile : group) positions.add(tile.getPos());
        int exposedFaces = 0;
        for (TileController tile : group) for (EnumFacing side : EnumFacing.values()) {
            if (side == EnumFacing.DOWN || side == EnumFacing.UP || side.getAxis().isHorizontal()) {
                BlockPos adjacent = tile.getPos().offset(side);
                if (!positions.contains(adjacent) && tile.getWorld().isBlockLoaded(adjacent)
                    && !(tile.getWorld().getTileEntity(adjacent) instanceof IGridHost)) exposedFaces++;
            }
        }
        return exposedFaces * Math.max(1, WirelessConfig.channelsPerExposedFace);
    }

    public static List<TileController> collectControllers(TileWirelessController origin) {
        if (origin == null || origin.getWorld() == null) return Collections.emptyList();
        return collectControllersFrom(origin);
    }

    private static List<TileController> collectControllersFrom(TileController origin) {
        if (origin == null || origin.getWorld() == null) return Collections.emptyList();
        List<TileController> result = new ArrayList<TileController>();
        Queue<BlockPos> queue = new ArrayDeque<BlockPos>();
        Set<BlockPos> visited = new HashSet<BlockPos>();
        queue.add(origin.getPos());
        while (!queue.isEmpty() && result.size() < 343) {
            BlockPos pos = queue.remove();
            if (!visited.add(pos)) continue;
            if (!origin.getWorld().isBlockLoaded(pos)) continue;
            TileEntity tile = origin.getWorld().getTileEntity(pos);
            if (!(tile instanceof TileController) || tile.isInvalid()) continue;
            result.add((TileController) tile);
            for (EnumFacing side : EnumFacing.values()) queue.add(pos.offset(side));
        }
        return result;
    }

    private static boolean hasControllerConflict(TileWirelessController controller) {
        try { return controller.getProxy().getPath().getControllerState() == ControllerState.CONTROLLER_CONFLICT; }
        catch (GridAccessException ex) { return false; }
    }

    private static boolean isServer(TileController tile) {
        return tile != null && tile.getWorld() != null && !tile.getWorld().isRemote;
    }

}
