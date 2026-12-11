package com.lw.ae_wireless_nexus.mixin.ae2;

import java.util.Map;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IMachineSet;
import appeng.api.networking.IGrid;
import appeng.api.networking.events.MENetworkBootingStatusChange;
import appeng.api.networking.events.MENetworkEvent;
import appeng.api.networking.events.MENetworkSecurityChange;
import appeng.me.Grid;
import appeng.me.MachineSet;
import appeng.tile.networking.TileController;
import com.lw.ae_wireless_nexus.tile.TileWirelessController;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Grid.class, remap = false)
public abstract class MixinGrid {

    @Shadow
    @Final
    private Map<Class<? extends IGridHost>, MachineSet> machines;

    @Inject(method = "getMachines", at = @At("RETURN"), cancellable = true)
    private void aeWirelessNexus$includeWirelessControllers(Class<? extends IGridHost> machineClass,
        CallbackInfoReturnable<IMachineSet> cir) {
        if (machineClass != TileController.class) return;
        MachineSet wireless = machines.get(TileWirelessController.class);
        if (wireless == null || wireless.isEmpty()) return;
        if (!(cir.getReturnValue() instanceof MachineSet)) return;
        // Grid owns the returned type index; merge into a detached snapshot.
        MachineSet controllers = (MachineSet) ((MachineSet) cir.getReturnValue()).clone();
        controllers.addAll(wireless);
        cir.setReturnValue(controllers);
    }

    @Inject(method = "add", at = @At("RETURN"), remap = false)
    private void aeWirelessNexus$nodeAdded(appeng.me.GridNode node, CallbackInfo ci) {
        WirelessNetworkService.onGridNodeChanged(node);
    }

    @Inject(method = "remove", at = @At("RETURN"), remap = false)
    private void aeWirelessNexus$nodeRemoved(appeng.me.GridNode node, CallbackInfo ci) {
        WirelessNetworkService.onGridNodeChanged(node);
    }

    @Inject(method = "postEvent", at = @At("RETURN"), remap = false)
    private void aeWirelessNexus$networkStatusChanged(MENetworkEvent event, CallbackInfoReturnable<MENetworkEvent> cir) {
        if (event instanceof MENetworkBootingStatusChange || event instanceof MENetworkSecurityChange) {
            WirelessNetworkService.onGridPathChanged((IGrid) (Object) this);
        }
    }
}
