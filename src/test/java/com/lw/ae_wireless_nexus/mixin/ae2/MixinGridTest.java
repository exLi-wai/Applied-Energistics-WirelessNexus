package com.lw.ae_wireless_nexus.mixin.ae2;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IMachineSet;
import appeng.me.MachineSet;
import appeng.tile.networking.TileController;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;

import static org.junit.jupiter.api.Assertions.*;

public class MixinGridTest {

    private static final class TestMixin extends MixinGrid {}

    @Test
    public void controllerQueriesDoNotPolluteStoredTypeIndexes() throws Exception {
        MachineSet ordinary = machineSet(TileController.class);
        MachineSet wireless = machineSet(TileWirelessController.class);
        IGridNode ordinaryNode = node();
        IGridNode wirelessNode = node();
        ordinary.add(ordinaryNode);
        wireless.add(wirelessNode);
        Map<Class<? extends IGridHost>, MachineSet> machines = new HashMap<Class<? extends IGridHost>, MachineSet>();
        machines.put(TileController.class, ordinary);
        machines.put(TileWirelessController.class, wireless);

        TestMixin mixin = new TestMixin();
        Field field = MixinGrid.class.getDeclaredField("machines");
        field.setAccessible(true);
        field.set(mixin, machines);

        IMachineSet first = query(mixin, ordinary);
        IMachineSet second = query(mixin, ordinary);
        assertEquals(2, first.size());
        assertTrue(first.contains(ordinaryNode));
        assertTrue(first.contains(wirelessNode));
        assertEquals(TileController.class, first.getMachineClass());
        assertNotSame(ordinary, first);
        assertNotSame(first, second);
        assertEquals(2, ordinary.size() + wireless.size());

        // AE removes a node only from the index for its concrete host class.
        wireless.remove(wirelessNode);
        IMachineSet afterRemoval = query(mixin, ordinary);
        assertEquals(1, ordinary.size() + wireless.size());
        assertEquals(1, afterRemoval.size());
        assertFalse(afterRemoval.contains(wirelessNode));
        assertFalse(ordinary.contains(wirelessNode));
    }

    private static IMachineSet query(TestMixin mixin, IMachineSet original) throws Exception {
        CallbackInfoReturnable<IMachineSet> callback =
            new CallbackInfoReturnable<IMachineSet>("getMachines", true, original);
        Method method = MixinGrid.class.getDeclaredMethod("aeWirelessNexus$includeWirelessControllers",
            Class.class, CallbackInfoReturnable.class);
        method.setAccessible(true);
        method.invoke(mixin, TileController.class, callback);
        return callback.getReturnValue();
    }

    private static MachineSet machineSet(Class<? extends IGridHost> machineClass) throws Exception {
        Constructor<MachineSet> constructor = MachineSet.class.getDeclaredConstructor(Class.class);
        constructor.setAccessible(true);
        return constructor.newInstance(machineClass);
    }

    private static IGridNode node() {
        return (IGridNode) Proxy.newProxyInstance(IGridNode.class.getClassLoader(), new Class<?>[] {IGridNode.class},
            (proxy, method, args) -> {
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("equals")) return proxy == args[0];
                throw new UnsupportedOperationException(method.toString());
            });
    }
}
