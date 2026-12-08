package com.lw.ae_wireless_nexus.mixin.ae2;

import appeng.api.networking.IGridNode;
import appeng.me.GridConnection;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = GridConnection.class, remap = false)
public abstract class MixinGridConnection {
    @Inject(method = "create", at = @At("RETURN"), remap = false)
    private static void aeWirelessNexus$connectionCreated(IGridNode a, IGridNode b,
        appeng.api.util.AEPartLocation direction, CallbackInfoReturnable<GridConnection> cir) {
        GridConnection connection = cir.getReturnValue();
        if (connection != null) {
            WirelessNetworkService.onGridConnectionChanged(connection.a(), connection.b());
        }
    }

    @Inject(method = "destroy", at = @At("RETURN"), remap = false)
    private void aeWirelessNexus$connectionDestroyed(CallbackInfo ci) {
        GridConnection connection = (GridConnection) (Object) this;
        WirelessNetworkService.onGridConnectionChanged(connection.a(), connection.b());
    }
}
