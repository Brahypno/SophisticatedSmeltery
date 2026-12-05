package org.brahypno.sophisticated_smeltery.upgrade;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.templates.FluidTank;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.wrapper.CombinedInvWrapper;
import net.minecraftforge.registries.ForgeRegistries;
import org.brahypno.sophisticated_smeltery.compat.StorageCompat;
import org.brahypno.sophisticated_smeltery.furnace.MobMelting;
import net.minecraftforge.fml.ModList;
import net.p3pp3rf1y.sophisticatedcore.api.IStorageWrapper;
import net.p3pp3rf1y.sophisticatedcore.api.IStorageFluidHandler;
import net.p3pp3rf1y.sophisticatedcore.upgrades.IStackableContentsUpgrade;
import net.p3pp3rf1y.sophisticatedcore.upgrades.ITickableUpgrade;
import net.p3pp3rf1y.sophisticatedcore.upgrades.UpgradeWrapperBase;
import net.p3pp3rf1y.sophisticatedcore.upgrades.tank.TankUpgradeItem;
import net.p3pp3rf1y.sophisticatedcore.upgrades.tank.TankUpgradeWrapper;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import org.brahypno.sophisticated_smeltery.furnace.FurnaceMigration;
import org.brahypno.sophisticated_smeltery.furnace.PackedFurnaces;
import org.brahypno.sophisticated_smeltery.mixin.RenderInfoAccess;
import org.brahypno.sophisticated_smeltery.furnace.NativeFurnace;
import org.brahypno.sophisticated_smeltery.furnace.PortableMobMelting;
import org.brahypno.sophisticated_smeltery.furnace.UpgradeTankHandler;
import org.brahypno.sophisticated_smeltery.furnace.FurnaceFluidHandler;
import org.brahypno.sophisticated_smeltery.furnace.FluidStorageUpgrade;
import slimeknights.tconstruct.smeltery.block.entity.tank.SmelteryTank;
import slimeknights.tconstruct.library.utils.NBTTags;
import slimeknights.tconstruct.library.recipe.fuel.MeltingFuelLookup;
import slimeknights.mantle.fluid.FluidTransferHelper;
import slimeknights.mantle.fluid.transfer.FluidContainerTransferManager;
import slimeknights.mantle.fluid.transfer.IFluidContainerTransfer.TransferDirection;

public final class MeltingUpgradeWrapper extends UpgradeWrapperBase<MeltingUpgradeWrapper, MeltingUpgradeItem>
        implements ITickableUpgrade, IStackableContentsUpgrade, FluidStorageUpgrade {
    @Nullable private final NativeFurnace furnace;
    // Inactive upgrades expose no fluid capacity and never notify a tank parent.
    private final SmelteryTank<?> emptyTank = new SmelteryTank<>(null);
    @Nullable private final MobMelting mobMelting;
    private final ItemStackHandler components;
    private final ItemStackHandler containers;
    private ItemStackHandler virtualComponents = new ItemStackHandler(0);
    private final List<FluidTank> importedFuel = new ArrayList<>();
    private boolean transferring;
    private boolean loading = true;
    private boolean dirty;
    private boolean renderedActive;
    private boolean checkedLegacyPackedSummary;
    private int lastMaterials = -1;
    private double lastCapacityMultiplier = -1;
    private int[] inputSlots = new int[0];
    private int firstInputSlot = -1;
    private int lastContainerFluidRevision = -1;

    public MeltingUpgradeWrapper(IStorageWrapper storage, ItemStack upgrade, Consumer<ItemStack> save) {
        super(storage, upgrade, save);
        renderedActive = ControllerBinding.isActive(upgrade);
        CompoundTag tag = upgrade.getTag();
        CompoundTag state = tag == null ? new CompoundTag() : tag.getCompound(ControllerBinding.STATE);
        var controller = ControllerBinding.create(ControllerBinding.getController(upgrade));
        furnace = controller == null ? null : new NativeFurnace(controller, state, this::fuelSources, () -> dirty = true);
        mobMelting = ModList.get().isLoaded("sophisticatedbackpacks") ? new PortableMobMelting(this, state) : null;
        components = new ItemStackHandler(9) {
            @Override public boolean isItemValid(int slot, ItemStack stack) { return furnace != null && furnace.acceptsMaterial(stack); }
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                ItemStack result = super.extractItem(slot, amount, true);
                if (!result.isEmpty() && !fitsAfterRemoving(result.getCount())) return ItemStack.EMPTY;
                return super.extractItem(slot, amount, simulate);
            }
            @Override protected void onContentsChanged(int slot) {
                if (!loading && furnace != null) {
                    updateCapacity();
                    updateHeatComponents();
                    persist();
                }
            }
        };
        containers = new ItemStackHandler(2) {
            @Override public boolean isItemValid(int slot, ItemStack stack) {
                return isOperational() && slot == 0 && (FluidContainerTransferManager.INSTANCE.mayHaveTransfer(stack)
                        || stack.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).isPresent());
            }
            @Override protected void onContentsChanged(int slot) {
                if (!loading && !transferring) { transferContainer(); persist(); }
            }
        };
        // Keep unknown item/fluid IDs in their original NBT while the controller is absent.
        if (furnace != null) {
            if (state.contains("components")) components.deserializeNBT(state.getCompound("components"));
            if (state.contains("containers")) containers.deserializeNBT(state.getCompound("containers"));
            for (Tag tagEntry : state.getList("importedFuel", Tag.TAG_COMPOUND)) {
                addImportedFuel(FluidStack.loadFluidStackFromNBT((CompoundTag)tagEntry));
            }
        }
        loadVirtualComponents();
        loading = false;
        if (furnace != null) updateHeatComponents();
        applyTransmuteControls();
    }

    public ItemStackHandler getComponents() { return components; }
    public ItemStackHandler getContainers() { return containers; }
    public boolean isOperational() { return furnace != null; }
    public boolean supportsMigration() { return isOperational() && ((MeltingUpgradeItem)upgrade.getItem()).isAdvanced(); }
    @Nullable public UUID packedId() {
        CompoundTag tag = upgrade.getTag();
        return tag != null && tag.hasUUID(PackedFurnaces.UPGRADE_REFERENCE) ? tag.getUUID(PackedFurnaces.UPGRADE_REFERENCE) : null;
    }

    public CompoundTag packedSummary() {
        return upgrade.getTag() == null ? new CompoundTag() : upgrade.getTag().getCompound("packedFurnaceSummary");
    }

    public ItemStack packedController() {
        var id = ResourceLocation.tryParse(packedSummary().getString("type"));
        return id == null || !ForgeRegistries.ITEMS.containsKey(id) ? ItemStack.EMPTY : new ItemStack(ForgeRegistries.ITEMS.getValue(id));
    }

    public boolean canMergePacked() {
        return supportsMigration() && packedId() != null
                && packedController().is(ControllerBinding.getController(upgrade).getItem());
    }

    public void setPacked(@Nullable UUID id, CompoundTag summary) {
        CompoundTag tag = upgrade.getOrCreateTag();
        if (id == null) {
            tag.remove(PackedFurnaces.UPGRADE_REFERENCE);
            tag.remove("packedFurnaceSummary");
        } else {
            tag.putUUID(PackedFurnaces.UPGRADE_REFERENCE, id);
            tag.put("packedFurnaceSummary", summary);
        }
        loadVirtualComponents();
        updateCapacity();
        updateHeatComponents();
        persist();
    }

    private void loadVirtualComponents() {
        CompoundTag summary = packedSummary();
        CompoundTag counts = permanentMaterials().copy();
        if (summary.getBoolean("merged")) addMaterialCounts(counts, summary.getCompound("materials"));
        virtualComponents = new ItemStackHandler(counts.getAllKeys().size());
        int slot = 0;
        for (String key : counts.getAllKeys()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id != null && ForgeRegistries.ITEMS.containsKey(id)) {
                virtualComponents.setStackInSlot(slot++, new ItemStack(ForgeRegistries.ITEMS.getValue(id), counts.getInt(key)));
            }
        }
    }

    private void updateHeatComponents() {
        furnace.updateHeatComponents(new CombinedInvWrapper(components, virtualComponents));
    }

    public int packedCapacityContribution() {
        if (!packedSummary().getBoolean("merged") || furnace == null) return 0;
        return getTank().getCapacity() - capacityFor(baseMaterialCount());
    }

    public int capacityAfterPackedMerge() {
        return capacityFor(baseMaterialCount() + acceptedPackedMaterials(packedSummary().getCompound("materials")));
    }

    public int capacityAfterPackedAbsorption() {
        var planned = planComponents(packedSummary().getCompound("materials"), new ArrayList<>());
        return planned == null ? 0 : capacityFor(materialCount(planned) + acceptedPackedMaterials(permanentMaterials()));
    }

    private CompoundTag permanentMaterials() {
        return upgrade.hasTag() ? upgrade.getTag().getCompound(ControllerBinding.PERMANENT_MATERIALS) : new CompoundTag();
    }

    private int baseMaterialCount() {
        return materialCount(components) + acceptedPackedMaterials(permanentMaterials());
    }

    private static void addMaterialCounts(CompoundTag destination, CompoundTag added) {
        for (String key : added.getAllKeys()) {
            long count = (long)destination.getInt(key) + added.getInt(key);
            destination.putInt(key, (int)Math.min(Integer.MAX_VALUE, count));
        }
    }

    private int acceptedPackedMaterials(CompoundTag counts) {
        int materials = 0;
        for (String key : counts.getAllKeys()) {
            var item = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse(key));
            if (item != null && furnace.acceptsMaterial(new ItemStack(item))) materials += counts.getInt(key);
        }
        return materials;
    }

    public String togglePacked(ServerLevel level) {
        if (!canMergePacked()) return "type";
        UUID id = packedId();
        PackedFurnaces store = PackedFurnaces.get(level);
        CompoundTag record = store.read(id);
        if (record == null) return "missing";
        if (!record.getString("type").equals(ForgeRegistries.ITEMS.getKey(ControllerBinding.getController(upgrade).getItem()).toString())) return "type";
        if (record.getBoolean("merged")) {
            record.putBoolean("merged", false);
            store.update(id, record);
            setPacked(id, FurnaceMigration.summary(record));
            return "unmerged";
        }
        return mergePacked(store, id, record, false);
    }

    public String absorbPacked(ServerLevel level) {
        if (!canMergePacked()) return "type";
        UUID id = packedId();
        PackedFurnaces store = PackedFurnaces.get(level);
        CompoundTag record = store.read(id);
        if (record == null) return "missing";
        if (!record.getString("type").equals(ForgeRegistries.ITEMS.getKey(ControllerBinding.getController(upgrade).getItem()).toString())) return "type";
        return mergePacked(store, id, record, true);
    }

    @Nullable
    private ItemStackHandler planComponents(CompoundTag counts, List<ItemStack> overflow) {
        var planned = new ItemStackHandler(components.getSlots()) {
            @Override public boolean isItemValid(int slot, ItemStack stack) { return components.isItemValid(slot, stack); }
        };
        for (int slot = 0; slot < components.getSlots(); slot++) {
            planned.setStackInSlot(slot, components.getStackInSlot(slot).copy());
        }
        for (String key : counts.getAllKeys().stream().sorted().toList()) {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null || !ForgeRegistries.ITEMS.containsKey(id)) return null;
            ItemStack stack = new ItemStack(ForgeRegistries.ITEMS.getValue(id), counts.getInt(key));
            if (stack.isEmpty()) return null;
            ItemStack remaining = ItemHandlerHelper.insertItemStacked(planned, stack, false);
            if (!remaining.isEmpty()) overflow.add(remaining);
        }
        return planned;
    }

    private String mergePacked(PackedFurnaces store, UUID id, CompoundTag record, boolean permanent) {
        var componentOverflow = new ArrayList<ItemStack>();
        CompoundTag packedMaterials = record.getCompound("materials");
        var plannedComponents = permanent ? planComponents(packedMaterials, componentOverflow) : components;
        if (plannedComponents == null) return "missing";
        int materials = permanent ? materialCount(plannedComponents) + acceptedPackedMaterials(permanentMaterials())
                : baseMaterialCount() + acceptedPackedMaterials(packedMaterials);
        int capacity = capacityFor(materials);
        CompoundTag contents = record.getCompound("contents");
        List<FluidStack> incoming = new ArrayList<>();
        boolean redistribute = permanent && getTank().getContained() > capacity;
        if (redistribute) getTank().getFluids().stream().map(FluidStack::copy).forEach(incoming::add);
        for (Tag entry : contents.getCompound("tank").getList("fluids", Tag.TAG_COMPOUND)) {
            FluidStack stack = FluidStack.loadFluidStackFromNBT((CompoundTag)entry);
            if (stack.isEmpty()) return "missing";
            incoming.add(stack);
        }
        List<FluidStack> incomingFuel = new ArrayList<>();
        ListTag blocks = record.getList("blocks", Tag.TAG_COMPOUND);
        for (Tag entry : blocks) {
            CompoundTag block = (CompoundTag)entry;
            if (!block.contains("fuel")) continue;
            FluidStack fluid = FluidStack.loadFluidStackFromNBT(block.getCompound("fuel"));
            // Leave an unavailable fluid in the packed tank until its mod is present.
            if (fluid.isEmpty()) return "missing";
            if (MeltingFuelLookup.isFuel(fluid.getFluid())) incomingFuel.add(fluid);
            else incoming.add(fluid);
            block.getCompound("data").remove(NBTTags.TANK);
            block.remove("fuel");
        }
        List<FluidStack> furnaceFills = new ArrayList<>();
        Map<TankUpgradeWrapper, FluidStack> tankFills = new LinkedHashMap<>();
        int furnaceRoom = redistribute ? capacity : Math.max(0, capacity - getTank().getContained());
        if (!planLiquidFills(incoming, furnaceRoom, furnaceFills, tankFills)) return "capacity";
        var items = contents.getCompound("inventory").getList("items", Tag.TAG_COMPOUND).stream()
                .map(entry -> ItemStack.of((CompoundTag)entry)).toList();
        Map<Integer, ItemStack> inputs = new LinkedHashMap<>();
        if (!planStorageItems(items, slotCount(furnace.calculate(materials).volume()), inputs)
                || !planStorageItems(componentOverflow, 0, inputs)) return "capacity";

        incomingFuel.forEach(this::addImportedFuel);
        if (permanent) {
            loading = true;
            try {
                for (int slot = 0; slot < components.getSlots(); slot++) components.setStackInSlot(slot, plannedComponents.getStackInSlot(slot));
            } finally {
                loading = false;
            }
            setPacked(null, new CompoundTag());
        } else {
            record.remove("contents");
            record.putBoolean("merged", true);
            store.update(id, record);
            setPacked(id, FurnaceMigration.summary(record));
        }
        var inventory = storageWrapper.getInventoryHandler();
        inputs.forEach(inventory::setStackInSlot);
        if (redistribute) {
            getTank().setFluids(furnaceFills);
            getTank().syncFluids();
        } else {
            for (FluidStack stack : furnaceFills) getTank().fill(stack, IFluidHandler.FluidAction.EXECUTE);
        }
        tankFills.forEach((tank, stack) -> tank.fill(stack, IFluidHandler.FluidAction.EXECUTE, true));
        if (contents.contains("burn")) furnace.fuel().importBurn(contents.getCompound("burn"));
        persist();
        if (permanent) store.remove(id);
        return permanent ? "absorbed" : "merged";
    }

    private boolean planLiquidFills(List<FluidStack> incoming, int furnaceRoom, List<FluidStack> furnaceFills,
                                    Map<TankUpgradeWrapper, FluidStack> tankFills) {
        var tanks = List.copyOf(storageWrapper.getUpgradeHandler().getTypeWrappers(TankUpgradeItem.TYPE));
        for (FluidStack stack : incoming) {
            int forFurnace = Math.min(furnaceRoom, stack.getAmount());
            if (forFurnace > 0) furnaceFills.add(new FluidStack(stack, forFurnace));
            furnaceRoom -= forFurnace;
            int remaining = stack.getAmount() - forFurnace;
            remaining = planTankFills(tanks, tankFills, stack, remaining, false);
            remaining = planTankFills(tanks, tankFills, stack, remaining, true);
            if (remaining != 0) return false;
        }
        return true;
    }

    private int planTankFills(List<TankUpgradeWrapper> tanks, Map<TankUpgradeWrapper, FluidStack> plan, FluidStack fluid,
                              int remaining, boolean emptyTanks) {
        for (var tank : tanks) {
            if (remaining == 0) break;
            FluidStack planned = plan.getOrDefault(tank, FluidStack.EMPTY);
            FluidStack present = planned.isEmpty() ? tank.getContents() : planned;
            if (present.isEmpty() != emptyTanks || !present.isEmpty() && !present.isFluidEqual(fluid)) continue;
            int requested = (int)Math.min(Integer.MAX_VALUE, (long)planned.getAmount() + remaining);
            int accepted = tank.fill(new FluidStack(fluid, requested), IFluidHandler.FluidAction.SIMULATE, true);
            if (accepted <= planned.getAmount()) continue;
            remaining -= accepted - planned.getAmount();
            plan.put(tank, new FluidStack(fluid, accepted));
        }
        return remaining;
    }

    private boolean planStorageItems(List<ItemStack> stacks, int slots, Map<Integer, ItemStack> plan) {
        if (stacks.isEmpty()) return true;
        var inventory = storageWrapper.getInventoryHandler();
        int first = areMeltingSlotsAtEnd() ? inventory.getSlots() - slots : 0;
        List<Integer> slotOrder = new ArrayList<>(inventory.getSlots());
        for (int slot = first; slot < first + slots; slot++) slotOrder.add(slot);
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (slot < first || slot >= first + slots) slotOrder.add(slot);
        }
        for (ItemStack stack : stacks) {
            ItemStack remaining = stack.copy();
            for (int slot : slotOrder) {
                if (remaining.isEmpty()) break;
                if (!inventory.isSlotAccessible(slot)) continue;
                ItemStack existing = plan.getOrDefault(slot, inventory.getStackInSlot(slot));
                if (!existing.isEmpty() && !ItemStack.isSameItemSameTags(existing, remaining)) continue;
                if (!inventory.isItemValid(slot, remaining)) continue;
                int limit = inventory.getStackLimit(slot, remaining);
                int count = Math.min(remaining.getCount(), limit - existing.getCount());
                if (count <= 0) continue;
                plan.put(slot, remaining.copyWithCount(existing.getCount() + count));
                remaining.shrink(count);
            }
            if (!remaining.isEmpty()) return false;
        }
        return true;
    }

    private void addImportedFuel(FluidStack stack) {
        if (stack.isEmpty()) return;
        for (FluidTank tank : importedFuel) {
            if (tank.getFluid().isFluidEqual(stack) && Integer.MAX_VALUE - tank.getFluidAmount() >= stack.getAmount()) {
                int amount = tank.getFluidAmount() + stack.getAmount();
                tank.setCapacity(amount);
                tank.setFluid(new FluidStack(stack, amount));
                return;
            }
        }
        FluidTank tank = new FluidTank(stack.getAmount()) {
            @Override public int fill(FluidStack resource, FluidAction action) { return 0; }
            @Override protected void onContentsChanged() { dirty = true; }
        };
        tank.setFluid(stack.copy());
        importedFuel.add(tank);
    }
    public boolean hasTransmuteControls() { return furnace != null && furnace.isTransmute() && ((MeltingUpgradeItem)upgrade.getItem()).isAdvanced(); }
    public int getTransmuteMode() { return hasTransmuteControls() && upgrade.hasTag() ? Math.floorMod(upgrade.getTag().getInt("transmuteMode"), 3) : 0; }
    public boolean isTransmuteAlloying() { return hasTransmuteControls() && upgrade.hasTag() && upgrade.getTag().getBoolean("transmuteAlloying"); }
    private void applyTransmuteControls() {
        if (furnace != null) furnace.setTransmuteControls(getTransmuteMode(), isTransmuteAlloying());
    }
    public void cycleTransmuteMode() {
        if (!hasTransmuteControls()) return;
        upgrade.getOrCreateTag().putInt("transmuteMode", (getTransmuteMode() + 1) % 3);
        applyTransmuteControls();
        persist();
    }
    public void toggleTransmuteAlloying() {
        if (!hasTransmuteControls()) return;
        upgrade.getOrCreateTag().putBoolean("transmuteAlloying", !isTransmuteAlloying());
        applyTransmuteControls();
        persist();
    }
    @Nullable public NativeFurnace getFurnace() { return furnace; }
    public IStorageWrapper getStorage() { return storageWrapper; }
    public SmelteryTank<?> getTank() { return furnace == null ? emptyTank : furnace.controller().getTank(); }
    @Override public IStorageFluidHandler wrapHandler(@Nullable IStorageFluidHandler handler, ItemStack backpack) {
        return new FurnaceFluidHandler(this, handler, backpack);
    }
    // Keep the wrapper ticking so the explicit heating switch can still cool items.
    @Override public boolean canBeDisabled() { return false; }
    public boolean isHeating() { return isOperational() && (upgrade.getTag() == null || !upgrade.getTag().contains("heating") || upgrade.getTag().getBoolean("heating")); }

    public void setHeating(boolean value) { if (!isOperational()) return; upgrade.getOrCreateTag().putBoolean("heating", value); persist(); }
    public TransferDirection getTransferDirection() {
        int mode = upgrade.getOrCreateTag().getInt("bucketMode");
        return switch (mode) { case 1 -> TransferDirection.EMPTY_ITEM; case 2 -> TransferDirection.FILL_ITEM; default -> TransferDirection.AUTO; };
    }
    public void cycleTransferDirection() {
        if (!isOperational()) return;
        upgrade.getOrCreateTag().putInt("bucketMode", (upgrade.getOrCreateTag().getInt("bucketMode") + 1) % 3);
        transferContainer();
        persist();
    }
    public void transferContainer() {
        if (!isOperational() || !net.minecraftforge.fml.util.thread.EffectiveSide.get().isServer() || loading || transferring || containers.getStackInSlot(0).isEmpty() || !containers.getStackInSlot(1).isEmpty()) return;
        transferring = true;
        try {
            ItemStack input = containers.getStackInSlot(0).copy();
            var result = FluidTransferHelper.interactWithStack(getTank(), input, getTransferDirection());
            if (result != null) {
                containers.setStackInSlot(0, input);
                containers.setStackInSlot(1, result.stack());
            }
        } finally { transferring = false; }
    }

    private int materialCount() {
        return materialCount(components) + countMaterials(virtualComponents);
    }

    private int materialCount(ItemStackHandler realComponents) {
        return 1 + countMaterials(realComponents); // The bound controller is one of the structure blocks.
    }

    private int countMaterials(ItemStackHandler handler) {
        int count = 0;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (furnace.acceptsMaterial(stack)) count += stack.getCount();
        }
        return count;
    }

    private double capacityMultiplier() { return StorageCompat.tankMultiplier(storageWrapper); }

    private void updateCapacity() {
        int count = materialCount();
        double multiplier = capacityMultiplier();
        if (count != lastMaterials || multiplier != lastCapacityMultiplier) {
            furnace.resize(count, multiplier);
            lastMaterials = count;
            lastCapacityMultiplier = multiplier;
            updateHeatComponents();
        }
    }

    private boolean fitsAfterRemoving(int count) {
        if (furnace == null) return true;
        int capacity = capacityFor(materialCount() - count);
        return getTank().getContained() <= capacity;
    }

    public int getMeltingSlotCount() {
        if (furnace == null) return 0;
        return slotCount(furnace.dimensions().volume());
    }

    private int capacityFor(int materials) {
        return (int)Math.min(Integer.MAX_VALUE, furnace.calculate(materials).capacity() * capacityMultiplier());
    }

    private int slotCount(int volume) {
        long slots = (long)Math.min(Integer.MAX_VALUE, volume * storageWrapper.getInventoryHandler().getStackSizeMultiplier());
        return (int)Math.min(slots, storageWrapper.getInventoryHandler().getSlots());
    }

    public boolean areMeltingSlotsAtEnd() {
        return upgrade.hasTag() && upgrade.getTag().getBoolean("meltingSlotsAtEnd");
    }

    public void toggleMeltingSlotPosition() {
        if (!isOperational()) return;
        upgrade.getOrCreateTag().putBoolean("meltingSlotsAtEnd", !areMeltingSlotsAtEnd());
        persist();
    }

    public int getFirstMeltingSlot() {
        return areMeltingSlotsAtEnd() ? storageWrapper.getInventoryHandler().getSlots() - getMeltingSlotCount() : 0;
    }

    public boolean isMeltingSlot(int slot) {
        int first = getFirstMeltingSlot();
        return slot >= first && slot < first + getMeltingSlotCount();
    }

    @Override public void tick(@Nullable Entity entity, Level level, BlockPos pos) {
        if (level.isClientSide || furnace == null) return;
        if (!checkedLegacyPackedSummary && level instanceof ServerLevel server) {
            checkedLegacyPackedSummary = true;
            UUID id = packedId();
            CompoundTag summary = packedSummary();
            if (id != null && !summary.getBoolean("merged") && !summary.contains("previewItems")) {
                CompoundTag record = PackedFurnaces.get(server).read(id);
                if (record != null) setPacked(id, FurnaceMigration.summary(record));
            }
        }
        if (furnace.refreshRecipes()) lastMaterials = -1;
        updateCapacity();
        restoreImportedNonFuel();
        int count = getMeltingSlotCount();
        int first = getFirstMeltingSlot();
        if (firstInputSlot != first || inputSlots.length != count) {
            firstInputSlot = first;
            inputSlots = new int[count];
            for (int index = 0; index < count; index++) inputSlots[index] = first + index;
            dirty = true;
        }
        furnace.bindInputs(level, storageWrapper.getInventoryHandler(), inputSlots);
        if ((level.getGameTime() & 3) == 0 || (level.getGameTime() & 3) == 1) furnace.refreshInputs();
        furnace.tick(isHeating() && furnace.dimensions().volume() > 0, level.getGameTime());
        if (mobMelting != null && level instanceof net.minecraft.server.level.ServerLevel server) mobMelting.tick(entity, server, pos);
        // Retry a waiting container only when fluid contents/order actually change.
        // Recipe progress and fuel burning must not cause repeated container lookups.
        if (lastContainerFluidRevision != furnace.fluidRevision()) {
            transferContainer();
            lastContainerFluidRevision = furnace.fluidRevision();
        }
        if (dirty) persist();
    }

    public List<IFluidHandler> getBackpackTanks() {
        List<IFluidHandler> result = new ArrayList<>();
        storageWrapper.getUpgradeHandler().getTypeWrappers(TankUpgradeItem.TYPE)
                .forEach(tank -> result.add(new UpgradeTankHandler(tank)));
        return result;
    }

    public List<IFluidHandler> getInternalFuelTanks() {
        List<IFluidHandler> result = new ArrayList<>();
        if (furnace == null) return result;
        for (int slot = 0; slot < components.getSlots(); slot++) {
            ItemStack stack = components.getStackInSlot(slot);
            if (furnace.isFuelTank(stack)) stack.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).ifPresent(result::add);
        }
        return result;
    }

    private List<IFluidHandler> fuelSources() {
        List<IFluidHandler> result = getInternalFuelTanks();
        result.addAll(getImportedFuelTanks());
        result.addAll(getBackpackTanks());
        return result;
    }

    public List<IFluidHandler> getImportedFuelTanks() {
        return importedFuel.stream().filter(tank -> !tank.isEmpty() && MeltingFuelLookup.isFuel(tank.getFluid().getFluid()))
                .map(IFluidHandler.class::cast).toList();
    }

    private void restoreImportedNonFuel() {
        for (FluidTank source : importedFuel) {
            FluidStack fluid = source.getFluid();
            if (fluid.isEmpty() || MeltingFuelLookup.isFuel(fluid.getFluid())) continue;
            // Keep old imports recoverable even when the furnace is already over capacity.
            int recoverable = Math.min(fluid.getAmount(), Integer.MAX_VALUE - getTank().getContained());
            if (recoverable == 0) continue;
            var fluids = new ArrayList<>(getTank().getFluids());
            int existing = -1;
            for (int index = 0; index < fluids.size(); index++) {
                if (fluids.get(index).isFluidEqual(fluid)) { existing = index; break; }
            }
            if (existing < 0) fluids.add(new FluidStack(fluid, recoverable));
            else fluids.set(existing, new FluidStack(fluid, fluids.get(existing).getAmount() + recoverable));
            getTank().setFluids(fluids);
            source.drain(recoverable, IFluidHandler.FluidAction.EXECUTE);
        }
    }

    public boolean canRemove() {
        if (furnace == null) return true;
        if (getTank().getContained() > 0) return false;
        for (int slot = 0; slot < components.getSlots(); slot++) {
            IFluidHandler handler = components.getStackInSlot(slot).getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).orElse(null);
            if (handler != null) {
                for (int tank = 0; tank < handler.getTanks(); tank++) if (!handler.getFluidInTank(tank).isEmpty()) return false;
            }
        }
        return true;
    }

    @Override public int getMinimumMultiplierRequired() {
        if (furnace == null) return 1;
        int volume = getTank().getContained();
        int base = furnace.baseCapacity();
        if (volume <= base) return 1;
        double ratio = StorageCompat.tankRatio(storageWrapper);
        if (base == 0 || ratio == 0) return Integer.MAX_VALUE;
        return (int)Math.min(Integer.MAX_VALUE, Math.ceil(1 + ((double)volume / base - 1) / ratio));
    }

    public void moveFluidToBottom(int index) {
        if (index >= 0 && index < getTank().getFluids().size()) {
            getTank().moveFluidToBottom(index);
            persist();
        }
    }

    public void transferBackpackTank(int index, boolean intoFurnace) {
        List<IFluidHandler> tanks = getBackpackTanks();
        if (index < 0 || index >= tanks.size()) return;
        IFluidHandler source = intoFurnace ? tanks.get(index) : getTank();
        IFluidHandler target = intoFurnace ? getTank() : tanks.get(index);
        FluidStack possible = source.drain(1000, IFluidHandler.FluidAction.SIMULATE);
        int accepted = target.fill(possible, IFluidHandler.FluidAction.SIMULATE);
        if (accepted <= 0) return;
        FluidStack drained = source.drain(new FluidStack(possible, accepted), IFluidHandler.FluidAction.EXECUTE);
        int filled = target.fill(drained, IFluidHandler.FluidAction.EXECUTE);
        if (filled < drained.getAmount()) source.fill(new FluidStack(drained, drained.getAmount() - filled), IFluidHandler.FluidAction.EXECUTE);
        persist();
    }

    public void persist() {
        if (loading || furnace == null) return;
        CompoundTag state = furnace.save();
        if (mobMelting != null) mobMelting.save(state);
        state.put("components", components.serializeNBT());
        state.put("containers", containers.serializeNBT());
        ListTag fuel = new ListTag();
        importedFuel.removeIf(FluidTank::isEmpty);
        importedFuel.forEach(tank -> fuel.add(tank.getFluid().writeToNBT(new CompoundTag())));
        if (!fuel.isEmpty()) state.put("importedFuel", fuel);
        upgrade.getOrCreateTag().put(ControllerBinding.STATE, state);
        dirty = false;
        save();
        boolean active = ControllerBinding.isActive(upgrade);
        if (active != renderedActive) {
            renderedActive = active;
            // Upgrade render stacks are copies; fuel NBT changes alone do not
            // refresh the item/equipment snapshot or rebuild placed geometry.
            storageWrapper.getUpgradeHandler().setRenderUpgradeItems();
            ((RenderInfoAccess)storageWrapper.getRenderInfo()).sophisticatedsmeltery$save(true);
        }
    }

    @Override public void onBeforeRemoved() { persist(); }
}
