package com.lw.ae_wireless_nexus.integration.mmce;

import java.util.UUID;

import ae2.api.features.IPlayerRegistry;
import ae2.api.networking.GridFlags;
import ae2.api.networking.GridHelper;
import ae2.api.networking.IGridConnection;
import ae2.api.networking.IGridNode;
import ae2.api.networking.IInWorldGridNodeHost;
import ae2.me.helpers.IGridConnectedTile;
import com.lw.ae_wireless_nexus.ae_wireless_nexus;
import com.lw.ae_wireless_nexus.api.WirelessEndpointState;
import com.lw.ae_wireless_nexus.api.WirelessLocation;
import com.lw.ae_wireless_nexus.config.WirelessConfig;
import com.lw.ae_wireless_nexus.network.WirelessLeaseStatus;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import com.lw.ae_wireless_nexus.network.WirelessRuntimeEndpoint;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.World;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;

/** Optional integration for MMCE ports that expose AE2 Supergiant grid node hosts. */
public final class MMCEWirelessEndpoint implements WirelessRuntimeEndpoint {
    private final TileEntity tile;
    private UUID targetNetwork;
    private UUID bindingPlayer;
    private int bindingPlayerId = -1;
    private int priority;
    private int requestedChannels;
    private IGridConnection remoteConnection;
    private WirelessLeaseStatus leaseStatus = WirelessLeaseStatus.UNBOUND;

    public MMCEWirelessEndpoint(TileEntity tile) {
        this.tile = tile;
    }

    public static boolean isSupported(TileEntity tile) {
        if (tile == null || getNodeHost(tile) == null) return false;
        for (Class<?> type = tile.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if (name.equals("github.kasuminova.mmce.common.tile.MEFluidInputBus")
                || name.equals("github.kasuminova.mmce.common.tile.MEFluidOutputBus")
                || name.equals("github.kasuminova.mmce.common.tile.MEItemInputBus")
                || name.equals("github.kasuminova.mmce.common.tile.MEItemOutputBus")
                || name.equals("github.kasuminova.mmce.common.tile.MEGasInputBus")
                || name.equals("github.kasuminova.mmce.common.tile.MEGasOutputBus")
                || name.equals("github.kasuminova.mmce.common.tile.MEPatternProvider")) return true;
        }
        return false;
    }

    private static IInWorldGridNodeHost getNodeHost(TileEntity tile) {
        if (tile instanceof IInWorldGridNodeHost host) return host;
        World world = tile == null ? null : tile.getWorld();
        return world == null ? null : GridHelper.getNodeHost(world, tile.getPos());
    }

    @Override
    public UUID getWirelessNetworkId() { return targetNetwork; }

    @Override
    public int getWirelessPriority() { return priority; }

    @Override
    public void setWirelessPriority(int value) {
        priority = Math.max(0, Math.min(
            WirelessConfig.maxEndpointPriority, value));
        tile.markDirty();
        WirelessNetworkService.registerEndpoint(this);
    }

    @Override
    public int getRequestedWirelessChannels() {
        IGridNode node = getWirelessGridNode();
        int minimum = getChannelUsage(null, node);
        requestedChannels = remoteConnection == null
            ? Math.max(requestedChannels, minimum)
            : getChannelUsage(remoteConnection, node);
        return requestedChannels;
    }

    @Override
    public String getWirelessEndpointKey() {
        World world = getWirelessEndpointWorld();
        return world == null ? "mmce:unloaded:" + System.identityHashCode(tile)
            : "mmce:" + world.provider.getDimension() + ":" + tile.getPos().toLong();
    }

    @Override
    public World getWirelessEndpointWorld() { return tile.getWorld(); }

    @Override
    public WirelessLocation getWirelessEndpointLocation() {
        World world = getWirelessEndpointWorld();
        return world == null ? null : new WirelessLocation(world.provider.getDimension(), tile.getPos());
    }

    @Override
    public ITextComponent getWirelessEndpointDisplayName() {
        return new TextComponentTranslation(tile.getBlockType().getTranslationKey() + ".name");
    }

    @Override
    public int getWirelessBindingPlayerId() { return bindingPlayerId; }

    @Override
    public IGridNode getWirelessGridNode() {
        if (!isSupported(tile)) return null;
        IInWorldGridNodeHost host = getNodeHost(tile);
        if (host instanceof IGridConnectedTile connected) return connected.getMainNode().getNode();
        if (host != null) for (EnumFacing side : EnumFacing.values()) {
            IGridNode node = host.getGridNode(side);
            if (node != null) return node;
        }
        return null;
    }

    @Override
    public boolean isWirelessEndpointValid() {
        return isSupported(tile) && getWirelessEndpointWorld() != null
            && !getWirelessEndpointWorld().isRemote && !tile.isInvalid();
    }

    @Override
    public void bindWirelessNetwork(UUID networkId, UUID playerId) {
        destroyRemoteConnection();
        targetNetwork = networkId;
        bindingPlayer = playerId;
        bindingPlayerId = -1;
        World world = getWirelessEndpointWorld();
        var registry = world == null || world.isRemote || world.getMinecraftServer() == null
            ? null : IPlayerRegistry.getMapping(world);
        bindingPlayerId = registry == null || playerId == null ? -1 : registry.getPlayerId(playerId);
        IGridNode node = getWirelessGridNode();
        applyBindingPlayer();
        requestedChannels = getChannelUsage(null, node);
        leaseStatus = WirelessLeaseStatus.CONNECTING;
        tile.markDirty();
    }

    @Override
    public void unbindWirelessNetwork() {
        WirelessNetworkService.unregisterEndpoint(this);
        destroyRemoteConnection();
        targetNetwork = null;
        bindingPlayer = null;
        bindingPlayerId = -1;
        requestedChannels = 0;
        leaseStatus = WirelessLeaseStatus.UNBOUND;
        tile.markDirty();
    }

    @Override
    public WirelessEndpointState getWirelessEndpointState() {
        return WirelessEndpointState.valueOf(leaseStatus.name());
    }

    @Override
    public void setWirelessLease(WirelessLeaseStatus status, TileWirelessController controller) {
        leaseStatus = status;
        if (status != WirelessLeaseStatus.CONNECTING || controller == null) {
            destroyRemoteConnection();
            return;
        }
        IGridNode source = getWirelessGridNode();
        IGridNode target = controller.getWirelessGridNode();
        if (remoteConnection != null) {
            if (source != null && target != null
                && source.getConnections().contains(remoteConnection)
                && target.getConnections().contains(remoteConnection)
                && remoteConnection.getOtherSide(source) == target) {
                leaseStatus = WirelessLeaseStatus.CONNECTED;
                return;
            }
            destroyRemoteConnection();
        }
        try {
            if (source != null && target != null) {
                applyBindingPlayer();
                remoteConnection = GridHelper.createConnection(source, target);
                leaseStatus = WirelessLeaseStatus.CONNECTED;
            }
        } catch (IllegalStateException ex) {
            leaseStatus = WirelessLeaseStatus.CONNECTING;
            ae_wireless_nexus.LOGGER.debug("MMCE endpoint {} is waiting to reconnect",
                getWirelessEndpointKey(), ex);
        }
    }

    private void applyBindingPlayer() {
        IInWorldGridNodeHost host = getNodeHost(tile);
        if (bindingPlayerId >= 0 && host instanceof IGridConnectedTile connected) {
            connected.getMainNode().setOwningPlayerId(bindingPlayerId);
        }
        // Capability-only hosts retain their own node owner; IGridNode deliberately has no owner setter.
    }

    public void validate() {
        if (!isSupported(tile)) return;
        World world = getWirelessEndpointWorld();
        if (bindingPlayer != null && world != null && !world.isRemote) {
            int playerId = IPlayerRegistry.getMapping(world).getPlayerId(bindingPlayer);
            if (bindingPlayerId != playerId) {
                bindingPlayerId = playerId;
                tile.markDirty();
            }
        }
        applyBindingPlayer();
        WirelessNetworkService.registerEndpoint(this);
    }

    public void unload() {
        WirelessNetworkService.unregisterEndpoint(this);
        destroyRemoteConnection();
    }

    public void readFromNBT(NBTTagCompound tag) {
        targetNetwork = null;
        bindingPlayer = null;
        if (tag.hasKey("AEWirelessNexusTarget")) {
            try { targetNetwork = UUID.fromString(tag.getString("AEWirelessNexusTarget")); }
            catch (IllegalArgumentException ignored) { targetNetwork = null; }
        }
        if (tag.hasKey("AEWirelessNexusPlayer")) {
            try { bindingPlayer = UUID.fromString(tag.getString("AEWirelessNexusPlayer")); }
            catch (IllegalArgumentException ignored) { bindingPlayer = null; }
        }
        bindingPlayerId = tag.hasKey("AEWirelessNexusPlayerId")
            ? tag.getInteger("AEWirelessNexusPlayerId") : -1;
        priority = Math.max(0, Math.min(
            WirelessConfig.maxEndpointPriority,
            tag.getInteger("AEWirelessNexusPriority")));
        requestedChannels = Math.max(0, tag.getInteger("AEWirelessNexusRequestedChannels"));
        leaseStatus = targetNetwork == null ? WirelessLeaseStatus.UNBOUND : WirelessLeaseStatus.CONNECTING;
    }

    public void writeToNBT(NBTTagCompound tag) {
        if (targetNetwork != null) tag.setString("AEWirelessNexusTarget", targetNetwork.toString());
        if (bindingPlayer != null) tag.setString("AEWirelessNexusPlayer", bindingPlayer.toString());
        tag.setInteger("AEWirelessNexusPlayerId", bindingPlayerId);
        tag.setInteger("AEWirelessNexusPriority", priority);
        tag.setInteger("AEWirelessNexusRequestedChannels", requestedChannels);
    }

    private void destroyRemoteConnection() {
        if (remoteConnection != null) {
            IGridConnection connection = remoteConnection;
            remoteConnection = null;
            connection.destroy();
        }
    }

    private static int getChannelUsage(IGridConnection connection, IGridNode node) {
        if (node == null) return 0;
        int minimum = node.hasFlag(GridFlags.REQUIRE_CHANNEL) ? 1 : 0;
        int maximum = Math.max(minimum, node.getMaxChannels());
        int used = connection == null
            ? minimum
            : Math.max(minimum, connection.getUsedChannels());
        return Math.max(0, Math.min(maximum, used));
    }
}
