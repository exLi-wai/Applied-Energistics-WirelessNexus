package github.kasuminova.mmce.common.tile;

import ae2.api.networking.IGridNode;
import ae2.api.networking.IInWorldGridNodeHost;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;

/** Test-only supported MMCE host, without requiring MMCE or its mixins. */
public final class MEItemInputBus extends TileEntity implements IInWorldGridNodeHost {
    public IGridNode node;

    @Override
    public IGridNode getGridNode(EnumFacing side) {
        return node;
    }
}
