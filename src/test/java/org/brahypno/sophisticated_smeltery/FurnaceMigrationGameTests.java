package org.brahypno.sophisticated_smeltery;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.p3pp3rf1y.sophisticatedbackpacks.api.CapabilityBackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.init.ModItems;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import org.brahypno.sophisticated_smeltery.furnace.FurnaceMigration;
import org.brahypno.sophisticated_smeltery.furnace.PackedFurnaces;
import org.brahypno.sophisticated_smeltery.mixin.HeatingControllerAccess;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeItem;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeWrapper;
import slimeknights.tconstruct.fluids.TinkerFluids;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;
import slimeknights.tconstruct.smeltery.block.component.SearedTankBlock;
import slimeknights.tconstruct.smeltery.block.entity.ITankBlockEntity;
import slimeknights.tconstruct.smeltery.block.entity.controller.HeatingStructureBlockEntity;

@PrefixGameTestTemplate(false)
public final class FurnaceMigrationGameTests {
    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void plainClickTransfersMoltenFluidBothWaysAndRespectsCapacity(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var source = makeSmeltery(level, anchor);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), 300), FluidAction.EXECUTE);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
        source.getMeltingInventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        ItemStack backpack = backpack(SophisticatedSmeltery.ADVANCED_FOUNDRY_UPGRADE.get(), new ItemStack(TinkerSmeltery.foundryController));
        var player = helper.makeMockPlayer();
        var upgrade = getUpgrade(backpack);
        click(player, backpack, anchor, false);
        helper.assertTrue(upgrade.getTank().getContained() == 0 && source.getTank().getContained() == 390,
                "A backpack furnace without a structure cannot receive molten fluid");

        upgrade.getComponents().setStackInSlot(0, new ItemStack(TinkerSmeltery.scorchedBricks, 32));
        int capacity = upgrade.getTank().getCapacity();
        upgrade.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), capacity - 17), FluidAction.EXECUTE);
        click(player, backpack, anchor, false);
        click(player, backpack, anchor, false);
        helper.assertTrue(capacity > 17 && upgrade.getTank().getContained() == capacity && source.getTank().getContained() == 373,
                "Different furnace types transfer only the amount that fits and a second click into a full furnace does not drain");
        helper.assertTrue(source.getStructure() != null && upgrade.packedId() == null
                && source.getMeltingInventory().getStackInSlot(0).is(Items.IRON_INGOT)
                && source.getTank().getFluidInTank(1).getAmount() == 90, "The top liquid layer, structure and items remain in the world");
        upgrade.getTank().drain(Integer.MAX_VALUE, FluidAction.EXECUTE);
        click(player, backpack, anchor, false);
        helper.assertTrue(source.getTank().getContained() == 0 && upgrade.getTank().getContained() == 373
                && upgrade.getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenIron.get()
                && upgrade.getTank().getFluidInTank(1).getFluid() == TinkerFluids.moltenGold.get(),
                "One click drains both layers in order when the backpack has room");
        click(player, backpack, anchor, false);
        helper.assertTrue(source.getTank().getContained() == 373 && upgrade.getTank().getContained() == 0
                && source.getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenIron.get()
                && source.getTank().getFluidInTank(1).getFluid() == TinkerFluids.moltenGold.get(),
                "Clicking the emptied controller puts both layers back in order");
        source.getTank().setFluids(java.util.List.of());
        click(player, backpack, anchor, false);
        helper.assertTrue(source.getTank().getContained() == 0 && upgrade.getTank().getContained() == 0,
                "An empty backpack and empty controller transfer nothing");
        int worldCapacity = source.getTank().getCapacity();
        upgrade.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), worldCapacity - 10), FluidAction.EXECUTE);
        upgrade.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 100), FluidAction.EXECUTE);
        click(player, backpack, anchor, false);
        helper.assertTrue(source.getTank().getContained() == worldCapacity && upgrade.getTank().getContained() == 90
                && source.getTank().getFluidInTank(1).getAmount() == 10
                && upgrade.getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenGold.get(),
                "The controller stops at capacity and the remaining liquid stays in the backpack");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void largeFurnaceRetainsSlotsAboveByteRange(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2)).atY(110);
        buildSmelteryShell(level, anchor.offset(-3, -1, 0), anchor.offset(3, 11, 6));
        level.setBlockAndUpdate(anchor.east(), TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.FUEL_TANK).defaultBlockState());
        var source = controller(level, anchor);
        ((HeatingControllerAccess)source).sophisticatedsmeltery$checkStructure();
        helper.assertTrue(source.getStructure() != null && source.getMeltingInventory().validSlot(280), "Form a 300-slot world furnace");
        source.getMeltingInventory().setStackInSlot(24, new ItemStack(Items.GOLD_INGOT));
        source.getMeltingInventory().setStackInSlot(280, new ItemStack(Items.IRON_INGOT));
        source.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), source.getTank().getCapacity()), FluidAction.EXECUTE);
        int contained = source.getTank().getContained();
        var backpack = backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController));
        var player = helper.makeMockPlayer();
        click(player, backpack, anchor);
        var upgrade = getUpgrade(backpack);
        helper.assertTrue(upgrade.packedId() != null && upgrade.getTank().getCapacity() == 0
                && upgrade.capacityAfterPackedMerge() >= contained, "Large packed capacity is forecast without changing the portable furnace");
        click(player, backpack, anchor);
        helper.assertTrue(upgrade.packedId() == null && source.getStructure() != null && source.getTank().getContained() == contained
                && source.getMeltingInventory().getStackInSlot(24).is(Items.GOLD_INGOT)
                && source.getMeltingInventory().getStackInSlot(280).is(Items.IRON_INGOT), "Both distinct slots and the full molten tank survive redeployment");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID, timeoutTicks = 400)
    public static void maximumSmelteryPreservesMixedBlocksAndContents(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2)).atY(140);
        BlockPos min = anchor.offset(-7, -1, 0);
        BlockPos max = anchor.offset(8, 62, 15);
        buildSmelteryShell(level, min, max);
        var mixed = maximumSmelteryComponents(anchor);
        BlockPos lavaTank = anchor.west(1);
        BlockPos goldTank = anchor.west(2);
        BlockPos waterTank = anchor.west(3);
        mixed.forEach(level::setBlockAndUpdate);
        BlockPos external = anchor.east().north();
        level.setBlockAndUpdate(external, TinkerSmeltery.searedTable.get().defaultBlockState());
        var source = controller(level, anchor);
        ((HeatingControllerAccess)source).sophisticatedsmeltery$checkStructure();
        helper.assertTrue(source.getStructure() != null && source.getStructure().getMinPos().equals(min)
                && source.getStructure().getMaxPos().equals(max), "Form a 16 by 16 by 64 smeltery");
        var inventory = source.getMeltingInventory();
        int nativeSlotLimit = (Short.MAX_VALUE - 7) / 3;
        helper.assertTrue(inventory.getSlots() == nativeSlotLimit, "The maximum structure reaches Tinkers' Construct's native slot limit");
        int lastSlot = nativeSlotLimit - 1;
        var packed = backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController));
        var player = helper.makeMockPlayer();
        player.setItemInHand(InteractionHand.MAIN_HAND, packed);
        var upgrade = getUpgrade(packed);

        String bulky = "x".repeat(60_000);
        for (int slot = 0; slot < 40; slot++) {
            var item = new ItemStack(Items.IRON_INGOT);
            item.getOrCreateTag().putString("sample", bulky);
            inventory.setStackInSlot(slot, item);
        }
        helper.assertTrue(FurnaceMigration.interact(level, player, source, upgrade).equals("size")
                && source.getStructure() != null && upgrade.packedId() == null && inventory.getStackInSlot(39).hasTag()
                && level.getBlockState(anchor.above(62)).is(TinkerSmeltery.searedGlass.get()),
                "A record above the NBT limit leaves the world and its contents intact");
        for (int slot = 0; slot < 40; slot++) inventory.setStackInSlot(slot, ItemStack.EMPTY);

        inventory.setStackInSlot(255, new ItemStack(Items.IRON_INGOT));
        inventory.setStackInSlot(256, new ItemStack(Items.GOLD_INGOT));
        inventory.setStackInSlot(lastSlot, new ItemStack(Items.COPPER_INGOT));
        inventory.getModule(lastSlot).set(0, 7);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), Integer.MAX_VALUE), FluidAction.EXECUTE);
        int volume = source.getTank().getContained();
        ((ITankBlockEntity)level.getBlockEntity(lavaTank)).getTank().fill(new FluidStack(Fluids.LAVA, 2000), FluidAction.EXECUTE);
        ((ITankBlockEntity)level.getBlockEntity(goldTank)).getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 800), FluidAction.EXECUTE);
        ((ITankBlockEntity)level.getBlockEntity(waterTank)).getTank().fill(new FluidStack(Fluids.WATER, 1000), FluidAction.EXECUTE);
        var drain = level.getBlockState(anchor.east());
        click(player, packed, anchor);
        helper.assertTrue(upgrade.packedId() != null && !upgrade.packedSummary().getList("previewItems", Tag.TAG_COMPOUND).isEmpty()
                && level.getBlockState(external).is(TinkerSmeltery.searedTable.get()), "Capture shell and contents while leaving the external casting table");
        click(player, packed, anchor);
        helper.assertTrue(upgrade.packedId() == null && source.getStructure() != null && source.getTank().getContained() == volume
                && source.getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenGold.get()
                && source.getTank().getFluidInTank(1).getFluid() == TinkerFluids.moltenIron.get(), "Restore the full tank in the original layer order");
        helper.assertTrue(inventory.getStackInSlot(255).is(Items.IRON_INGOT) && inventory.getStackInSlot(256).is(Items.GOLD_INGOT)
                && inventory.getStackInSlot(lastSlot).is(Items.COPPER_INGOT) && inventory.getCurrentTime(lastSlot) == 7,
                "Restore distinct high inventory slots and their progress");
        helper.assertTrue(level.getBlockState(anchor.east()).equals(drain)
                && mixed.entrySet().stream().allMatch(entry -> level.getBlockState(entry.getKey()).is(entry.getValue().getBlock()))
                && level.getBlockState(external).is(TinkerSmeltery.searedTable.get()), "Restore the mixed shell, orientation, and external boundary");
        helper.assertTrue(((ITankBlockEntity)level.getBlockEntity(lavaTank)).getTank().getFluidAmount() == 2000
                && ((ITankBlockEntity)level.getBlockEntity(goldTank)).getTank().getFluidAmount() == 800
                && ((ITankBlockEntity)level.getBlockEntity(waterTank)).getTank().getFluidAmount() == 1000,
                "Restore lava, molten metal, and water in their own tanks");
        helper.succeed();
    }

    static void buildSmelteryShell(ServerLevel level, BlockPos min, BlockPos max) {
        level.getChunkAt(min);
        level.getChunkAt(max);
        level.getChunkAt(new BlockPos(min.getX(), min.getY(), max.getZ()));
        level.getChunkAt(new BlockPos(max.getX(), min.getY(), min.getZ()));
        var bricks = TinkerSmeltery.searedBricks.get().defaultBlockState();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            boolean side = pos.getX() == min.getX() || pos.getX() == max.getX();
            boolean end = pos.getZ() == min.getZ() || pos.getZ() == max.getZ();
            if (pos.getY() == min.getY() ? !side && !end : side != end) level.setBlockAndUpdate(pos, bricks);
            else if (!level.isEmptyBlock(pos)) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
    }

    static java.util.Map<BlockPos, net.minecraft.world.level.block.state.BlockState> maximumSmelteryComponents(BlockPos anchor) {
        var mixed = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        var drain = TinkerSmeltery.searedDrain.get().defaultBlockState();
        if (drain.hasProperty(BlockStateProperties.FACING)) drain = drain.setValue(BlockStateProperties.FACING, Direction.SOUTH);
        mixed.put(anchor.east(), drain);
        mixed.put(anchor.east(2), TinkerSmeltery.searedChute.get().defaultBlockState());
        mixed.put(anchor.east(3), TinkerSmeltery.searedDuct.get().defaultBlockState());
        mixed.put(anchor.above(62), TinkerSmeltery.searedGlass.get().defaultBlockState());
        mixed.put(anchor.west(1), TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.FUEL_TANK).defaultBlockState());
        mixed.put(anchor.west(2), TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.INGOT_TANK).defaultBlockState());
        mixed.put(anchor.west(3), TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.FUEL_GAUGE).defaultBlockState());
        return mixed;
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID, timeoutTicks = 200)
    public static void packedSmelteryMovesAcrossDimensions(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel overworld = helper.getLevel();
        ServerLevel nether = overworld.getServer().getLevel(Level.NETHER);
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var source = makeSmeltery(overworld, anchor);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), 90), FluidAction.EXECUTE);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
        source.getMeltingInventory().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT));
        var tankPos = anchor.offset(1, 0, 1);
        ((ITankBlockEntity)overworld.getBlockEntity(tankPos)).getTank().fill(new FluidStack(Fluids.LAVA, 400), FluidAction.EXECUTE);
        ItemStack backpack = backpack(SophisticatedSmeltery.ADVANCED_FOUNDRY_UPGRADE.get(), new ItemStack(TinkerSmeltery.foundryController));
        var player = helper.makeMockPlayer();
        click(player, backpack, anchor);
        var upgrade = getUpgrade(backpack);
        var id = upgrade.packedId();
        helper.assertTrue(id != null && !upgrade.canMergePacked() && upgrade.togglePacked(overworld).equals("type"), "Different furnace can pack but cannot merge");
        helper.assertTrue(overworld.getBlockEntity(anchor) == source && source.getTank().getContained() == 0
                && source.getMeltingInventory().getStackInSlot(0).isEmpty() && overworld.isEmptyBlock(tankPos), "Source controller stays and is emptied");
        helper.assertTrue(PackedFurnaces.get(nether).read(id) != null, "The Nether can resolve the packed ID");

        int chunk = 700 + Math.floorMod(id.hashCode(), 10_000);
        BlockPos target = new BlockPos(chunk * 16 + 8, 180, 10008);
        nether.getChunkAt(target);
        var destination = controller(nether, target);
        var netherPlayer = FakePlayerFactory.getMinecraft(nether);
        netherPlayer.setItemInHand(InteractionHand.MAIN_HAND, backpack);
        BlockPos obstacle = target.offset(0, 0, 1);
        nether.setBlockAndUpdate(obstacle, Blocks.STONE.defaultBlockState());
        helper.assertTrue(FurnaceMigration.interact(nether, netherPlayer, destination, upgrade).equals("space")
                && PackedFurnaces.get(nether).read(id) != null, "Blocked deployment retains the record");
        nether.setBlockAndUpdate(obstacle, Blocks.AIR.defaultBlockState());
        helper.assertTrue(FurnaceMigration.interact(nether, netherPlayer, destination, upgrade).equals("deployed"), "Deploy into an existing Nether controller");
        helper.assertTrue(destination.getStructure() != null && destination.getTank().getContained() == 180
                && destination.getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenIron.get()
                && destination.getMeltingInventory().getStackInSlot(0).is(Items.GOLD_INGOT), "Original layout, fluid order and items restored");
        helper.assertTrue(((ITankBlockEntity)nether.getBlockEntity(target.offset(1, 0, 1))).getTank().getFluidAmount() == 400
                && upgrade.packedId() == null && PackedFurnaces.get(nether).read(id) == null, "Fuel and record settle once");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void sameTypeMergesOnceAndDeploysEmpty(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var source = makeSmeltery(level, anchor);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), 300), FluidAction.EXECUTE);
        source.getMeltingInventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        ((ITankBlockEntity)level.getBlockEntity(anchor.offset(1, 0, 1))).getTank().fill(new FluidStack(Fluids.LAVA, 400), FluidAction.EXECUTE);
        var extraTank = anchor.south().west();
        level.setBlockAndUpdate(extraTank, TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.INGOT_TANK).defaultBlockState());
        source.invalidateStructure();
        ((HeatingControllerAccess)source).sophisticatedsmeltery$checkStructure();
        ((ITankBlockEntity)level.getBlockEntity(extraTank)).getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 200), FluidAction.EXECUTE);
        ItemStack backpack = backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController));
        var player = helper.makeMockPlayer();
        click(player, backpack, anchor);
        var upgrade = getUpgrade(backpack);
        helper.assertTrue(upgrade.canMergePacked() && upgrade.getTank().getCapacity() == 0, "Packing does not merge automatically");
        var portableInventory = upgrade.getStorage().getInventoryHandler();
        for (int slot = 0; slot < portableInventory.getSlots(); slot++) {
            portableInventory.setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        helper.assertTrue(upgrade.togglePacked(level).equals("capacity") && !upgrade.packedSummary().getBoolean("merged")
                && upgrade.getTank().getContained() == 0 && portableInventory.getStackInSlot(0).getCount() == 64,
                "A full backpack rejects the entire merge before moving fluid or components");
        portableInventory.setStackInSlot(1, ItemStack.EMPTY);
        helper.assertTrue(upgrade.togglePacked(level).equals("merged") && upgrade.getTank().getContained() == 500
                && upgrade.getTank().getFluidInTank(1).getFluid() == TinkerFluids.moltenGold.get(),
                "Merger transfers furnace fluid and non-fuel fluid from its tank");
        helper.assertTrue(upgrade.getComponents().getStackInSlot(0).isEmpty()
                && portableInventory.getStackInSlot(1).is(Items.IRON_INGOT)
                && portableInventory.getStackInSlot(0).is(Items.COBBLESTONE), "Overflow uses ordinary inventory without displacing the melting slot");
        helper.assertTrue(upgrade.togglePacked(level).equals("unmerged") && upgrade.getTank().getCapacity() == 0
                && upgrade.getTank().getContained() == 500
                && upgrade.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), 1), FluidAction.SIMULATE) == 0, "Overfull furnace holds its molten contents but rejects fills");
        helper.assertTrue(upgrade.togglePacked(level).equals("merged") && upgrade.getTank().getContained() == 500, "A second merge cannot transfer contents again");
        click(player, backpack, anchor);
        helper.assertTrue(source.getStructure() != null && source.getTank().getContained() == 0
                && source.getMeltingInventory().getStackInSlot(0).isEmpty() && upgrade.getTank().getContained() == 500, "Merged furnace redeploys empty");
        helper.assertTrue(((ITankBlockEntity)level.getBlockEntity(anchor.offset(1, 0, 1))).getTank().isEmpty()
                && ((ITankBlockEntity)level.getBlockEntity(extraTank)).getTank().isEmpty()
                && upgrade.getImportedFuelTanks().get(0).getFluidInTank(0).getAmount() == 400, "Both tanks deploy empty and imported fuel remains usable");
        var reloaded = new MeltingUpgradeWrapper(upgrade.getStorage(), upgrade.getUpgradeStack().copy(), ignored -> {});
        helper.assertTrue(reloaded.getImportedFuelTanks().get(0).drain(400, FluidAction.SIMULATE).getAmount() == 400,
                "Imported fuel stays drainable after reloading the upgrade");
        ItemStack legacyUpgrade = upgrade.getUpgradeStack().copy();
        var legacyState = legacyUpgrade.getTag().getCompound(ControllerBinding.STATE);
        legacyState.getList("importedFuel", Tag.TAG_COMPOUND)
                .add(new FluidStack(TinkerFluids.moltenIron.get(), 180).writeToNBT(new net.minecraft.nbt.CompoundTag()));
        var legacy = new MeltingUpgradeWrapper(upgrade.getStorage(), legacyUpgrade, ignored -> {});
        helper.assertTrue(legacy.getImportedFuelTanks().size() == 1
                && legacy.getFurnace().fuel().getLastFluid().getFluid() == Fluids.LAVA
                && legacy.getFurnace().fuel().fill(new FluidStack(TinkerFluids.moltenIron.get(), 100), FluidAction.SIMULATE) == 0,
                "A legacy non-fuel import never appears in the fuel gauge or accepts fuel fills");
        legacy.setHeating(false);
        legacy.tick(null, level, anchor);
        helper.assertTrue(legacy.getTank().getContained() == 680
                && legacy.getTank().getFluidInTank(0).getAmount() == 480
                && legacyUpgrade.getTag().getCompound(ControllerBinding.STATE).getList("importedFuel", Tag.TAG_COMPOUND).size() == 1,
                "Recover legacy non-fuel liquid even when the portable tank is over capacity");
        helper.assertTrue(level.getRecipeManager().byKey(SophisticatedSmeltery.id("advanced_smeltery_upgrade")).isPresent()
                && level.getRecipeManager().byKey(SophisticatedSmeltery.id("advanced_foundry_upgrade")).isPresent(), "Both advanced upgrades have loaded crafting recipes");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void mergeSendsExcessMoltenFluidToBackpackTank(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var source = makeSmeltery(level, anchor);
        BlockPos reservoir = anchor.south().east();
        level.setBlockAndUpdate(reservoir, TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.INGOT_TANK).defaultBlockState());
        source.invalidateStructure();
        ((HeatingControllerAccess)source).sophisticatedsmeltery$checkStructure();
        var tank = ((ITankBlockEntity)level.getBlockEntity(reservoir)).getTank();
        tank.fill(new FluidStack(TinkerFluids.moltenGold.get(), 1900), FluidAction.EXECUTE);
        var backpack = backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController));
        click(helper.makeMockPlayer(), backpack, anchor);
        var upgrade = getUpgrade(backpack);
        int capacity = upgrade.capacityAfterPackedMerge();
        helper.assertTrue(capacity < 1900 && upgrade.togglePacked(level).equals("capacity")
                && !upgrade.packedSummary().getBoolean("merged"), "No reservoir means overflow remains packed");
        upgrade.getStorage().getUpgradeHandler().setStackInSlot(1, new ItemStack(ModItems.TANK_UPGRADE.get()));
        upgrade = getUpgrade(backpack);
        helper.assertTrue(upgrade.togglePacked(level).equals("merged") && upgrade.getTank().getContained() == capacity
                && upgrade.getBackpackTanks().get(0).getFluidInTank(0).getAmount() == 1900 - capacity,
                "The furnace fills to its rated capacity and the rest goes into the backpack tank");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void permanentMergeStoresComponentsAndReleasesPackedRecord(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var source = makeSmeltery(level, anchor);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
        source.getMeltingInventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        var player = helper.makeMockPlayer();
        var smeltery = backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController));
        click(player, smeltery, anchor);
        var permanent = getUpgrade(smeltery);
        var absorbedId = permanent.packedId();
        helper.assertTrue(permanent.absorbPacked(level).equals("absorbed") && permanent.packedId() == null
                && PackedFurnaces.get(level).read(absorbedId) == null && permanent.getTank().getCapacity() > 0
                && permanent.getTank().getContained() == 90
                && permanent.getStorage().getInventoryHandler().getStackInSlot(0).is(Items.IRON_INGOT),
                "Permanent merge transfers contents and removes the deployable layout");
        var reloaded = new MeltingUpgradeWrapper(permanent.getStorage(), permanent.getUpgradeStack().copy(), ignored -> {});
        reloaded.tick(null, level, anchor);
        int physicalBlocks = 0;
        for (int slot = 0; slot < reloaded.getComponents().getSlots(); slot++) physicalBlocks += reloaded.getComponents().getStackInSlot(slot).getCount();
        helper.assertTrue(reloaded.packedId() == null && reloaded.getTank().getCapacity() == permanent.getTank().getCapacity()
                && physicalBlocks == 4, "All four blocks survive reload in the component slots");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void permanentMergeNeedsSpaceForComponentOverflow(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var source = makeSmeltery(level, anchor);
        source.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
        var backpack = backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController));
        var upgrade = getUpgrade(backpack);
        for (int slot = 0; slot < upgrade.getComponents().getSlots(); slot++) {
            upgrade.getComponents().setStackInSlot(slot, new ItemStack(TinkerSmeltery.searedBricks.get(), 64));
        }
        click(helper.makeMockPlayer(), backpack, anchor);
        var packedId = upgrade.packedId();
        helper.assertTrue(upgrade.togglePacked(level).equals("merged"), "Temporarily merge without putting physical blocks into storage");
        var inventory = upgrade.getStorage().getInventoryHandler();
        for (int slot = 0; slot < inventory.getSlots(); slot++) inventory.setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
        helper.assertTrue(upgrade.absorbPacked(level).equals("capacity") && packedId.equals(upgrade.packedId())
                && upgrade.packedSummary().getBoolean("merged") && upgrade.getTank().getContained() == 90
                && PackedFurnaces.get(level).read(packedId) != null, "A full backpack leaves the temporary merge and its liquid intact");
        inventory.setStackInSlot(0, ItemStack.EMPTY);
        inventory.setStackInSlot(1, ItemStack.EMPTY);
        helper.assertTrue(upgrade.absorbPacked(level).equals("absorbed") && upgrade.packedId() == null
                && upgrade.getTank().getContained() == 90 && PackedFurnaces.get(level).read(packedId) == null,
                "Retry uses the freed backpack slots and does not duplicate the imported liquid");
        int bricks = 0;
        int tanks = 0;
        for (int slot = 0; slot < 2; slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.is(TinkerSmeltery.searedBricks.get().asItem())) bricks += stack.getCount();
            if (stack.is(TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.FUEL_TANK).asItem())) tanks += stack.getCount();
        }
        helper.assertTrue(bricks == 3 && tanks == 1, "All captured blocks overflow into the backpack as real items");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void foundryKeepsItsFrameAndFloor(GameTestHelper helper) {
        if (!ModList.get().isLoaded("sophisticatedbackpacks")) { helper.succeed(); return; }
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(2, 2, 2));
        var bricks = TinkerSmeltery.scorchedBricks.get().defaultBlockState();
        for (BlockPos floor : BlockPos.betweenClosed(anchor.offset(-1, -1, 0), anchor.offset(1, -1, 2))) {
            level.setBlockAndUpdate(floor, bricks);
        }
        for (BlockPos wall : BlockPos.betweenClosed(anchor.offset(-1, 0, 0), anchor.offset(1, 0, 2))) {
            if (!wall.equals(anchor.south()) && !wall.equals(anchor)) level.setBlockAndUpdate(wall, bricks);
        }
        level.setBlockAndUpdate(anchor.south().east(), TinkerSmeltery.scorchedTank.get(SearedTankBlock.TankType.FUEL_TANK).defaultBlockState());
        level.setBlockAndUpdate(anchor, TinkerSmeltery.foundryController.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        var controller = (HeatingStructureBlockEntity)level.getBlockEntity(anchor);
        ((HeatingControllerAccess)controller).sophisticatedsmeltery$checkStructure();
        helper.assertTrue(controller.getStructure() != null, "Fixture foundry forms");
        ItemStack backpack = backpack(SophisticatedSmeltery.ADVANCED_FOUNDRY_UPGRADE.get(), new ItemStack(TinkerSmeltery.foundryController));
        var player = helper.makeMockPlayer();
        click(player, backpack, anchor);
        var upgrade = getUpgrade(backpack);
        helper.assertTrue(upgrade.canMergePacked() && upgrade.packedSummary().getInt("count") == 16
                && level.isEmptyBlock(anchor.offset(-1, -1, 0)), "Foundry packs the frame and the full floor except the controller");
        helper.assertTrue(upgrade.togglePacked(level).equals("merged") && upgrade.getTank().getCapacity() > 0, "Foundry materials count toward foundry capacity");
        click(player, backpack, anchor);
        helper.assertTrue(controller.getStructure() != null && upgrade.packedId() == null
                && level.getBlockState(anchor.offset(-1, -1, 0)).is(bricks.getBlock()), "Foundry frame and floor deploy");
        helper.succeed();
    }

    static ItemStack backpack(MeltingUpgradeItem item, ItemStack controller) {
        ItemStack stack = new ItemStack(ModItems.NETHERITE_BACKPACK.get());
        var storage = stack.getCapability(CapabilityBackpackWrapper.getCapabilityInstance()).orElseThrow(IllegalStateException::new);
        storage.getInventoryHandler();
        storage.getUpgradeHandler().setStackInSlot(0, ControllerBinding.bind(new ItemStack(item), controller));
        return stack;
    }

    static MeltingUpgradeWrapper getUpgrade(ItemStack stack) {
        return stack.getCapability(CapabilityBackpackWrapper.getCapabilityInstance()).orElseThrow(IllegalStateException::new)
                .getUpgradeHandler().getTypeWrappers(MeltingUpgradeItem.TYPE).iterator().next();
    }

    private static void click(Player player, ItemStack stack, BlockPos pos) {
        click(player, stack, pos, true);
    }

    private static void click(Player player, ItemStack stack, BlockPos pos, boolean sneaking) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.setShiftKeyDown(sneaking);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
        MinecraftForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickBlock(player, InteractionHand.MAIN_HAND, pos, hit));
    }

    static HeatingStructureBlockEntity controller(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, TinkerSmeltery.smelteryController.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        return (HeatingStructureBlockEntity)level.getBlockEntity(pos);
    }

    static HeatingStructureBlockEntity makeSmeltery(ServerLevel level, BlockPos anchor) {
        var bricks = TinkerSmeltery.searedBricks.get().defaultBlockState();
        level.setBlockAndUpdate(anchor.offset(0, -1, 1), bricks);
        level.setBlockAndUpdate(anchor.offset(-1, 0, 1), bricks);
        level.setBlockAndUpdate(anchor.offset(0, 0, 2), bricks);
        level.setBlockAndUpdate(anchor.offset(1, 0, 1), TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.FUEL_TANK).defaultBlockState());
        var controller = controller(level, anchor);
        ((HeatingControllerAccess)controller).sophisticatedsmeltery$checkStructure();
        if (controller.getStructure() == null) throw new IllegalStateException("Fixture smeltery failed to form");
        return controller;
    }
}
