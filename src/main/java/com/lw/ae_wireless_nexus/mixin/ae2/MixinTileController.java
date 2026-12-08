package com.lw.ae_wireless_nexus.mixin.ae2;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

import appeng.api.networking.events.MENetworkControllerChange;
import appeng.tile.networking.TileController;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = TileController.class, remap = false)
public abstract class MixinTileController {

    @Inject(method = "onNeighborChange", at = @At("RETURN"))
    private void aeWirelessNexus$refreshWirelessCapacity(boolean force, CallbackInfo ci) {
        WirelessNetworkService.requestControllerRefresh((TileController) (Object) this);
    }

    @Inject(method = "onControllerChange", at = @At("RETURN"))
    private void aeWirelessNexus$refreshWirelessControllerState(MENetworkControllerChange event, CallbackInfo ci) {
        WirelessNetworkService.requestControllerRefresh((TileController) (Object) this);
    }

}
