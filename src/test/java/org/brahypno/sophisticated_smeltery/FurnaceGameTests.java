package org.brahypno.sophisticated_smeltery;

import java.util.List;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.templates.FluidTank;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.ItemStackHandler;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import org.brahypno.sophisticated_smeltery.furnace.NativeFurnace;
import slimeknights.tconstruct.common.config.Config;
import slimeknights.tconstruct.fluids.TinkerFluids;
import slimeknights.tconstruct.library.recipe.FluidValues;
import slimeknights.tconstruct.library.recipe.melting.IMeltingRecipe;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;
import slimeknights.tconstruct.smeltery.block.entity.controller.SmelteryBlockEntity;
import slimeknights.tconstruct.smeltery.block.entity.module.MeltingModule;
import slimeknights.tconstruct.smeltery.block.entity.module.MeltingModuleInventory;
import slimeknights.tconstruct.smeltery.block.entity.multiblock.HeatingStructureMultiblock;

@PrefixGameTestTemplate(false)
public final class FurnaceGameTests {
    private static NativeFurnace smeltery() {
        return new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), new CompoundTag(), List::of, () -> {});
    }

    private static ItemStackHandler inputs(NativeFurnace furnace, GameTestHelper helper) {
        ItemStackHandler inventory = new ItemStackHandler(3);
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 64));
        furnace.resize(5, 1);
        furnace.bindInputs(helper.getLevel(), inventory, new int[]{0});
        return inventory;
    }

    private static void finish(NativeFurnace furnace) {
        furnace.refreshInputs();
        furnace.melting().heatItems(3000, 100000);
        furnace.melting().heatItems(3000, 100000);
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void structureAndNativeControllerOverrides(GameTestHelper helper) {
        NativeFurnace furnace = smeltery();
        furnace.resize(4, 1);
        helper.assertTrue(furnace.baseCapacity() == 0, "Four total blocks cannot form a smeltery");
        furnace.resize(5, 1);
        helper.assertTrue(furnace.baseCapacity() == FluidValues.INGOT * 12, "Preserve native minimum capacity");
        furnace.resize(500, 1);
        helper.assertTrue(furnace.melting().getSlots() == 0, "Sizing must not allocate a module per world cell");

        furnace = new NativeFurnace(new CustomController(), new CompoundTag(), List::of, () -> {});
        ItemStackHandler inventory = inputs(furnace, helper);
        helper.assertTrue(furnace.baseCapacity() == FluidValues.INGOT * 24, "Invoke actual capacity override");
        var originalWorldState = helper.getLevel().getBlockState(BlockPos.ZERO);
        furnace.tick(false, 1);
        helper.assertTrue(furnace.controller().getTank().getContained() == 0, "Disabled controller skips custom heat");
        furnace.tick(true, 1);
        furnace.tick(true, 1);
        furnace.tick(true, 3);
        helper.assertTrue(furnace.controller().getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenGold.get(),
                "Dispatch both the actual heat override and custom tryFillTank");
        helper.assertTrue(furnace.controller().getTank().getContained() == 90 && inventory.getStackInSlot(0).getCount() == 63,
                "Custom controller consumes one real input and produces once");
        helper.assertTrue(helper.getLevel().getBlockState(BlockPos.ZERO).equals(originalWorldState), "Detached controller cannot change a world block");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void stackedMeltingUsesOneCycleAndLeavesInputsThatDoNotFit(GameTestHelper helper) {
        var config = ServerConfig.STACKED_MELTING;
        boolean original = config.get();
        helper.assertTrue(!config.getDefault(), "Stacked melting is opt-in");
        NativeFurnace furnace = smeltery();
        ItemStackHandler inventory = inputs(furnace, helper);
        var tank = furnace.controller().getTank();
        var execute = IFluidHandler.FluidAction.EXECUTE;
        try {
            config.set(false);
            finish(furnace);
            helper.assertTrue(inventory.getStackInSlot(0).getCount() == 63 && tank.getContained() == FluidValues.INGOT,
                    "With the config off, one cycle melts exactly one ingot");
            tank.drain(Integer.MAX_VALUE, execute);

            config.set(true);
            finish(furnace);
            int capacity = tank.getCapacity();
            int afterBatch = 63 - capacity / FluidValues.INGOT;
            helper.assertTrue(tank.getContained() == capacity && inventory.getStackInSlot(0).getCount() == afterBatch,
                    "One cycle melts multiple ingots, consuming exactly what the tank can hold");
            finish(furnace);
            helper.assertTrue(inventory.getStackInSlot(0).getCount() == afterBatch
                            && furnace.melting().getCurrentTime(0) == MeltingModule.NO_SPACE,
                    "A full tank consumes nothing");

            tank.drain(3 * FluidValues.INGOT, execute);
            finish(furnace);
            helper.assertTrue(tank.getContained() == capacity && inventory.getStackInSlot(0).getCount() == afterBatch - 3,
                    "A blocked batch retries after draining fluid and only consumes what fits");
        } finally {
            config.set(original);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID, batch = "recipe_reload")
    public static void inputLifecycleAndRecipeReloadConserveItems(GameTestHelper helper) {
        NativeFurnace original = smeltery();
        ItemStackHandler inventory = inputs(original, helper);
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 64, "Binding leaves input in backpack");
        original.melting().heatItems(3000, 5);
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 64, "Partial heating does not reserve input");
        int progress = original.melting().getCurrentTime(0);
        NativeFurnace restored = new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), original.save(), List::of, () -> {});
        restored.resize(5, 1);
        restored.bindInputs(helper.getLevel(), inventory, new int[]{0});
        helper.assertTrue(restored.melting().getCurrentTime(0) == progress, "Progress must survive reload");
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 64, "Reload cannot create or move input");
        finish(restored);
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 63, "Restored task may complete only once");

        // The restored real slot can be replaced; its old progress must not carry over.
        restored.melting().heatItems(3000, 5);
        inventory.setStackInSlot(0, new ItemStack(Items.GOLD_INGOT, 64));
        restored.refreshInputs();
        helper.assertTrue(restored.melting().getCurrentTime(0) == 0, "Replacement cannot inherit progress");
        var tank = restored.controller().getTank();
        tank.drain(Integer.MAX_VALUE, IFluidHandler.FluidAction.EXECUTE);
        tank.fill(new FluidStack(TinkerFluids.moltenGold.get(), tank.getCapacity()), IFluidHandler.FluidAction.EXECUTE);
        finish(restored);
        helper.assertTrue(restored.melting().getCurrentTime(0) == MeltingModule.NO_SPACE
                && inventory.getStackInSlot(0).getCount() == 64, "Full tank blocks output without consuming replacement");
        tank.drain(Integer.MAX_VALUE, IFluidHandler.FluidAction.EXECUTE);
        restored.tick(false, 1);
        helper.assertTrue(tank.getContained() == 0 && inventory.getStackInSlot(0).getCount() == 64,
                "Disabled cooling must not retry blocked output");
        restored.tick(true, 1);
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 63
                && tank.getFluidInTank(0).getFluid() == TinkerFluids.moltenGold.get(), "Re-enabled furnace completes only the replacement recipe once");

        tank.drain(Integer.MAX_VALUE, IFluidHandler.FluidAction.EXECUTE);
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 64));
        restored.refreshInputs();
        restored.melting().heatItems(3000, 5);
        var manager = helper.getLevel().getRecipeManager();
        var originalRecipes = new ArrayList<>(manager.getRecipes());
        try {
            manager.replaceRecipes(List.of());
            NativeFurnace.invalidateRecipes();
            restored.refreshRecipes();
            finish(restored);
            helper.assertTrue(restored.controller().getTank().getContained() == 0, "Removed recipe cannot output from a stale module cache");
            helper.assertTrue(inventory.getStackInSlot(0).getCount() == 64, "Recipe removal must not consume input");
        } finally {
            manager.replaceRecipes(originalRecipes);
            NativeFurnace.invalidateRecipes();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void fuelPriorityPauseAndIdlePersistence(GameTestHelper helper) {
        FluidTank internal = new FluidTank(1000);
        FluidTank backpack = new FluidTank(1000);
        backpack.fill(new FluidStack(Fluids.LAVA, 1000), IFluidHandler.FluidAction.EXECUTE);
        int[] saves = {0};
        NativeFurnace furnace = new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), new CompoundTag(),
                () -> List.of(internal, backpack), () -> saves[0]++);
        furnace.resize(5, 1);
        furnace.bindInputs(helper.getLevel(), new ItemStackHandler(1), new int[]{0});
        saves[0] = 0;
        for (int tick = 0; tick < 32; tick++) furnace.tick(true, tick);
        helper.assertTrue(saves[0] == 0, "Idle heating must not request periodic NBT saves");
        inputs(furnace, helper);
        furnace.fuel().findFuel(true);
        int backpackRemaining = backpack.getFluidAmount();
        helper.assertTrue(backpackRemaining < 1000, "Use backpack fuel when internal tank is empty");
        internal.fill(new FluidStack(Fluids.LAVA, 1000), IFluidHandler.FluidAction.EXECUTE);
        furnace.fuel().findFuel(true);
        helper.assertTrue(internal.getFluidAmount() < 1000, "Newly available internal fuel must take priority");
        helper.assertTrue(backpack.getFluidAmount() == backpackRemaining, "Do not keep preferring a cached fallback tank");

        int remaining = furnace.fuel().getFuel();
        helper.assertTrue(remaining > 0, "Light native lava fuel");
        furnace.tick(false, 3);
        helper.assertTrue(furnace.fuel().getFuel() == remaining, "Disabled controller pauses fuel");
        furnace.tick(true, 3);
        helper.assertTrue(furnace.fuel().getFuel() < remaining, "Enabled controller consumes fuel");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void nativeSmelteryAlloysAndFoundryByproducts(GameTestHelper helper) {
        NativeFurnace furnace = new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), new CompoundTag(),
                () -> List.of(new FluidTank(1000)), () -> {});
        furnace.resize(5, 1);
        furnace.bindInputs(helper.getLevel(), new ItemStackHandler(1), new int[0]);
        helper.assertTrue(furnace.canAlloy(), "Discover the actual native smeltery alloy module");
        var tank = furnace.controller().getTank();
        tank.fill(new FluidStack(TinkerFluids.moltenCopper.get(), 90), IFluidHandler.FluidAction.EXECUTE);
        tank.fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), IFluidHandler.FluidAction.EXECUTE);
        furnace.fuel().set(0, 100);
        furnace.fuel().set(2, 1000);
        furnace.tick(false, 2);
        helper.assertTrue(tank.getFluids().size() == 2, "Controller switch must prevent alloying");
        furnace.tick(true, 2);
        helper.assertTrue(tank.getFluids().size() == 1 && tank.getFluidInTank(0).getFluid() == TinkerFluids.moltenRoseGold.get(), "Use native rose gold recipe");
        helper.assertTrue(tank.getContained() == 180, "Preserve native alloy amounts");
        ItemStack controllerStack = new ItemStack(TinkerSmeltery.foundryController);
        NativeFurnace portable = new NativeFurnace(controllerStack, new CompoundTag(), List::of, () -> {});
        helper.assertTrue(!portable.canAlloy(), "Foundry must not gain alloying");
        portable.resize(17, 1);
        helper.assertTrue(portable.baseCapacity() == FluidValues.INGOT * 8 * 18, "Preserve native foundry capacity");
        ItemStackHandler inventory = new ItemStackHandler(1);
        inventory.setStackInSlot(0, new ItemStack(Items.RAW_IRON, 64));
        portable.bindInputs(helper.getLevel(), inventory, new int[]{0});
        finish(portable);
        var nativeController = ControllerBinding.create(controllerStack);
        nativeController.setLevel(helper.getLevel());
        nativeController.getTank().setCapacity(portable.baseCapacity());
        nativeController.getMeltingInventory().resize(1, ignored -> {});
        nativeController.getMeltingInventory().setStackInSlot(0, new ItemStack(Items.RAW_IRON));
        nativeController.getMeltingInventory().heatItems(3000, 100000);
        nativeController.getMeltingInventory().heatItems(3000, 100000);
        helper.assertTrue(portable.controller().getTank().getFluids().equals(nativeController.getTank().getFluids()), "Foundry outputs must match native outputs");
        helper.assertTrue(inventory.getStackInSlot(0).getCount() == 63, "Foundry consumes only one input");

        // Four native cycles and one enabled stacked cycle must yield identical byproducts.
        inventory.setStackInSlot(0, new ItemStack(Items.RAW_IRON, 4));
        for (int cycle = 0; cycle < 4; cycle++) {
            nativeController.getMeltingInventory().setStackInSlot(0, new ItemStack(Items.RAW_IRON));
            nativeController.getMeltingInventory().heatItems(3000, 100000);
            nativeController.getMeltingInventory().heatItems(3000, 100000);
        }
        var config = ServerConfig.STACKED_MELTING;
        boolean original = config.get();
        try {
            config.set(true);
            finish(portable);
        } finally {
            config.set(original);
        }
        var stackedOutput = portable.controller().getTank().getFluids();
        var nativeOutput = nativeController.getTank().getFluids();
        helper.assertTrue(inventory.getStackInSlot(0).isEmpty() && stackedOutput.size() == nativeOutput.size(),
                "Stacked melting consumes the whole input and yields the same foundry fluids");
        for (int index = 0; index < nativeOutput.size(); index++) {
            helper.assertTrue(stackedOutput.get(index).isFluidStackIdentical(nativeOutput.get(index)),
                    "Stacked melting preserves the exact native foundry output for each input");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID, batch = "fuel_selection")
    public static void chooseLowestFuelMeetingReachableRecipeTemperatures(GameTestHelper helper) {
        var manager = helper.getLevel().getRecipeManager();
        var original = new ArrayList<>(manager.getRecipes());
        var recipes = new ArrayList<>(original);
        recipes.removeIf(recipe -> recipe.getType() == slimeknights.tconstruct.library.recipe.TinkerRecipeTypes.MELTING.get());
        String[] items = {"stick", "diamond", "nether_star"};
        int[] temperatures = {800, 1300, 2000};
        for (int index = 0; index < items.length; index++) {
            var json = com.google.gson.JsonParser.parseString("{\"ingredient\":{\"item\":\"minecraft:" + items[index]
                    + "\"},\"result\":{\"fluid\":\"tconstruct:molten_iron\",\"amount\":90},\"temperature\":" + temperatures[index] + ",\"time\":1}").getAsJsonObject();
            recipes.add(TinkerSmeltery.meltingSerializer.get().fromJson(SophisticatedSmeltery.id("temperature_" + index), json));
        }
        try {
            manager.replaceRecipes(recipes);
            NativeFurnace.invalidateRecipes();
            for (int scenario = 0; scenario < 3; scenario++) {
                FluidTank lava = new FluidTank(1000);
                FluidTank blood = new FluidTank(1000);
                lava.fill(new FluidStack(Fluids.LAVA, 1000), IFluidHandler.FluidAction.EXECUTE);
                blood.fill(new FluidStack(TinkerFluids.blazingBlood.get(), 1000), IFluidHandler.FluidAction.EXECUTE);
                var furnace = new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), new CompoundTag(), () -> List.of(lava, blood), () -> {});
                furnace.resize(9, 1);
                var inventory = new ItemStackHandler(2);
                inventory.setStackInSlot(0, new ItemStack(Items.STICK));
                inventory.setStackInSlot(1, new ItemStack(scenario == 0 ? Items.DIAMOND : Items.NETHER_STAR));
                if (scenario == 2) inventory.setStackInSlot(1, ItemStack.EMPTY);
                furnace.bindInputs(helper.getLevel(), inventory, new int[]{0, 1});
                helper.assertTrue(furnace.melting().getRequiredTemp(0) == 800, "Use actual loaded low-temperature recipe");
                for (int tick = 0; tick < 40; tick++) { furnace.refreshInputs(); furnace.tick(true, tick); }
                helper.assertTrue(inventory.getStackInSlot(0).isEmpty(), "Always process the reachable low-temperature input");
                if (scenario == 0) {
                    helper.assertTrue(inventory.getStackInSlot(1).isEmpty(), "1300-degree input must melt despite lava appearing first");
                    helper.assertTrue(lava.getFluidAmount() == 1000 && blood.getFluidAmount() < 1000, "Mixed 800/1300-degree work selects blazing blood");
                    helper.assertTrue(furnace.controller().getTank().getContained() == 180, "Both real inputs produce once");
                } else {
                    helper.assertTrue(lava.getFluidAmount() < 1000 && blood.getFluidAmount() == 1000, "Low work must not waste hotter fuel, even beside unreachable 2000-degree work");
                    helper.assertTrue(furnace.controller().getTank().getContained() == 90, "Unreachable recipe must not produce or block reachable work");
                }
            }
        } finally { manager.replaceRecipes(original); NativeFurnace.invalidateRecipes(); }
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID, batch = "recipe_reload")
    public static void meltingTemperatureStaysStableBetweenRenewableBurns(GameTestHelper helper) {
        var level = helper.getLevel();
        var lava = new FluidTank(1000);
        lava.fill(new FluidStack(Fluids.LAVA, 1000), IFluidHandler.FluidAction.EXECUTE);
        var controller = new ItemStack(TinkerSmeltery.smelteryController);
        var furnace = new NativeFurnace(controller, new CompoundTag(), () -> List.of(lava), () -> {});
        furnace.resize(9, 1);
        var inventory = new ItemStackHandler(1);
        inventory.setStackInSlot(0, new ItemStack(Items.GOLD_INGOT));
        furnace.bindInputs(level, inventory, new int[]{0});
        furnace.tick(true, 0);
        int hot = furnace.heatingTemperature();
        helper.assertTrue(hot >= furnace.melting().getRequiredTemp(0) && furnace.fuel().hasFuel(), "The recipe can run on lava");
        furnace.fuel().set(0, 1);
        int remainingLava = lava.getFluidAmount();
        furnace.tick(true, 3);
        helper.assertTrue(!furnace.fuel().hasFuel() && furnace.heatingTemperature() == 0 && furnace.displayedHeatingTemperature() == hot
                && lava.getFluidAmount() == remainingLava, "Fuel renews next tick without a false cold warning or an early drain");
        var clientSnapshot = new NativeFurnace(controller, furnace.save(), List::of, () -> {});
        helper.assertTrue(clientSnapshot.displayedHeatingTemperature() == hot, "A received fuel snapshot keeps the melting bar warm");
        furnace.tick(true, 4);
        helper.assertTrue(furnace.heatingTemperature() == hot && furnace.displayedHeatingTemperature() == hot
                && lava.getFluidAmount() < remainingLava, "The next ignition pays for the next burn normally");
        lava.setFluid(FluidStack.EMPTY);
        furnace.fuel().set(0, 1);
        furnace.tick(true, 7);
        helper.assertTrue(furnace.displayedHeatingTemperature() == 0, "Genuine fuel exhaustion still shows the cold warning");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID, batch = "recipe_reload")
    public static void switchingTemperaturePreservesPaidBurnAcrossReload(GameTestHelper helper) {
        var manager = helper.getLevel().getRecipeManager();
        var original = new ArrayList<>(manager.getRecipes());
        var recipes = new ArrayList<>(original);
        for (int index = 0; index < 2; index++) {
            String item = index == 0 ? "stick" : "diamond";
            int temperature = index == 0 ? 800 : 1300;
            var json = com.google.gson.JsonParser.parseString("{\"ingredient\":{\"item\":\"minecraft:" + item
                    + "\"},\"result\":{\"fluid\":\"tconstruct:molten_iron\",\"amount\":90},\"temperature\":" + temperature + ",\"time\":1000}").getAsJsonObject();
            recipes.add(TinkerSmeltery.meltingSerializer.get().fromJson(SophisticatedSmeltery.id("switch_" + index), json));
        }
        try {
            manager.replaceRecipes(recipes);
            NativeFurnace.invalidateRecipes();
            FluidTank lava = new FluidTank(1000);
            FluidTank blood = new FluidTank(1000);
            lava.fill(new FluidStack(Fluids.LAVA, 1000), IFluidHandler.FluidAction.EXECUTE);
            blood.fill(new FluidStack(TinkerFluids.blazingBlood.get(), 1000), IFluidHandler.FluidAction.EXECUTE);
            var furnace = new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), new CompoundTag(), () -> List.of(lava, blood), () -> {});
            furnace.resize(9, 1);
            var inventory = new ItemStackHandler(1);
            inventory.setStackInSlot(0, new ItemStack(Items.STICK));
            furnace.bindInputs(helper.getLevel(), inventory, new int[]{0});
            furnace.tick(true, 0);
            furnace.tick(true, 1);
            furnace.tick(true, 3);
            int lowRemaining = furnace.fuel().getFuel();
            int lowQuality = furnace.fuel().getFuelQuality();
            int lowRate = furnace.fuel().getRate();
            int lowFluid = lava.getFluidAmount();
            helper.assertTrue(lowRemaining > 0 && lowFluid < 1000, "Light and partially consume a real native lava batch");

            inventory.setStackInSlot(0, new ItemStack(Items.DIAMOND));
            furnace.refreshInputs();
            furnace.tick(true, 4);
            helper.assertTrue(furnace.fuel().getTemperature() >= 1300, "Switch to hot fuel at the very next native ignition phase");
            furnace.tick(true, 5);
            helper.assertTrue(furnace.melting().getCurrentTime(0) > 0, "The real high-temperature recipe starts before the old batch burns out");
            furnace.tick(true, 7);
            int hotRemaining = furnace.fuel().getFuel();
            int hotTemperature = furnace.fuel().getTemperature();
            int hotRate = furnace.fuel().getRate();
            int hotFluid = blood.getFluidAmount();
            helper.assertTrue(hotFluid < 1000, "Actually pay for the newly lit hot batch");
            CompoundTag state = furnace.save();
            helper.assertTrue(state.getCompound("fuel").getList("pausedBurns", net.minecraft.nbt.Tag.TAG_COMPOUND)
                    .getCompound(0).getInt("fuel") == lowRemaining, "Preserve every remaining low-temperature burn tick");
            var upgrade = ControllerBinding.bind(new ItemStack(SophisticatedSmeltery.MELTING_UPGRADE.get()), new ItemStack(TinkerSmeltery.smelteryController));
            CompoundTag cachedOnly = new CompoundTag();
            cachedOnly.put("fuel", state.getCompound("fuel").copy());
            cachedOnly.getCompound("fuel").putInt("fuel", 0);
            upgrade.getOrCreateTag().put(ControllerBinding.STATE, cachedOnly);
            helper.assertTrue(ControllerBinding.cleanForBinding(upgrade), "Drained furnace may be rebound with paused burn state");
            helper.assertTrue(!ControllerBinding.bind(upgrade, new ItemStack(TinkerSmeltery.foundryController)).getTag().contains(ControllerBinding.STATE),
                    "Rebinding resets old burn state rather than transferring it to a different furnace");

            var loaded = new NativeFurnace(new ItemStack(TinkerSmeltery.smelteryController), state, () -> List.of(lava, blood), () -> {});
            loaded.resize(state.getInt("materials"), 1);
            loaded.bindInputs(helper.getLevel(), inventory, new int[]{0});
            helper.assertTrue(loaded.fuel().getFuel() == hotRemaining && loaded.fuel().getTemperature() == hotTemperature,
                    "Restore active hot fuel exactly after NBT reload");
            lava.drain(Integer.MAX_VALUE, IFluidHandler.FluidAction.EXECUTE);
            blood.drain(Integer.MAX_VALUE, IFluidHandler.FluidAction.EXECUTE);
            inventory.setStackInSlot(0, new ItemStack(Items.STICK));
            loaded.refreshInputs();
            loaded.tick(false, 8);
            loaded.tick(false, 11);
            helper.assertTrue(loaded.fuel().getFuel() == hotRemaining, "Disabled heating neither switches nor consumes active or cached fuel");
            loaded.tick(true, 12);
            helper.assertTrue(loaded.fuel().getFuel() == lowRemaining && loaded.fuel().getTemperature() == 1000
                    && loaded.fuel().getRate() == lowRate && loaded.fuel().getFuelQuality() == lowQuality,
                    "Resume exact paid low-temperature budget and native speed without any liquid tanks");
            inventory.setStackInSlot(0, new ItemStack(Items.DIAMOND));
            loaded.refreshInputs();
            loaded.tick(true, 16);
            helper.assertTrue(loaded.fuel().getFuel() == hotRemaining && loaded.fuel().getTemperature() == hotTemperature
                    && loaded.fuel().getRate() == hotRate, "Switch back to the exact hot budget without buying another batch");
            helper.assertTrue(lava.isEmpty() && blood.isEmpty(), "Resuming paid burn must not create or refill fluid");
            helper.assertTrue(loaded.controller().getTank().getContained() == 0 && inventory.getStackInSlot(0).getCount() == 1,
                    "Partial work must not consume the actual input or produce premature output");
        } finally { manager.replaceRecipes(original); NativeFurnace.invalidateRecipes(); }
        helper.succeed();
    }


    public static final class CustomController extends SmelteryBlockEntity {
        public CustomController() { super(BlockPos.ZERO, TinkerSmeltery.smelteryController.get().defaultBlockState()); }
        @Override protected void heat() {
            if (tick % 4 == 1) meltingInventory.heatItems(3000, 100000);
            if (tick % 4 == 3) throw new IllegalStateException("Portable engine must not dispatch native world-update phase");
        }
        @Override protected MeltingModuleInventory createMeltingInventory() {
            return new MeltingModuleInventory(this, tank, Config.COMMON.smelteryOreRate) {
                @Override protected boolean tryFillTank(int index, IMeltingRecipe recipe) {
                    FluidStack output = new FluidStack(TinkerFluids.moltenGold.get(), FluidValues.INGOT);
                    if (fluidHandler.fill(output, IFluidHandler.FluidAction.SIMULATE) != output.getAmount()) return false;
                    fluidHandler.fill(output, IFluidHandler.FluidAction.EXECUTE);
                    return true;
                }
            };
        }
        @Override protected void setStructure(HeatingStructureMultiblock.StructureData structure) {
            super.setStructure(structure);
            if (structure != null) tank.setCapacity(tank.getCapacity() * 2);
        }
    }
}
