package com.lw.ae_wireless_nexus.tile;

import java.util.UUID;

import ae2.api.features.IPlayerRegistry;
import ae2.api.networking.GridFlags;
import ae2.api.networking.GridHelper;
import ae2.api.networking.IGridConnection;
import ae2.api.networking.IGridNode;
import ae2.api.networking.IManagedGridNode;
import ae2.api.util.AECableType;
import ae2.tile.ServerTickingTile;
import ae2.tile.grid.AENetworkedTile;
import com.lw.ae_wireless_nexus.config.WirelessConfig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

import com.lw.ae_wireless_nexus.ae_wireless_nexus;
import com.lw.ae_wireless_nexus.api.IWirelessBindableEndpoint;
import com.lw.ae_wireless_nexus.api.WirelessEndpointState;
import com.lw.ae_wireless_nexus.api.WirelessLocation;
import com.lw.ae_wireless_nexus.common.gui.ContainerWireless;
import com.lw.ae_wireless_nexus.common.gui.GuiHandler;
import com.lw.ae_wireless_nexus.common.network.PacketWirelessNetworks;
import com.lw.ae_wireless_nexus.common.network.PacketWirelessState;
import com.lw.ae_wireless_nexus.network.WirelessLeaseStatus;
import com.lw.ae_wireless_nexus.network.WirelessRuntimeEndpoint;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import com.lw.ae_wireless_nexus.registry.ModBlocks;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;

public class TileWirelessConnector extends AENetworkedTile
    implements IWirelessBindableEndpoint, WirelessRuntimeEndpoint, ServerTickingTile {

    private UUID targetNetwork;
    private UUID bindingPlayer;
    private int priority;
    private int bindingPlayerId = -1;
    private int requestedChannels;
    private int reconnectTicks;
    private IGridConnection remoteConnection;
    private WirelessLeaseStatus leaseStatus = WirelessLeaseStatus.UNBOUND;

    @Override
    public void onReady() {
        super.onReady();
        if (bindingPlayer != null && world != null && !world.isRemote) {
            int playerId = IPlayerRegistry.getMapping(world).getPlayerId(bindingPlayer);
            if (bindingPlayerId != playerId) {
                bindingPlayerId = playerId;
                markDirty();
            }
        }
        if (bindingPlayerId >= 0) {
            getMainNode().setOwningPlayerId(bindingPlayerId);
        }
        WirelessNetworkService.registerConnector(this);
    }

    @Override
    protected IManagedGridNode createMainNode() {
        return super.createMainNode().setFlags(GridFlags.DENSE_CAPACITY);
    }

    @Override
    public AECableType getCableConnectionType(EnumFacing side) {
        return AECableType.SMART;
    }

    @Override
    public ItemStack getItemFromTile() {
        return ModBlocks.WIRELESS_CONNECTOR == null
            ? ItemStack.EMPTY
            : new ItemStack(ModBlocks.WIRELESS_CONNECTOR);
    }

    @Override
    public UUID getWirelessNetworkId() {
        return targetNetwork;
    }

    public void bindToNetwork(UUID networkId) {
        destroyRemoteConnection();
        targetNetwork = networkId;
        leaseStatus = networkId == null ? WirelessLeaseStatus.UNBOUND : WirelessLeaseStatus.CONNECTING;
        markDirty();
    }

    public void bindToNetwork(UUID networkId, UUID player) {
        destroyRemoteConnection();
        bindingPlayer = player;

        var registry = world == null ? null : IPlayerRegistry.getMapping(world);
        bindingPlayerId = registry == null || player == null ? -1 : registry.getPlayerId(player);

        IGridNode node = getWirelessGridNode();
        if (bindingPlayerId >= 0) {
            getMainNode().setOwningPlayerId(bindingPlayerId);
        }

        requestedChannels = getMinimumRequestedChannels(node);
        bindToNetwork(networkId);
    }

    public void unbindFromNetwork() {
        destroyRemoteConnection();
        targetNetwork = null;
        bindingPlayer = null;
        bindingPlayerId = -1;
        requestedChannels = 0;
        leaseStatus = WirelessLeaseStatus.UNBOUND;
        markDirty();
    }

    public UUID getBindingPlayer() {
        return bindingPlayer;
    }

    @Override
    public void bindWirelessNetwork(UUID networkId, UUID playerId) {
        bindToNetwork(networkId, playerId);
    }

    @Override
    public void unbindWirelessNetwork() {
        unbindFromNetwork();
    }

    @Override
    public WirelessEndpointState getWirelessEndpointState() {
        return WirelessEndpointState.valueOf(leaseStatus.name());
    }

    public WirelessLeaseStatus getLeaseStatus() {
        return leaseStatus;
    }

    public void setLease(WirelessLeaseStatus status, TileWirelessController target) {
        leaseStatus = status;
        if (status != WirelessLeaseStatus.CONNECTING || target == null) {
            destroyRemoteConnection();
            return;
        }
        IGridNode source = getWirelessGridNode();
        IGridNode destination = target.getWirelessGridNode();
        if (remoteConnection != null) {
            if (source != null && destination != null
                && source.getConnections().contains(remoteConnection)
                && destination.getConnections().contains(remoteConnection)) {
                leaseStatus = WirelessLeaseStatus.CONNECTED;
                return;
            }
            destroyRemoteConnection();
        }

        try {
            if (source != null && destination != null) {
                if (bindingPlayerId >= 0) {
                    getMainNode().setOwningPlayerId(bindingPlayerId);
                }

                remoteConnection = GridHelper.createConnection(source, destination);
                leaseStatus = WirelessLeaseStatus.CONNECTED;
            } else {
                leaseStatus = WirelessLeaseStatus.CONNECTING;
            }
        } catch (IllegalStateException ex) {
            leaseStatus = WirelessLeaseStatus.CONNECTING;
            ae_wireless_nexus.LOGGER.debug(
                "Wireless connector {} is waiting to reconnect",
                getWirelessEndpointKey(),
                ex);
        }
    }

    @Override
    public void setWirelessLease(WirelessLeaseStatus status, TileWirelessController target) {
        setLease(status, target);
    }

    private void destroyRemoteConnection() {
        if (remoteConnection != null) {
            IGridConnection connection = remoteConnection;
            remoteConnection = null;
            connection.destroy();
        }
    }

    @Override
    public int getWirelessPriority() {
        return priority;
    }

    @Override
    public void setWirelessPriority(int value) {
        priority = Math.max(
            0,
            Math.min(
                WirelessConfig.maxEndpointPriority,
                value));
        markDirty();
    }

    @Override
    public int getRequestedWirelessChannels() {
        IGridNode node = getWirelessGridNode();
        if (node == null) {
            return 0;
        }

        int minimum = getMinimumRequestedChannels(node);
        int maximum = Math.max(minimum, node.getMaxChannels());

        int nextRequested = remoteConnection == null || !node.hasGridBooted()
            ? Math.max(minimum, Math.min(maximum, requestedChannels))
            : Math.max(minimum, Math.min(maximum, remoteConnection.getUsedChannels()));
        if (requestedChannels != nextRequested) {
            requestedChannels = nextRequested;
            markDirty();
        }
        return requestedChannels;
    }

    private int getMinimumRequestedChannels(IGridNode node) {
        return node != null && node.hasFlag(GridFlags.REQUIRE_CHANNEL) ? 1 : 0;
    }

    @Override
    public IGridNode getWirelessGridNode() {
        return getMainNode().getNode();
    }

    @Override
    public World getWirelessEndpointWorld() {
        return world;
    }

    @Override
    public int getWirelessBindingPlayerId() {
        return bindingPlayerId;
    }

    @Override
    public boolean isWirelessEndpointValid() {
        return world != null && !world.isRemote && !isInvalid();
    }

    @Override
    public String getWirelessEndpointKey() {
        return world == null
            ? "connector:unloaded"
            : "connector:" + world.provider.getDimension() + ":" + pos.toLong();
    }

    @Override
    public WirelessLocation getWirelessEndpointLocation() {
        return world == null ? null : new WirelessLocation(world.provider.getDimension(), pos);
    }

    @Override
    public ITextComponent getWirelessEndpointDisplayName() {
        return new TextComponentTranslation("tile.ae_wireless_nexus.wireless_connector.name");
    }

    @Override
    public void loadTag(NBTTagCompound tag) {
        super.loadTag(tag);
        targetNetwork = null;
        bindingPlayer = null;
        if (tag.hasKey("WirelessTarget")) {
            try {
                targetNetwork = UUID.fromString(tag.getString("WirelessTarget"));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed saved UUID.
            }
        }

        priority = Math.max(
            0,
            Math.min(
                WirelessConfig.maxEndpointPriority,
                tag.getInteger("WirelessPriority")));
        bindingPlayerId = tag.hasKey("WirelessPlayerId")
            ? tag.getInteger("WirelessPlayerId")
            : -1;
        requestedChannels = Math.max(0, tag.getInteger("WirelessRequestedChannels"));

        if (tag.hasKey("WirelessPlayer")) {
            try {
                bindingPlayer = UUID.fromString(tag.getString("WirelessPlayer"));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed saved UUID.
            }
        }
        leaseStatus = targetNetwork == null ? WirelessLeaseStatus.UNBOUND : WirelessLeaseStatus.CONNECTING;
    }

    @Override
    public void saveAdditional(NBTTagCompound tag) {
        super.saveAdditional(tag);
        if (targetNetwork != null) {
            tag.setString("WirelessTarget", targetNetwork.toString());
        } else {
            tag.removeTag("WirelessTarget");
        }
        tag.setInteger("WirelessPriority", priority);
        tag.setInteger("WirelessPlayerId", bindingPlayerId);
        tag.setInteger("WirelessRequestedChannels", requestedChannels);
        if (bindingPlayer != null) {
            tag.setString("WirelessPlayer", bindingPlayer.toString());
        } else {
            tag.removeTag("WirelessPlayer");
        }
    }

    @Override
    public void setRemoved() {
        WirelessNetworkService.unregisterConnector(this);
        destroyRemoteConnection();
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        WirelessNetworkService.unregisterConnector(this);
        destroyRemoteConnection();
        super.onChunkUnloaded();
    }

    @Override
    public void serverTick() {
        if (world == null || world.isRemote) {
            return;
        }

        if (++reconnectTicks >= 20) {
            reconnectTicks = 0;
            syncOpenGui();
        }
    }

    private void syncOpenGui() {
        if (world.getMinecraftServer() == null) {
            return;
        }

        for (EntityPlayerMP player : world.getMinecraftServer().getPlayerList().getPlayers()) {
            Container open = player.openContainer;
            if (player.world == world && open instanceof ContainerWireless container
                && container.getPosition().equals(pos)) {
                PacketWirelessState.send(player, pos, GuiHandler.WIRELESS_CONNECTOR);
                PacketWirelessNetworks.send(player);
            }
        }
    }
}
