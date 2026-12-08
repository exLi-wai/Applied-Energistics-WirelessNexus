package com.lw.ae_wireless_nexus.tile;

import java.util.UUID;

import ae2.api.networking.IGridNode;
import ae2.api.networking.pathing.ControllerState;
import ae2.tile.ServerTickingTile;
import ae2.tile.networking.TileController;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.lw.ae_wireless_nexus.ae_wireless_nexus;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import com.lw.ae_wireless_nexus.registry.ModBlocks;

public class TileWirelessController extends TileController implements ServerTickingTile {

    private UUID networkId = UUID.randomUUID();
    private boolean wirelessStructureRefreshPending;
    private boolean wirelessStateKnown;
    private boolean wirelessReady;
    private boolean wirelessPowered;
    private boolean wirelessConflicted;

    public UUID getNetworkId() {
        return networkId;
    }

    public String getNetworkName() {
        return WirelessNetworkService.getNetworkName(this);
    }

    public void setNetworkName(String value) {
        WirelessNetworkService.setNetworkName(this, value);
    }

    @Override
    public void onReady() {
        super.onReady();
        if (world != null && !world.isRemote) {
            wirelessStructureRefreshPending = true;
        }
    }

    public void onControllerNeighborsChanged() {
        if (world != null && !world.isRemote) {
            wirelessStructureRefreshPending = true;
        }
        refreshVisualState();
    }

    @Override
    public void serverTick() {
        if (world == null || world.isRemote) return;

        // Allocate after AE2 finishes mutating the grid and dispatching node events.
        boolean ready = getMainNode().isReady();
        boolean powered = ready && getMainNode().isPowered();
        var grid = getMainNode().getGrid();
        boolean conflicted = grid != null
            && grid.getPathingService().getControllerState() == ControllerState.CONTROLLER_CONFLICT;
        boolean stateChanged = !wirelessStateKnown || ready != wirelessReady
            || powered != wirelessPowered || conflicted != wirelessConflicted;

        wirelessStateKnown = true;
        wirelessReady = ready;
        wirelessPowered = powered;
        wirelessConflicted = conflicted;

        if (wirelessStructureRefreshPending && ready) {
            wirelessStructureRefreshPending = false;
            WirelessNetworkService.onControllerChanged(this);
        } else if (stateChanged) {
            WirelessNetworkService.onControllerStateChanged(this);
        }
        if (stateChanged) {
            logGridState("changed");
        }
    }

    public IGridNode getWirelessGridNode() {
        return getMainNode().getNode();
    }

    @Override
    public ItemStack getItemFromTile() {
        return ModBlocks.WIRELESS_CONTROLLER == null
            ? ItemStack.EMPTY
            : new ItemStack(ModBlocks.WIRELESS_CONTROLLER);
    }

    private void refreshVisualState() {
        if (world != null) {
            world.markBlockRangeForRenderUpdate(pos, pos);
        }
    }

    private void logGridState(String reason) {
        var grid = getMainNode().getGrid();
        if (grid != null) {
            ae_wireless_nexus.LOGGER.debug(
                "Wireless controller {} {}: node={}, state={}, powered={}",
                getNetworkId(),
                reason,
                getMainNode().isReady(),
                grid.getPathingService().getControllerState(),
                grid.getEnergyService().isNetworkPowered());
        } else {
            ae_wireless_nexus.LOGGER.debug(
                "Wireless controller {} {}: AE2 grid unavailable",
                getNetworkId(),
                reason);
        }
    }

    @Override
    public void setRemoved() {
        WirelessNetworkService.onControllerRemoved(this);
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        WirelessNetworkService.onControllerUnloaded(this);
        super.onChunkUnloaded();
    }

    @Override
    public void loadTag(NBTTagCompound tag) {
        super.loadTag(tag);
        if (tag.hasKey("WirelessNetworkId")) {
            try {
                networkId = UUID.fromString(tag.getString("WirelessNetworkId"));
            } catch (IllegalArgumentException ignored) {
                // Keep the generated UUID when saved data is invalid.
            }
        }
    }

    @Override
    public void saveAdditional(NBTTagCompound tag) {
        super.saveAdditional(tag);
        tag.setString("WirelessNetworkId", networkId.toString());
    }
}
