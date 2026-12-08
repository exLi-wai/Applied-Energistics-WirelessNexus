package com.lw.ae_wireless_nexus.mixin.ae2;

import java.util.Collection;

import ae2.api.networking.pathing.ControllerState;
import ae2.me.pathfinding.ControllerValidator;
import ae2.me.service.PathingService;
import ae2.tile.networking.TileController;
import com.lw.ae_wireless_nexus.network.WirelessNetworkService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = PathingService.class, remap = false)
public abstract class MixinPathingService {

    @Redirect(method = "updateControllerState", at = @At(value = "INVOKE",
        target = "Lae2/me/pathfinding/ControllerValidator;calculateState(Ljava/util/Collection;)Lae2/api/networking/pathing/ControllerState;"))
    private ControllerState aeWirelessNexus$validateWirelessControllers(Collection<TileController> controllers) {
        // Decide before PathingService publishes its controller-change event.
        if (WirelessNetworkService.hasMultipleWirelessControllers(controllers)) {
            return ControllerState.CONTROLLER_CONFLICT;
        }
        return ControllerValidator.calculateState(controllers);
    }
}
