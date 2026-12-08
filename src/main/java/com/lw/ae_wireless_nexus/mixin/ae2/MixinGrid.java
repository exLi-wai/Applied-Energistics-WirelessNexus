package com.lw.ae_wireless_nexus.mixin.ae2;

import java.util.Set;

import ae2.api.networking.IGridNode;
import ae2.me.Grid;
import ae2.tile.networking.TileController;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.collect.SetMultimap;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Grid.class, remap = false)
public abstract class MixinGrid {

    @Shadow
    @Final
    private SetMultimap<Class<?>, IGridNode> machines;

    @Inject(method = "getMachineNodes", at = @At("RETURN"), cancellable = true)
    private void aeWirelessNexus$includeWirelessControllerNodes(Class<?> machineClass,
        CallbackInfoReturnable<Iterable<IGridNode>> cir) {
        if (machineClass != TileController.class) return;
        Set<IGridNode> wireless = machines.get(TileWirelessController.class);
        if (wireless.isEmpty()) return;
        // AE2S starts channel routing from this exact-class lookup.
        cir.setReturnValue(Iterables.concat(cir.getReturnValue(), wireless));
    }

    @Inject(method = "getMachines", at = @At("RETURN"), cancellable = true)
    private <T> void aeWirelessNexus$includeWirelessControllers(Class<T> machineClass,
        CallbackInfoReturnable<Set<T>> cir) {
        if (machineClass != TileController.class) return;
        cir.setReturnValue(aeWirelessNexus$includeWirelessControllers(machineClass, cir.getReturnValue(), false));
    }

    @Inject(method = "getActiveMachines", at = @At("RETURN"), cancellable = true)
    private <T> void aeWirelessNexus$includeActiveWirelessControllers(Class<T> machineClass,
        CallbackInfoReturnable<Set<T>> cir) {
        if (machineClass != TileController.class) return;
        cir.setReturnValue(aeWirelessNexus$includeWirelessControllers(machineClass, cir.getReturnValue(), true));
    }

    @Unique
    private <T> Set<T> aeWirelessNexus$includeWirelessControllers(Class<T> machineClass, Set<T> controllers,
        boolean activeOnly) {
        Set<IGridNode> wireless = machines.get(TileWirelessController.class);
        if (wireless.isEmpty()) return controllers;
        ImmutableSet.Builder<T> result = ImmutableSet.<T>builder().addAll(controllers);
        for (IGridNode node : wireless) {
            if (!activeOnly || node.isActive()) {
                result.add(machineClass.cast(node.getOwner()));
            }
        }
        return result.build();
    }
}
