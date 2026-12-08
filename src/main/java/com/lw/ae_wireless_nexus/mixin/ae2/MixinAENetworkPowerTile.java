package com.lw.ae_wireless_nexus.mixin.ae2;

import appeng.tile.grid.AENetworkPowerTile;
import appeng.tile.networking.TileController;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AENetworkPowerTile.class, remap = false)
public abstract class MixinAENetworkPowerTile {
    @Inject(method = {"onChunkUnload", "func_145843_s"}, at = @At("HEAD"), remap = false)
    private void aeWirelessNexus$refreshWirelessCapacity(CallbackInfo ci) {
        Object tile = this;
        if (tile instanceof TileController) {
            WirelessNetworkService.onControllerUnloaded((TileController) tile);
        }
    }
}
