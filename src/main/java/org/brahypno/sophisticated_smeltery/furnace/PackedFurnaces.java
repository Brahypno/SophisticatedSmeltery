package org.brahypno.sophisticated_smeltery.furnace;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** World-owned structure records shared by every dimension of a save. */
public final class PackedFurnaces extends SavedData {
    public static final String UPGRADE_REFERENCE = "packedFurnaceId";
    private final Map<UUID, CompoundTag> records = new HashMap<>();

    public static PackedFurnaces get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                PackedFurnaces::load, PackedFurnaces::new, "sophisticated_smeltery_packed_furnaces");
    }

    private static PackedFurnaces load(CompoundTag tag) {
        PackedFurnaces store = new PackedFurnaces();
        for (String key : tag.getAllKeys()) {
            store.records.put(UUID.fromString(key), tag.getCompound(key));
        }
        return store;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        records.forEach((id, record) -> tag.put(id.toString(), record.copy()));
        return tag;
    }

    public UUID insert(CompoundTag record) {
        UUID id = UUID.randomUUID();
        records.put(id, record.copy());
        setDirty();
        return id;
    }

    public CompoundTag read(UUID id) {
        CompoundTag record = records.get(id);
        return record == null ? null : record.copy();
    }

    public void update(UUID id, CompoundTag record) {
        records.put(id, record.copy());
        setDirty();
    }

    public void remove(UUID id) {
        if (records.remove(id) != null) setDirty();
    }
}
