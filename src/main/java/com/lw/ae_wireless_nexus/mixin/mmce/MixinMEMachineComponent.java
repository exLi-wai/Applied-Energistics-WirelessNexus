package com.lw.ae_wireless_nexus.mixin.mmce;

import com.lw.ae_wireless_nexus.integration.mmce.IMMCEWirelessHost;
import com.lw.ae_wireless_nexus.integration.mmce.MMCEWirelessEndpoint;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "github.kasuminova.mmce.common.tile.base.MEMachineComponent", remap = false)
public abstract class MixinMEMachineComponent implements IMMCEWirelessHost {
    @Unique
    private MMCEWirelessEndpoint aeWirelessNexus$endpoint;

    @Override
    public MMCEWirelessEndpoint aeWirelessNexus$getWirelessEndpoint() {
        if (aeWirelessNexus$endpoint == null) {
            aeWirelessNexus$endpoint = new MMCEWirelessEndpoint((TileEntity) (Object) this);
        }
        return aeWirelessNexus$endpoint;
    }

    @Inject(method = {"readCustomNBT", "loadTag"}, at = @At("RETURN"), remap = false, require = 0)
    private void aeWirelessNexus$readWirelessData(NBTTagCompound tag, CallbackInfo ci) {
        // NBT is read before world/capability attachment. The plugin already verified the AE2S port.
        if (tag.hasKey("AEWirelessNexusTarget") || tag.hasKey("AEWirelessNexusPlayer")) {
            aeWirelessNexus$getWirelessEndpoint().readFromNBT(tag);
        }
    }

    @Inject(method = {"writeCustomNBT", "saveAdditional"}, at = @At("RETURN"), remap = false, require = 0)
    private void aeWirelessNexus$writeWirelessData(NBTTagCompound tag, CallbackInfo ci) {
        if (aeWirelessNexus$endpoint != null || MMCEWirelessEndpoint.isSupported((TileEntity) (Object) this)) {
            aeWirelessNexus$getWirelessEndpoint().writeToNBT(tag);
        }
    }

    @Inject(method = {"validate", "func_145829_t", "clearRemoved", "onReady"},
        at = @At("RETURN"), remap = false, require = 0)
    private void aeWirelessNexus$validateWirelessEndpoint(CallbackInfo ci) {
        if (MMCEWirelessEndpoint.isSupported((TileEntity) (Object) this)) {
            aeWirelessNexus$getWirelessEndpoint().validate();
        }
    }

    @Inject(method = {"onChunkUnload", "onChunkUnloaded"}, at = @At("HEAD"), remap = false, require = 0)
    private void aeWirelessNexus$unloadWirelessEndpoint(CallbackInfo ci) {
        if (aeWirelessNexus$endpoint != null) aeWirelessNexus$endpoint.unload();
    }

    @Inject(method = {"invalidate", "func_145843_s", "setRemoved"},
        at = @At("HEAD"), remap = false, require = 0)
    private void aeWirelessNexus$invalidateWirelessEndpoint(CallbackInfo ci) {
        if (aeWirelessNexus$endpoint != null) aeWirelessNexus$endpoint.unload();
    }
}
