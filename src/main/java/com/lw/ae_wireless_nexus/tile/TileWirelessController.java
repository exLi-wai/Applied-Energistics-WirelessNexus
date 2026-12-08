package com.lw.ae_wireless_nexus.tile;

import java.util.UUID;

import appeng.me.GridAccessException;
import appeng.tile.networking.TileController;
import net.minecraft.nbt.NBTTagCompound;

import com.lw.ae_wireless_nexus.ae_wireless_nexus;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;

public class TileWirelessController extends TileController {

    private UUID networkId = UUID.randomUUID();
    private String lastLoggedGridState;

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
        WirelessNetworkService.onControllerChanged(this);
        refreshVisualState();
        logGridState("ready");
    }

    @Override
    public void onNeighborChange(boolean force) {
        super.onNeighborChange(force);
        refreshVisualState();
        logGridState("neighbor");
    }

    private void refreshVisualState() {
        if (world != null) {
            world.markBlockRangeForRenderUpdate(pos, pos);
        }
    }

    private void logGridState(String reason) {
        try {
            boolean hasNode = getProxy().getNode() != null;
            Object controllerState = getProxy().getPath().getControllerState();
            boolean powered = getProxy().getEnergy().isNetworkPowered();
            String state = "node=" + hasNode + ", state=" + controllerState + ", powered=" + powered;
            if (state.equals(lastLoggedGridState)) return;
            lastLoggedGridState = state;
            ae_wireless_nexus.LOGGER.info(
                "Wireless controller {} {}: node={}, state={}, powered={}",
                getNetworkId(),
                reason,
                hasNode,
                controllerState,
                powered);
        } catch (GridAccessException ignored) {
            if ("unavailable".equals(lastLoggedGridState)) return;
            lastLoggedGridState = "unavailable";
            ae_wireless_nexus.LOGGER.info(
                "Wireless controller {} {}: AE2 grid unavailable",
                getNetworkId(),
                reason);
        }
    }

    @Override
    public void invalidate() {
        WirelessNetworkService.onControllerRemoved(this);
        super.invalidate();
    }

    @Override
    public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        if (tag.hasKey("WirelessNetworkId")) {
            try {
                networkId = UUID.fromString(tag.getString("WirelessNetworkId"));
            } catch (IllegalArgumentException ignored) {
                // Keep the generated UUID when saved data is invalid.
            }
        }
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setString("WirelessNetworkId", networkId.toString());
        return tag;
    }
}
