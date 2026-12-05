package org.brahypno.sophisticated_smeltery.furnace;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.fluids.FluidStack;
import org.brahypno.sophisticated_smeltery.SophisticatedSmeltery;
import org.brahypno.sophisticated_smeltery.mixin.HeatingControllerAccess;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeWrapper;
import slimeknights.tconstruct.common.multiblock.IServantLogic;
import slimeknights.tconstruct.smeltery.block.controller.ControllerBlock;
import slimeknights.tconstruct.smeltery.block.component.SearedBlock;
import slimeknights.tconstruct.smeltery.block.entity.ITankBlockEntity;
import slimeknights.tconstruct.smeltery.block.entity.controller.HeatingStructureBlockEntity;
import slimeknights.tconstruct.smeltery.block.entity.multiblock.HeatingStructureMultiblock.StructureData;

public final class FurnaceMigration {
    private static final int MAX_BLOCKS = 32768;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int PREVIEW_TYPES = 6;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private FurnaceMigration() {}

    public static boolean isCandidate(HeatingStructureBlockEntity controller, boolean carrying) {
        BlockState state = controller.getBlockState();
        return state.hasProperty(ControllerBlock.IN_STRUCTURE)
                && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                && ControllerBinding.supports(new ItemStack(state.getBlock()))
                && (carrying || state.getValue(ControllerBlock.IN_STRUCTURE));
    }

    public static String interact(ServerLevel level, Player player, HeatingStructureBlockEntity controller,
                                  MeltingUpgradeWrapper upgrade) {
        if (!allowed(level, player, controller.getBlockPos())) return "permission";
        UUID id = upgrade.packedId();
        if (id == null) return capture(level, player, controller, upgrade);
        if (controller.getStructure() != null || controller.getBlockState().getValue(ControllerBlock.IN_STRUCTURE)) return "occupied";
        return deploy(level, player, controller, upgrade, id);
    }

    private static Map<BlockPos, BlockState> members(ServerLevel level, HeatingStructureBlockEntity controller, StructureData data) {
        Map<BlockPos, BlockState> members = new LinkedHashMap<>();
        data.forEachContained(pos -> {
            if (!pos.equals(controller.getBlockPos())) members.put(pos.immutable(), level.getBlockState(pos));
        });
        return members;
    }

    private static boolean available(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos);
    }

    private static boolean allowed(ServerLevel level, Player player, BlockPos pos) {
        return available(level, pos) && level.mayInteract(player, pos)
                && player.mayUseItemAt(pos, net.minecraft.core.Direction.UP, player.getMainHandItem());
    }

    private static String capture(ServerLevel level, Player player, HeatingStructureBlockEntity controller,
                                  MeltingUpgradeWrapper upgrade) {
        BlockPos anchor = controller.getBlockPos();
        StructureData structure = controller.getStructure();
        if (structure == null || !level.hasChunksAt(structure.getMinPos(), structure.getMaxPos())) return "space";
        var detected = detect(level, controller);
        if (detected == null || !structure.getMinPos().equals(detected.getMinPos())
                || !structure.getMaxPos().equals(detected.getMaxPos())) return "space";
        var blocks = members(level, controller, detected);
        if (blocks.isEmpty() || blocks.size() > MAX_BLOCKS) return "size";

        CompoundTag record = identity(controller);
        record.putIntArray("size", new int[]{detected.getInnerX(), detected.getInnerY(), detected.getInnerZ()});
        record.putLong("innerMin", detected.getMinInside().subtract(anchor).asLong());
        record.putLong("innerMax", detected.getMaxInside().subtract(anchor).asLong());
        CompoundTag contents = contents(controller);
        record.put("contents", contents);
        ListTag palette = new ListTag();
        ListTag entries = new ListTag();
        Map<BlockState, Integer> indices = new LinkedHashMap<>();
        Map<BlockPos, CompoundTag> originalData = new LinkedHashMap<>();
        Map<String, Integer> materials = new LinkedHashMap<>();
        for (var entry : blocks.entrySet()) {
            BlockPos pos = entry.getKey();
            BlockState state = entry.getValue();
            if (!allowed(level, player, pos) || state.getDestroySpeed(level, pos) < 0
                    || MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player))) return "permission";
            var entity = level.getBlockEntity(pos);
            if (entity != null && (!(entity instanceof IServantLogic servant)
                    || !anchor.equals(servant.getMasterPos()))) return "space";
            CompoundTag block = new CompoundTag();
            block.putLong("pos", pos.subtract(anchor).asLong());
            BlockState portableState = state.hasProperty(SearedBlock.IN_STRUCTURE)
                    ? state.setValue(SearedBlock.IN_STRUCTURE, false) : state;
            block.putInt("state", indices.computeIfAbsent(portableState, key -> {
                palette.add(NbtUtils.writeBlockState(key));
                return palette.size() - 1;
            }));
            if (entity != null) {
                CompoundTag data = entity.saveWithoutMetadata();
                originalData.put(pos, data.copy());
                data.remove("masterOffset");
                data.remove("masterBlock");
                block.put("data", data);
                if (entity instanceof ITankBlockEntity tank && !tank.getTank().isEmpty()) {
                    block.put("fuel", tank.getTank().getFluid().writeToNBT(new CompoundTag()));
                }
            }
            materials.merge(net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(state.getBlock().asItem()).toString(), 1, Integer::sum);
            entries.add(block);
        }
        CompoundTag counts = new CompoundTag();
        materials.forEach(counts::putInt);
        record.put("materials", counts);
        record.put("palette", palette);
        record.put("blocks", entries);
        if (!withinLimit(record)) return "size";

        PackedFurnaces store = PackedFurnaces.get(level);
        UUID id = store.insert(record);
        try {
            clear(controller);
            for (BlockPos pos : blocks.keySet()) {
                if (!level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS)) throw new IllegalStateException("Unable to remove " + pos);
            }
            refresh(controller);
            upgrade.setPacked(id, summary(record));
        } catch (RuntimeException failure) {
            blocks.forEach((pos, state) -> restoreBlock(level, pos, state, originalData.get(pos)));
            refresh(controller);
            restoreContents(controller, contents);
            controller.getTank().syncFluids();
            store.remove(id);
            SophisticatedSmeltery.LOGGER.error("Furnace capture rolled back", failure);
            return "space";
        }
        notifyNeighbors(level, blocks);
        controller.getTank().syncFluids();
        return "packed";
    }

    private static String deploy(ServerLevel level, Player player, HeatingStructureBlockEntity controller,
                                 MeltingUpgradeWrapper upgrade, UUID id) {
        PackedFurnaces store = PackedFurnaces.get(level);
        CompoundTag record = store.read(id);
        if (record == null) return "missing";
        CompoundTag identity = identity(controller);
        if (!record.getString("type").equals(identity.getString("type"))) return "type";
        if (!record.getString("facing").equals(identity.getString("facing"))) return "facing";
        if (!isEmpty(controller)) return "occupied";
        BlockPos anchor = controller.getBlockPos();
        ListTag palette = record.getList("palette", Tag.TAG_COMPOUND);
        ListTag entries = record.getList("blocks", Tag.TAG_COMPOUND);
        Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag block = entries.getCompound(i);
            BlockPos pos = anchor.offset(BlockPos.of(block.getLong("pos")));
            if (!available(level, pos) || !level.getBlockState(pos).isAir()) return "space";
            if (!allowed(level, player, pos)) return "permission";
            BlockState state = NbtUtils.readBlockState(level.registryAccess().lookupOrThrow(Registries.BLOCK),
                    palette.getCompound(block.getInt("state")));
            if (state.isAir()) return "missing";
            blocks.put(pos, state);
        }
        if (blocks.isEmpty()) return "missing";
        BlockPos min = anchor;
        BlockPos max = anchor;
        for (BlockPos pos : blocks.keySet()) {
            min = new BlockPos(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()), Math.min(min.getZ(), pos.getZ()));
            max = new BlockPos(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()), Math.max(max.getZ(), pos.getZ()));
        }
        if (!level.hasChunksAt(min, max)) return "space";
        if (!level.getEntitiesOfClass(Player.class, new net.minecraft.world.phys.AABB(min, max.offset(1, 1, 1))).isEmpty()) return "space";
        BlockPos innerMin = anchor.offset(BlockPos.of(record.getLong("innerMin")));
        BlockPos innerMax = anchor.offset(BlockPos.of(record.getLong("innerMax")));
        for (BlockPos pos : BlockPos.betweenClosed(innerMin, innerMax)) {
            if (!level.getBlockState(pos).isAir()) return "space";
        }

        Map<BlockPos, BlockSnapshot> placed = new LinkedHashMap<>();
        try {
            int index = 0;
            for (var entry : blocks.entrySet()) {
                BlockPos pos = entry.getKey();
                BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pos);
                placed.put(pos, snapshot);
                CompoundTag block = entries.getCompound(index++);
                if (!restoreBlock(level, pos, entry.getValue(), block.contains("data") ? block.getCompound("data") : null)) {
                    throw new IllegalStateException("Unable to place " + pos);
                }
            }
            if (MinecraftForge.EVENT_BUS.post(new BlockEvent.EntityMultiPlaceEvent(
                    List.copyOf(placed.values()), controller.getBlockState(), player))) {
                rollbackDeployment(level, controller, placed);
                return "permission";
            }
            refresh(controller);
            StructureData formed = controller.getStructure();
            if (formed == null || !members(level, controller, formed).keySet().equals(blocks.keySet())) {
                rollbackDeployment(level, controller, placed);
                return "space";
            }
            for (int i = 0; i < entries.size(); i++) {
                CompoundTag block = entries.getCompound(i);
                if (!block.contains("fuel")) continue;
                BlockPos pos = anchor.offset(BlockPos.of(block.getLong("pos")));
                FluidStack fluid = FluidStack.loadFluidStackFromNBT(block.getCompound("fuel"));
                if (fluid.isEmpty() || !(level.getBlockEntity(pos) instanceof ITankBlockEntity tank)
                        || fluid.getAmount() > tank.getTank().getCapacity()) {
                    rollbackDeployment(level, controller, placed);
                    return "capacity";
                }
                tank.getTank().setFluid(fluid);
                tank.onTankContentsChanged();
            }
            if (record.contains("contents")) restoreContents(controller, record.getCompound("contents"));
            upgrade.setPacked(null, new CompoundTag());
            store.remove(id);
        } catch (RuntimeException failure) {
            rollbackDeployment(level, controller, placed);
            SophisticatedSmeltery.LOGGER.error("Furnace deployment rolled back", failure);
            return "space";
        }
        notifyNeighbors(level, blocks);
        controller.getTank().syncFluids();
        return "deployed";
    }

    private static void rollbackDeployment(ServerLevel level, HeatingStructureBlockEntity controller,
                                           Map<BlockPos, BlockSnapshot> placed) {
        clear(controller);
        placed.keySet().forEach(pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS));
        refresh(controller);
    }

    public static CompoundTag summary(CompoundTag record) {
        CompoundTag summary = new CompoundTag();
        summary.putString("type", record.getString("type"));
        summary.putIntArray("size", record.getIntArray("size"));
        summary.putInt("count", record.getList("blocks", Tag.TAG_COMPOUND).size());
        summary.putBoolean("merged", record.getBoolean("merged"));
        summary.put("materials", record.getCompound("materials").copy());
        if (record.contains("contents")) {
            CompoundTag contents = record.getCompound("contents");
            Map<String, Long> items = new LinkedHashMap<>();
            for (Tag entry : contents.getCompound("inventory").getList("items", Tag.TAG_COMPOUND)) {
                ItemStack stack = ItemStack.of((CompoundTag)entry);
                if (!stack.isEmpty()) items.merge(net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem()).toString(),
                        (long)stack.getCount(), Long::sum);
            }
            Map<String, Long> fluids = new LinkedHashMap<>();
            for (Tag fluid : contents.getCompound("tank").getList("fluids", Tag.TAG_COMPOUND)) {
                addFluidPreview(fluids, (CompoundTag)fluid);
            }
            for (Tag entry : record.getList("blocks", Tag.TAG_COMPOUND)) {
                CompoundTag block = (CompoundTag)entry;
                if (block.contains("fuel")) addFluidPreview(fluids, block.getCompound("fuel"));
            }
            summary.put("previewItems", packedPreview(items));
            summary.put("previewFluids", packedPreview(fluids));
            summary.putInt("moreTypes", Math.max(0, items.size() - PREVIEW_TYPES) + Math.max(0, fluids.size() - PREVIEW_TYPES));
        }
        return summary;
    }

    private static void addFluidPreview(Map<String, Long> fluids, CompoundTag tag) {
        int amount = tag.getInt("Amount");
        if (amount > 0) fluids.merge(tag.getString("FluidName"), (long)amount, Long::sum);
    }

    private static ListTag packedPreview(Map<String, Long> counts) {
        ListTag list = new ListTag();
        counts.entrySet().stream().limit(PREVIEW_TYPES).forEach(entry -> {
            CompoundTag tag = new CompoundTag();
            tag.putString("id", entry.getKey());
            tag.putLong("amount", entry.getValue());
            list.add(tag);
        });
        return list;
    }

    private static CompoundTag identity(HeatingStructureBlockEntity controller) {
        CompoundTag tag = new CompoundTag();
        BlockState state = controller.getBlockState();
        tag.putString("type", net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(state.getBlock().asItem()).toString());
        tag.putString("facing", state.getValue(BlockStateProperties.HORIZONTAL_FACING).getSerializedName());
        return tag;
    }

    private static CompoundTag contents(HeatingStructureBlockEntity controller) {
        CompoundTag tag = new CompoundTag();
        tag.put("tank", controller.getTank().write(new CompoundTag()));
        var inventory = controller.getMeltingInventory();
        CompoundTag packedInventory = new CompoundTag();
        ListTag items = new ListTag();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (inventory.getStackInSlot(slot).isEmpty()) continue;
            CompoundTag item = inventory.getModule(slot).writeToTag();
            item.putInt("slot", slot);
            items.add(item);
        }
        packedInventory.putBoolean("wideSlots", true);
        packedInventory.put("items", items);
        tag.put("inventory", packedInventory);
        tag.put("burn", controller.getFuelModule().writeToTag(new CompoundTag()));
        return tag;
    }

    private static boolean isEmpty(HeatingStructureBlockEntity controller) {
        if (controller.getTank().getContained() > 0 || controller.getFuelModule().hasFuel()) return false;
        var inventory = controller.getMeltingInventory();
        for (int i = 0; i < inventory.getSlots(); i++) {
            if (!inventory.getStackInSlot(i).isEmpty()) return false;
        }
        return true;
    }

    private static void clear(HeatingStructureBlockEntity controller) {
        controller.getTank().setFluids(List.of());
        var inventory = controller.getMeltingInventory();
        for (int i = 0; i < inventory.getSlots(); i++) inventory.setStackInSlot(i, ItemStack.EMPTY);
        CompoundTag burn = new CompoundTag();
        burn.putInt("fuel", 0);
        burn.putInt("temperature", 0);
        burn.putInt("rate", 0);
        controller.getFuelModule().readFromTag(burn);
        controller.setChanged();
    }

    private static void restoreContents(HeatingStructureBlockEntity controller, CompoundTag contents) {
        controller.getTank().read(contents.getCompound("tank"));
        var inventory = controller.getMeltingInventory();
        CompoundTag savedInventory = contents.getCompound("inventory");
        if (savedInventory.getBoolean("wideSlots")) {
            ListTag items = savedInventory.getList("items", Tag.TAG_COMPOUND);
            for (int i = 0; i < items.size(); i++) {
                CompoundTag item = items.getCompound(i);
                int slot = item.getInt("slot");
                if (!inventory.validSlot(slot)) throw new IllegalStateException("Missing deployed melting slot " + slot);
                inventory.getModule(slot).readFromTag(item);
            }
        } else {
            inventory.readFromTag(savedInventory);
        }
        controller.getFuelModule().readFromTag(contents.getCompound("burn"));
        controller.setChanged();
    }

    private static StructureData detect(ServerLevel level, HeatingStructureBlockEntity controller) {
        return ((HeatingControllerAccess)controller).sophisticatedsmeltery$getMultiblock().detectMultiblock(
                level, controller.getBlockPos(), controller.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING));
    }

    private static void refresh(HeatingStructureBlockEntity controller) {
        ((HeatingControllerAccess)controller).sophisticatedsmeltery$checkStructure();
    }

    private static boolean restoreBlock(ServerLevel level, BlockPos pos, BlockState state, CompoundTag tag) {
        boolean changed = level.setBlock(pos, state, FLAGS);
        if (tag != null && level.getBlockEntity(pos) != null) {
            level.getBlockEntity(pos).load(tag.copy());
            level.getBlockEntity(pos).setChanged();
            level.sendBlockUpdated(pos, state, level.getBlockState(pos), Block.UPDATE_CLIENTS);
        }
        return changed || level.getBlockState(pos).is(state.getBlock());
    }

    private static void notifyNeighbors(ServerLevel level, Map<BlockPos, BlockState> blocks) {
        blocks.forEach((pos, state) -> level.updateNeighborsAt(pos, state.getBlock()));
    }

    private static boolean withinLimit(CompoundTag tag) {
        try (var out = new DataOutputStream(new OutputStream() {
            private int remaining = MAX_BYTES;
            @Override public void write(int value) throws IOException { writeCount(1); }
            @Override public void write(byte[] data, int offset, int length) throws IOException { writeCount(length); }
            private void writeCount(int size) throws IOException {
                remaining -= size;
                if (remaining < 0) throw new IOException("Furnace record exceeds the NBT budget");
            }
        })) {
            NbtIo.write(tag, out);
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    public static Component message(String key, Object... args) {
        return Component.translatable("gui.sophisticated_smeltery.migration." + key, args);
    }
}
