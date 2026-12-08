package ae2.me;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import ae2.api.config.Actionable;
import ae2.api.config.PowerMultiplier;
import ae2.api.networking.GridFlags;
import ae2.api.networking.GridServices;
import ae2.api.networking.IGrid;
import ae2.api.networking.IGridConnection;
import ae2.api.networking.IGridNode;
import ae2.api.networking.IGridServiceProvider;
import ae2.api.networking.energy.IEnergyService;
import ae2.api.networking.pathing.ChannelMode;
import ae2.api.networking.pathing.ControllerState;
import ae2.api.networking.pathing.IPathingService;
import ae2.tile.networking.TileController;
import com.lw.ae_wireless_nexus.api.WirelessEndpointState;
import com.lw.ae_wireless_nexus.integration.mmce.MMCEWirelessEndpoint;
import com.lw.ae_wireless_nexus.network.WirelessLeaseStatus;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import com.lw.ae_wireless_nexus.tile.TileWirelessConnector;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import github.kasuminova.mmce.common.tile.MEItemInputBus;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the addon against real AE2S nodes and connections. Mixin application is covered by the CRL runtime check.
 */
class WirelessConnectorMigrationTest {
    private final List<GridNode> nodes = new ArrayList<>();

    @BeforeAll
    static void initializeGridServices() {
        Bootstrap.register();
        GridServices.register(IPathingService.class, TestPathingService.class);
        GridServices.register(IEnergyService.class, TestEnergyService.class);
    }

    @AfterEach
    void destroyNodes() {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            nodes.get(i).destroy();
        }
    }

    @Test
    void repeatedLeaseKeepsOneConnectionAndRevocationDetachesBothSides() {
        var connector = connector();
        var controller = controller();

        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
        IGridConnection first = onlyConnection(connector.node);
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);

        assertEquals(WirelessLeaseStatus.CONNECTED, connector.getLeaseStatus());
        assertSame(first, onlyConnection(connector.node));
        assertSame(first, onlyConnection(controller.node));

        connector.setLease(WirelessLeaseStatus.CAPACITY_EXHAUSTED, null);

        assertEquals(WirelessLeaseStatus.CAPACITY_EXHAUSTED, connector.getLeaseStatus());
        assertTrue(connector.node.getConnections().isEmpty());
        assertTrue(controller.node.getConnections().isEmpty());
    }

    @Test
    void reconnectsAfterAe2DestroysTheRemoteEdge() {
        var connector = connector();
        var controller = controller();
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
        IGridConnection previous = onlyConnection(connector.node);

        previous.destroy();
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);

        assertEquals(WirelessLeaseStatus.CONNECTED, connector.getLeaseStatus());
        assertNotSame(previous, onlyConnection(connector.node));
        assertSame(onlyConnection(connector.node), onlyConnection(controller.node));
    }

    @Test
    void replacesStaleEdgeAfterSourceNodeIsRebuilt() {
        var connector = connector();
        var controller = controller();
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
        GridNode previousNode = connector.node;
        IGridConnection previousConnection = onlyConnection(previousNode);

        previousNode.destroy();
        connector.node = node(connector, GridFlags.DENSE_CAPACITY);
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);

        assertEquals(WirelessLeaseStatus.CONNECTED, connector.getLeaseStatus());
        assertTrue(previousNode.getConnections().isEmpty());
        assertNotSame(previousConnection, onlyConnection(connector.node));
        assertSame(onlyConnection(connector.node), onlyConnection(controller.node));
    }

    @Test
    void mmceReplacesStaleEdgeAfterSourceNodeIsRebuilt() {
        var port = new MEItemInputBus();
        GridNode previousNode = node(port, GridFlags.REQUIRE_CHANNEL);
        port.node = previousNode;
        var endpoint = new MMCEWirelessEndpoint(port);
        var controller = controller();

        endpoint.setWirelessLease(WirelessLeaseStatus.CONNECTING, controller);
        IGridConnection previousConnection = onlyConnection(previousNode);
        assertEquals(WirelessEndpointState.CONNECTED, endpoint.getWirelessEndpointState());

        previousNode.destroy();
        GridNode rebuiltNode = node(port, GridFlags.REQUIRE_CHANNEL);
        port.node = rebuiltNode;
        endpoint.setWirelessLease(WirelessLeaseStatus.CONNECTING, controller);

        assertEquals(WirelessEndpointState.CONNECTED, endpoint.getWirelessEndpointState());
        assertTrue(previousNode.getConnections().isEmpty());
        IGridConnection currentConnection = onlyConnection(rebuiltNode);
        assertNotSame(previousConnection, currentConnection);
        assertSame(currentConnection, onlyConnection(controller.node));

        endpoint.setWirelessLease(WirelessLeaseStatus.CONNECTING, controller);
        assertSame(currentConnection, onlyConnection(rebuiltNode));
        endpoint.setWirelessLease(WirelessLeaseStatus.TARGET_OFFLINE, null);
        assertTrue(rebuiltNode.getConnections().isEmpty());
        assertTrue(controller.node.getConnections().isEmpty());
    }

    @Test
    void readsFinalizedChannelUsageAndPreservesDemandWhileDisconnected() {
        var connector = connector();
        var controller = controller();
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
        var connection = (GridConnection) onlyConnection(connector.node);

        connection.setAdHocChannels(12);
        connection.finalizeChannels();
        assertEquals(12, connector.getRequestedWirelessChannels());

        connector.setLease(WirelessLeaseStatus.TARGET_OFFLINE, null);
        assertEquals(12, connector.getRequestedWirelessChannels());
    }

    @Test
    void rejectsASecondWirelessControllerWithoutCreatingOrRemovingConnections() throws Exception {
        var connector = connector();
        var localController = controller();
        var remoteController = controller();
        IGridConnection localConnection = GridConnection.create(connector.node, localController.node, null);
        IGrid localGrid = connector.node.grid();
        IGrid remoteGrid = remoteController.node.grid();

        for (int tick = 0; tick < 200; tick++) {
            assertFalse(canConnect(connector.node, remoteController.node));
            assertSame(localGrid, connector.node.grid());
            assertSame(remoteGrid, remoteController.node.grid());
            assertSame(localConnection, onlyConnection(connector.node));
            assertTrue(remoteController.node.getConnections().isEmpty());
        }

        localConnection.destroy();
        assertTrue(canConnect(connector.node, remoteController.node));
        connector.setLease(WirelessLeaseStatus.CONNECTING, remoteController);
        assertEquals(WirelessLeaseStatus.CONNECTED, connector.getLeaseStatus());
        assertSame(onlyConnection(connector.node), onlyConnection(remoteController.node));
    }

    @Test
    void permitsRepeatedAllocationToTheControllerAlreadyInTheSameGrid() throws Exception {
        var connector = connector();
        var controller = controller();
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
        IGridConnection connection = onlyConnection(connector.node);

        for (int tick = 0; tick < 200; tick++) {
            assertTrue(canConnect(connector.node, controller.node));
            connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
            assertSame(connection, onlyConnection(connector.node));
        }
    }

    @Test
    void rejectsJoiningSeparateOrdinaryAndWirelessControllerStructures() throws Exception {
        var connector = connector();
        var wirelessController = controller();
        GridNode ordinaryController = node(new TestOrdinaryController(),
            GridFlags.CANNOT_CARRY, GridFlags.DENSE_CAPACITY);
        IGridConnection localConnection = GridConnection.create(connector.node, ordinaryController, null);

        assertFalse(canConnect(connector.node, wirelessController.node));
        assertSame(localConnection, onlyConnection(connector.node));
        assertTrue(wirelessController.node.getConnections().isEmpty());
    }

    @Test
    void rejectsConflictedSourceAndDestinationGrids() throws Exception {
        var connector = connector();
        var controller = controller();
        var sourcePathing = (TestPathingService) connector.node.grid().getPathingService();
        var targetPathing = (TestPathingService) controller.node.grid().getPathingService();

        sourcePathing.controllerState = ControllerState.CONTROLLER_CONFLICT;
        assertFalse(canConnect(connector.node, controller.node));
        sourcePathing.controllerState = ControllerState.CONTROLLER_ONLINE;
        targetPathing.controllerState = ControllerState.CONTROLLER_CONFLICT;
        assertFalse(canConnect(connector.node, controller.node));

        assertTrue(connector.node.getConnections().isEmpty());
        assertTrue(controller.node.getConnections().isEmpty());
    }

    @Test
    void rejectsAnAlreadyMergedGridContainingTwoWirelessControllers() throws Exception {
        var connector = connector();
        var localController = controller();
        var remoteController = controller();
        GridConnection.create(connector.node, localController.node, null);
        connector.setLease(WirelessLeaseStatus.CONNECTING, remoteController);

        assertSame(connector.node.grid(), remoteController.node.grid());
        assertFalse(canConnect(connector.node, remoteController.node));
    }

    @Test
    void readsAllSixtyFourChannelsInX2ModeAndPreservesTheDemandOnRevocation() {
        var connector = connector();
        var controller = controller();
        connector.setLease(WirelessLeaseStatus.CONNECTING, controller);
        ((TestPathingService) connector.node.grid().getPathingService()).channelMode = ChannelMode.X2;
        var connection = (GridConnection) onlyConnection(connector.node);

        connection.setAdHocChannels(64);
        connection.finalizeChannels();
        assertEquals(64, connector.node.getMaxChannels());
        assertEquals(64, connector.getRequestedWirelessChannels());

        connector.setLease(WirelessLeaseStatus.CAPACITY_EXHAUSTED, null);
        ((TestPathingService) connector.node.grid().getPathingService()).channelMode = ChannelMode.X2;
        assertEquals(64, connector.getRequestedWirelessChannels());
    }

    private static boolean canConnect(IGridNode source, IGridNode destination) throws Exception {
        var method = WirelessNetworkService.class.getDeclaredMethod("canConnect", IGridNode.class, IGridNode.class);
        method.setAccessible(true);
        return (boolean) method.invoke(null, source, destination);
    }

    private TestConnector connector() {
        var connector = new TestConnector();
        connector.node = node(connector, GridFlags.DENSE_CAPACITY);
        return connector;
    }

    private TestController controller() {
        var controller = new TestController();
        controller.node = node(controller, GridFlags.CANNOT_CARRY, GridFlags.DENSE_CAPACITY);
        return controller;
    }

    private GridNode node(Object owner, GridFlags... flags) {
        var flagSet = EnumSet.noneOf(GridFlags.class);
        for (GridFlags flag : flags) {
            flagSet.add(flag);
        }
        var node = new GridNode(null, owner, (nodeOwner, gridNode) -> {}, flagSet);
        nodes.add(node);
        node.markReady();
        return node;
    }

    private IGridConnection onlyConnection(GridNode node) {
        assertEquals(1, node.getConnections().size());
        return node.getConnections().getFirst();
    }

    private static final class TestConnector extends TileWirelessConnector {
        private GridNode node;

        @Override
        public IGridNode getWirelessGridNode() {
            return node;
        }

        @Override
        public ItemStack getItemFromTile() {
            return ItemStack.EMPTY;
        }
    }

    private static final class TestController extends TileWirelessController {
        private GridNode node;

        @Override
        public IGridNode getWirelessGridNode() {
            return node;
        }

        @Override
        public ItemStack getItemFromTile() {
            return ItemStack.EMPTY;
        }
    }

    private static final class TestOrdinaryController extends TileController {
        @Override
        public ItemStack getItemFromTile() {
            return ItemStack.EMPTY;
        }
    }

    public static final class TestPathingService implements IPathingService, IGridServiceProvider {
        private ControllerState controllerState = ControllerState.CONTROLLER_ONLINE;
        private ChannelMode channelMode = ChannelMode.DEFAULT;

        public TestPathingService(IGrid grid) {}

        @Override
        public boolean isNetworkBooting() {
            return false;
        }

        @Override
        public ControllerState getControllerState() {
            return controllerState;
        }

        @Override
        public void repath() {}

        @Override
        public ChannelMode channelMode() {
            return channelMode;
        }

        @Override
        public int getUsedChannels() {
            return 0;
        }
    }

    public static final class TestEnergyService implements IEnergyService, IGridServiceProvider {
        public TestEnergyService(IGrid grid) {}

        @Override
        public double getIdlePowerUsage() {
            return 0;
        }

        @Override
        public double getChannelPowerUsage() {
            return 0;
        }

        @Override
        public double getAvgPowerUsage() {
            return 0;
        }

        @Override
        public double getAvgPowerInjection() {
            return 0;
        }

        @Override
        public boolean isNetworkPowered() {
            return true;
        }

        @Override
        public double injectPower(double amount, Actionable mode) {
            return amount;
        }

        @Override
        public double getStoredPower() {
            return 0;
        }

        @Override
        public double getMaxStoredPower() {
            return 0;
        }

        @Override
        public double getEnergyDemand(double maxRequired) {
            return 0;
        }

        @Override
        public double extractAEPower(double amount, Actionable mode, PowerMultiplier multiplier) {
            return 0;
        }
    }
}
