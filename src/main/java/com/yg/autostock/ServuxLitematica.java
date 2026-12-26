package com.yg.autostock;

import fi.dy.masa.litematica.data.EntityDataManager;
import fi.dy.masa.litematica.network.ServuxLitematicaPacket;
import fi.dy.masa.malilib.util.data.tag.converter.DataConverterNbt;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/** Isolated optional integration with Litematica's existing Servux connection. */
final class ServuxLitematica implements ServuxQuery.Source {
    private final ClientLevel level;

    ServuxLitematica(ClientLevel level) { this.level = level; }

    @Override
    public boolean available() {
        var manager = EntityDataManager.getInstance();
        return manager.getClientWorld() == level && manager.isEnabled() && manager.hasServuxServer();
    }

    @Override
    public boolean request(BlockPos pos) {
        if (!available()) return false;
        EntityDataManager.getInstance().getNetworkHandler().encodeClientData(ServuxLitematicaPacket.BlockEntityRequest(pos));
        return true;
    }

    @Override
    public ServuxQuery.Snapshot snapshot(BlockPos pos) {
        var entry = EntityDataManager.getInstance().getCache().getBlockEntityPairFromCache(pos);
        return entry == null ? null : new ServuxQuery.Snapshot(entry.time(), DataConverterNbt.toVanillaCompound(entry.data()));
    }
}
