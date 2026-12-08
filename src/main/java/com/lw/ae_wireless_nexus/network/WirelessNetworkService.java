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
import java.util.Objects;

import ae2.api.networking.IGrid;
import ae2.api.networking.IGridNode;
import com.lw.ae_wireless_nexus.Tags;
import com.lw.ae_wireless_nexus.api.WirelessEndpointState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import ae2.api.features.IPlayerRegistry;
import ae2.api.networking.GridHelper;
import ae2.api.networking.pathing.ControllerState;
import ae2.tile.networking.TileController;
import ae2.util.Platform;
import net.minecraft.item.ItemStack;
import net.minecraft.world.WorldServer;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import com.lw.ae_wireless_nexus.tile.TileWirelessConnector;
import com.lw.ae_wireless_nexus.config.WirelessConfig;
import com.lw.ae_wireless_nexus.ae_wireless_nexus;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

@Mod.EventBusSubscriber(modid = Tags.MOD_ID)
public final class WirelessNetworkService {
    public static final int CHANNELS_PER_EXPOSED_FACE = 32;
    private WirelessNetworkService() {}
    private static final Map<String, WirelessRuntimeEndpoint> ENDPOINTS = new HashMap<String, WirelessRuntimeEndpoint>();
    private static final Map<WirelessNetworkSavedData, World> PENDING_ALLOCATIONS = new IdentityHashMap<>();
    private static final Map<WirelessRuntimeEndpoint, EndpointRuntimeState> ENDPOINT_STATES = new IdentityHashMap<>();
    private static final Set<UUID> CONFLICTED_STRUCTURES = new HashSet<>();
    private static final int REFRESH_INTERVAL_TICKS = 20;
    private static final int MAX_RETRY_INTERVAL_TICKS = 200;
    private static long runtimeTicks;
    private static boolean clearingRuntime;

    public static boolean hasMultipleWirelessControllers(Iterable<? extends TileController> controllers) {
        int found = 0;
        if (controllers != null) for (TileController controller : controllers) {
            if (controller instanceof TileWirelessController && ++found > 1) return true;
        }
        return false;
    }

    public static void onControllerChanged(TileWirelessController controller) {
        if (!isLoadedController(controller)) return;
        List<TileController> group = collectControllers(controller);
        if (group.isEmpty()) return;
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(controller.getWorld());
        updateControllerGroup(group, data);
        requestAllocation(controller.getWorld());
    }

    public static void onControllerStateChanged(TileWirelessController controller) {
        if (!isLoadedController(controller)) return;
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(controller.getWorld());
        WirelessNetworkRecord record = data.get(controller.getNetworkId());
        if (record == null) return;
        boolean online = !CONFLICTED_STRUCTURES.contains(record.getId()) && !hasControllerConflict(controller)
            && controller.getMainNode().isReady() && controller.getMainNode().isPowered();
        if (record.isOnline() != online) {
            record.setOnline(online);
            data.markDirty();
            requestAllocation(controller.getWorld());
        }
    }

    private static void updateControllerGroup(List<TileController> group, WirelessNetworkSavedData data) {
        List<TileWirelessController> wirelessControllers = new ArrayList<>();
        for (TileController tile : group) {
            if (tile instanceof TileWirelessController wireless) {
                wirelessControllers.add(wireless);
            }
        }
        boolean conflict = wirelessControllers.size() != 1;
        int capacity = conflict ? 0 : scanCapacity(group);
        for (TileWirelessController wireless : wirelessControllers) {
            if (conflict) CONFLICTED_STRUCTURES.add(wireless.getNetworkId());
            else CONFLICTED_STRUCTURES.remove(wireless.getNetworkId());
            WirelessNetworkRecord record = data.getOrCreate(wireless.getNetworkId());
            record.setAnchor(
                wireless.getWorld().provider.getDimension(),
                wireless.getPos().getX(), wireless.getPos().getY(), wireless.getPos().getZ());
            record.setTotalChannels(capacity);
            record.setOnline(!conflict && !hasControllerConflict(wireless)
                && wireless.getMainNode().isReady() && wireless.getMainNode().isPowered());
        }
        if (!wirelessControllers.isEmpty()) data.markDirty();
    }

    public static void onControllerRemoved(TileWirelessController controller) {
        if (!isServer(controller)) return;
        World world = controller.getWorld();
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(world);
        data.remove(controller.getNetworkId());
        CONFLICTED_STRUCTURES.remove(controller.getNetworkId());
        Set<BlockPos> updated = new HashSet<>();
        for (EnumFacing side : EnumFacing.values()) {
            BlockPos adjacent = controller.getPos().offset(side);
            if (!world.isBlockLoaded(adjacent) || updated.contains(adjacent)) continue;
            TileEntity tile = world.getTileEntity(adjacent);
            if (tile instanceof TileController neighbour && !neighbour.isInvalid()) {
                List<TileController> group = collectControllersFrom(neighbour, controller.getPos());
                for (TileController member : group) updated.add(member.getPos());
                updateControllerGroup(group, data);
            }
        }
        requestAllocation(world);
    }

    public static void onControllerUnloaded(TileWirelessController controller) {
        if (!isServer(controller)) return;
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(controller.getWorld());
        WirelessNetworkRecord record = data.get(controller.getNetworkId());
        if (record != null) {
            record.setOnline(false);
            record.setTotalChannels(0);
            data.markDirty();
        }
        requestAllocation(controller.getWorld());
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
        if (!isLoadedController(controller) || player == null
            || player.getServer() != controller.getWorld().getMinecraftServer()) return false;
        WorldServer world = (WorldServer) controller.getWorld();
        EntityPlayer actor = player.world == world
            ? player
            : Platform.getFakeEntityPlayer(world, player.getUniqueID());
        return world.isBlockModifiable(actor, controller.getPos())
            && actor.canPlayerEdit(controller.getPos(), EnumFacing.UP, ItemStack.EMPTY);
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
        TileWirelessController controller = findController(record, false);
        if (controller != null && !hasPermission(controller, player)) {
            ae_wireless_nexus.LOGGER.info("Persisted wireless bind rejected: player {} lacks permission for {}",
                player.getName(), networkId);
            return false;
        }
        endpoint.bindWirelessNetwork(networkId, player.getUniqueID());
        registerEndpoint(endpoint);
        return true;
    }

    public static boolean canModifyEndpoint(WirelessRuntimeEndpoint endpoint,
        EntityPlayer player) {
        if (endpoint == null || player == null) return false;
        IPlayerRegistry registry = IPlayerRegistry.getMapping(player.world);
        int playerId = registry == null ? -1 : registry.getPlayerId(player.getGameProfile());
        if (playerId >= 0 && playerId == endpoint.getWirelessBindingPlayerId()) return true;
        World world = endpoint.getWirelessEndpointWorld();
        UUID networkId = endpoint.getWirelessNetworkId();
        if (world == null || networkId == null) return false;
        WirelessNetworkRecord record = WirelessNetworkSavedData.get(world).get(networkId);
        TileWirelessController controller = findController(record, false);
        return controller != null && hasPermission(controller, player);
    }

    public static void registerConnector(TileWirelessConnector connector) {
        registerEndpoint(connector);
    }

    public static void unregisterConnector(TileWirelessConnector connector) {
        unregisterEndpoint(connector);
    }

    public static void registerEndpoint(WirelessRuntimeEndpoint endpoint) {
        if (clearingRuntime || endpoint == null || endpoint.getWirelessEndpointWorld() == null
            || endpoint.getWirelessEndpointWorld().isRemote || !endpoint.isWirelessEndpointValid()) return;
        WirelessRuntimeEndpoint previous = ENDPOINTS.put(endpoint.getWirelessEndpointKey(), endpoint);
        if (previous != null && previous != endpoint) {
            ENDPOINT_STATES.remove(previous);
            previous.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
        }
        EndpointRuntimeState state = ENDPOINT_STATES.computeIfAbsent(endpoint, key -> new EndpointRuntimeState());
        boolean changed = state.updateRegistration(endpoint);
        if (previous != endpoint || changed) {
            if (previous != null || endpoint.getWirelessNetworkId() != null) {
                requestAllocation(endpoint.getWirelessEndpointWorld());
            }
        }
    }

    public static void unregisterEndpoint(WirelessRuntimeEndpoint endpoint) {
        if (endpoint == null) return;
        boolean removed = ENDPOINTS.remove(endpoint.getWirelessEndpointKey(), endpoint);
        ENDPOINT_STATES.remove(endpoint);
        endpoint.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
        if (removed) requestAllocation(endpoint.getWirelessEndpointWorld());
    }

    private static void requestAllocation(World world) {
        if (clearingRuntime || world == null || world.isRemote) return;
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(world);
        PENDING_ALLOCATIONS.put(data, world);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || clearingRuntime) return;
        runtimeTicks++;
        // Poll demand, permissions and destroyed AE2 edges once per server, independently of endpoint count/dimensions.
        if (runtimeTicks % REFRESH_INTERVAL_TICKS == 0 && !ENDPOINTS.isEmpty()) {
            for (World world : DimensionManager.getWorlds()) requestAllocation(world);
        }
        Map<WirelessNetworkSavedData, World> pending = new IdentityHashMap<>(PENDING_ALLOCATIONS);
        PENDING_ALLOCATIONS.clear();
        // Grid callbacks may enqueue work. Leave it for the next tick, outside AE2's current mutation.
        pending.forEach(WirelessNetworkService::allocateNow);
    }

    private static void allocateNow(WirelessNetworkSavedData data, World world) {
        for (WirelessNetworkRecord record : data.records()) record.setAllocatedChannels(0);
        List<WirelessRuntimeEndpoint> connectors = new ArrayList<WirelessRuntimeEndpoint>(ENDPOINTS.values());
        Collections.sort(connectors, new Comparator<WirelessRuntimeEndpoint>() {
            @Override
            public int compare(WirelessRuntimeEndpoint a, WirelessRuntimeEndpoint b) {
                int priority = Integer.compare(b.getWirelessPriority(), a.getWirelessPriority());
                return priority != 0 ? priority : a.getWirelessEndpointKey().compareTo(b.getWirelessEndpointKey());
            }
        });
        for (WirelessRuntimeEndpoint connector : connectors) {
            if (ENDPOINTS.get(connector.getWirelessEndpointKey()) != connector) continue;
            World endpointWorld = connector.getWirelessEndpointWorld();
            var location = connector.getWirelessEndpointLocation();
            if (!connector.isWirelessEndpointValid() || endpointWorld == null || endpointWorld.isRemote
                || endpointWorld.getMinecraftServer() != world.getMinecraftServer()
                || DimensionManager.getWorld(endpointWorld.provider.getDimension()) != endpointWorld
                || location == null || !endpointWorld.isBlockLoaded(location.getBlockPos())) {
                if (ENDPOINTS.remove(connector.getWirelessEndpointKey(), connector)) {
                    ENDPOINT_STATES.remove(connector);
                    connector.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
                }
                continue;
            }
            if (WirelessNetworkSavedData.get(endpointWorld) != data) continue;
            UUID id = connector.getWirelessNetworkId();
            if (id == null) { revokeLease(connector, WirelessLeaseStatus.UNBOUND); continue; }
            WirelessNetworkRecord record = data.get(id);
            TileWirelessController target = findController(record);
            if (record == null || target == null) { revokeLease(connector, WirelessLeaseStatus.TARGET_OFFLINE); continue; }
            if (!hasPermission(target, connector.getWirelessBindingPlayerId())) { revokeLease(connector, WirelessLeaseStatus.NO_PERMISSION); continue; }
            int requested = Math.max(0, connector.getRequestedWirelessChannels());
            if (requested <= record.getTotalChannels() - record.getAllocatedChannels()) {
                EndpointRuntimeState state = ENDPOINT_STATES.computeIfAbsent(connector, key -> new EndpointRuntimeState());
                if (runtimeTicks < state.nextRetryTick) continue;
                if (!canConnect(connector.getWirelessGridNode(), target.getWirelessGridNode())) {
                    revokeLease(connector, WirelessLeaseStatus.CONNECTING);
                    state.failed(runtimeTicks);
                    continue;
                }
                connector.setWirelessLease(WirelessLeaseStatus.CONNECTING, target);
                if (ENDPOINTS.get(connector.getWirelessEndpointKey()) == connector
                    && connector.isWirelessEndpointValid()
                    && connector.getWirelessEndpointState() == WirelessEndpointState.CONNECTED) {
                    record.setAllocatedChannels(record.getAllocatedChannels() + requested);
                    state.connected();
                } else {
                    state.failed(runtimeTicks);
                }
            } else revokeLease(connector, WirelessLeaseStatus.CAPACITY_EXHAUSTED);
        }
        data.markDirty();
    }

    static boolean canConnect(IGridNode source, IGridNode destination) {
        if (source == null || destination == null) return false;
        IGrid sourceGrid = source.grid();
        IGrid destinationGrid = destination.grid();
        if (sourceGrid.getPathingService().getControllerState() == ControllerState.CONTROLLER_CONFLICT
            || destinationGrid.getPathingService().getControllerState() == ControllerState.CONTROLLER_CONFLICT) return false;
        Set<TileController> sourceControllers = getGridControllers(sourceGrid);
        Set<TileController> destinationControllers = sourceGrid == destinationGrid
            ? sourceControllers : getGridControllers(destinationGrid);
        if (hasMultipleWirelessControllers(sourceControllers)
            || hasMultipleWirelessControllers(destinationControllers)) return false;
        // A wireless edge to a connector cannot join two physical controller structures.
        return sourceGrid == destinationGrid || sourceControllers.isEmpty() || destinationControllers.isEmpty();
    }

    private static Set<TileController> getGridControllers(IGrid grid) {
        Set<TileController> controllers = new HashSet<>();
        for (Class<?> machineClass : grid.getMachineClasses()) {
            if (TileController.class.isAssignableFrom(machineClass)) {
                for (Object machine : grid.getMachines(machineClass)) controllers.add((TileController) machine);
            }
        }
        return controllers;
    }

    private static void revokeLease(WirelessRuntimeEndpoint endpoint, WirelessLeaseStatus status) {
        if (endpoint.getWirelessEndpointState() == WirelessEndpointState.CONNECTED) {
            EndpointRuntimeState state = ENDPOINT_STATES.computeIfAbsent(endpoint, key -> new EndpointRuntimeState());
            state.nextRetryTick = Math.max(state.nextRetryTick, runtimeTicks + REFRESH_INTERVAL_TICKS);
        }
        endpoint.setWirelessLease(status, null);
    }

    private static final class EndpointRuntimeState {
        private UUID networkId;
        private int playerId = -1;
        private int priority;
        private int retryIntervalTicks;
        private long nextRetryTick;

        boolean updateRegistration(WirelessRuntimeEndpoint endpoint) {
            boolean bindingChanged = !Objects.equals(networkId, endpoint.getWirelessNetworkId())
                || playerId != endpoint.getWirelessBindingPlayerId();
            boolean changed = bindingChanged || priority != endpoint.getWirelessPriority();
            networkId = endpoint.getWirelessNetworkId();
            playerId = endpoint.getWirelessBindingPlayerId();
            priority = endpoint.getWirelessPriority();
            if (bindingChanged) connected();
            return changed;
        }

        void failed(long tick) {
            retryIntervalTicks = retryIntervalTicks == 0 ? REFRESH_INTERVAL_TICKS
                : Math.min(MAX_RETRY_INTERVAL_TICKS, retryIntervalTicks * 2);
            nextRetryTick = tick + retryIntervalTicks;
        }

        void connected() {
            retryIntervalTicks = 0;
            nextRetryTick = 0;
        }
    }

    public static void clearRuntime() {
        clearingRuntime = true;
        try {
            List<WirelessRuntimeEndpoint> connectors = new ArrayList<>(ENDPOINTS.values());
            ENDPOINTS.clear();
            ENDPOINT_STATES.clear();
            PENDING_ALLOCATIONS.clear();
            CONFLICTED_STRUCTURES.clear();
            WirelessControllerStructureHandler.clearRuntime();
            runtimeTicks = 0;
            for (WirelessRuntimeEndpoint connector : connectors) {
                connector.setWirelessLease(WirelessLeaseStatus.UNBOUND, null);
            }
        } finally {
            clearingRuntime = false;
        }
    }

    public static void refreshRuntime(World world) {
        requestAllocation(world);
    }

    private static boolean hasPermission(TileWirelessController controller, int playerId) {
        if (!isLoadedController(controller) || playerId < 0) return false;
        WorldServer world = (WorldServer) controller.getWorld();
        UUID profileId = IPlayerRegistry.getMapping(world).getProfileId(playerId);
        if (profileId == null) return false;
        EntityPlayer player = world.getMinecraftServer().getPlayerList().getPlayerByUUID(profileId);
        return hasPermission(controller, player == null ? Platform.getFakeEntityPlayer(world, profileId) : player);
    }

    private static TileWirelessController findController(WirelessNetworkRecord record) {
        return findController(record, true);
    }

    private static TileWirelessController findController(WirelessNetworkRecord record, boolean requireOnline) {
        if (record == null || requireOnline && !record.isOnline()) return null;
        World world = DimensionManager.getWorld(record.getDimension());
        if (world == null) return null;
        BlockPos pos = new BlockPos(record.getX(), record.getY(), record.getZ());
        if (!world.isBlockLoaded(pos)) return null;
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileWirelessController controller) || controller.isInvalid()
            || !record.getId().equals(controller.getNetworkId())) return null;
        if (requireOnline && (!controller.getMainNode().isReady() || !controller.getMainNode().isPowered())) return null;
        return controller;
    }

    public static List<WirelessNetworkRecord> getVisibleNetworks(World world, EntityPlayer player) {
        WirelessNetworkSavedData data = WirelessNetworkSavedData.get(world);
        List<WirelessNetworkRecord> result = new ArrayList<WirelessNetworkRecord>();
        for (WirelessNetworkRecord record : data.records()) {
            TileWirelessController controller = findController(record);
            if (controller != null && hasPermission(controller, player)) result.add(record);
        }
        Collections.sort(result, new Comparator<WirelessNetworkRecord>() {
            @Override public int compare(WirelessNetworkRecord a, WirelessNetworkRecord b) {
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
            BlockPos adjacent = tile.getPos().offset(side);
            if (!positions.contains(adjacent) && tile.getWorld().isBlockLoaded(adjacent)
                && GridHelper.getExposedNode(tile.getWorld(), adjacent, side.getOpposite()) == null) exposedFaces++;
        }
        return exposedFaces * Math.max(1, WirelessConfig.channelsPerExposedFace);
    }

    public static List<TileController> collectControllers(TileWirelessController origin) {
        if (origin == null || origin.getWorld() == null) return Collections.emptyList();
        return collectControllersFrom(origin);
    }

    private static List<TileController> collectControllersFrom(TileController origin) {
        return collectControllersFrom(origin, null);
    }

    private static List<TileController> collectControllersFrom(TileController origin, BlockPos excluded) {
        if (origin == null || origin.isInvalid() || origin.getWorld() == null) return Collections.emptyList();
        List<TileController> result = new ArrayList<TileController>();
        Queue<BlockPos> queue = new ArrayDeque<BlockPos>();
        Set<BlockPos> visited = new HashSet<BlockPos>();
        queue.add(origin.getPos());
        while (!queue.isEmpty() && result.size() < 343) {
            BlockPos pos = queue.remove();
            if (!visited.add(pos) || pos.equals(excluded) || !origin.getWorld().isBlockLoaded(pos)) continue;
            TileEntity tile = origin.getWorld().getTileEntity(pos);
            if (!(tile instanceof TileController) || tile.isInvalid()) continue;
            result.add((TileController) tile);
            for (EnumFacing side : EnumFacing.values()) queue.add(pos.offset(side));
        }
        return result;
    }

    private static boolean hasControllerConflict(TileWirelessController controller) {
        var grid = controller.getMainNode().getGrid();
        return grid != null && grid.getPathingService().getControllerState() == ControllerState.CONTROLLER_CONFLICT;
    }

    private static boolean isServer(TileController tile) {
        return tile != null && tile.getWorld() != null && !tile.getWorld().isRemote;
    }

    private static boolean isLoadedController(TileController tile) {
        return isServer(tile) && tile.getWorld() instanceof WorldServer && !tile.isInvalid()
            && tile.getWorld().isBlockLoaded(tile.getPos());
    }

}
