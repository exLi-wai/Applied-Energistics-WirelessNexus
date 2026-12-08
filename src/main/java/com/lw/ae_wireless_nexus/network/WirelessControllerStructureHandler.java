package com.lw.ae_wireless_nexus.network;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Set;

import ae2.api.networking.IGrid;
import ae2.tile.networking.TileController;
import com.lw.ae_wireless_nexus.Tags;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/** Propagates physical structure changes beyond a wireless controller's immediate neighbours. */
@Mod.EventBusSubscriber(modid = Tags.MOD_ID)
public final class WirelessControllerStructureHandler {
    private static final Set<TileController> PENDING_CONTROLLERS = Collections.newSetFromMap(new IdentityHashMap<>());

    private WirelessControllerStructureHandler() {}

    @SubscribeEvent(receiveCanceled = true)
    public static void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        World world = event.getWorld();
        if (world.isRemote) return;

        Set<IGrid> visited = notifyControllers(world, event.getPos(), null);
        for (EnumFacing side : event.getNotifiedSides()) {
            visited = notifyControllers(world, event.getPos().offset(side), visited);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getWorld().isRemote) return;
        // Newly loaded AE2 nodes may not be ready until a later tile tick.
        for (TileEntity tile : event.getChunk().getTileEntityMap().values()) {
            if (tile instanceof TileController controller) PENDING_CONTROLLERS.add(controller);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getWorld().isRemote) return;
        Set<IGrid> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TileEntity tile : event.getChunk().getTileEntityMap().values()) {
            if (tile instanceof TileController controller) {
                PENDING_CONTROLLERS.remove(controller);
                // Forge posts this before the queued tile removals destroy their AE2 nodes.
                notifyControllers(controller, visited);
            }
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || PENDING_CONTROLLERS.isEmpty()) return;
        Set<IGrid> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Iterator<TileController> controllers = PENDING_CONTROLLERS.iterator();
        while (controllers.hasNext()) {
            TileController controller = controllers.next();
            if (!isLoaded(controller)) {
                controllers.remove();
            } else if (controller.getMainNode().isReady()) {
                controllers.remove();
                notifyControllers(controller, visited);
            }
        }
    }

    public static void clearRuntime() {
        PENDING_CONTROLLERS.clear();
    }

    private static Set<IGrid> notifyControllers(World world, BlockPos pos, Set<IGrid> visited) {
        if (!world.isBlockLoaded(pos) || !(world.getTileEntity(pos) instanceof TileController controller)) return visited;
        if (visited == null) visited = Collections.newSetFromMap(new IdentityHashMap<>());
        notifyControllers(controller, visited);
        return visited;
    }

    private static void notifyControllers(TileController controller, Set<IGrid> visited) {
        if (controller instanceof TileWirelessController wireless) wireless.onControllerNeighborsChanged();
        if (!controller.getMainNode().isReady()) return;

        IGrid grid = controller.getMainNode().getGrid();
        if (grid == null || !visited.add(grid)) return;
        // The event may precede AE2 splitting/merging its grid. Only mark work for the next tile tick.
        for (Class<?> machineClass : grid.getMachineClasses()) {
            if (!TileWirelessController.class.isAssignableFrom(machineClass)) continue;
            for (Object machine : grid.getMachines(machineClass)) {
                TileWirelessController wireless = (TileWirelessController) machine;
                if (isLoaded(wireless)) wireless.onControllerNeighborsChanged();
            }
        }
    }

    private static boolean isLoaded(TileController controller) {
        World world = controller.getWorld();
        return world != null && !world.isRemote && !controller.isInvalid()
            && world.isBlockLoaded(controller.getPos()) && world.getTileEntity(controller.getPos()) == controller;
    }
}
