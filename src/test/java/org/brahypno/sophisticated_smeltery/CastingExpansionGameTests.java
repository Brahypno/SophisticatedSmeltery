package org.brahypno.sophisticated_smeltery;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fluids.capability.templates.FluidTank;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.BackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.init.ModItems;
import net.p3pp3rf1y.sophisticatedcore.upgrades.tank.TankUpgradeItem;
import net.p3pp3rf1y.sophisticatedcore.upgrades.tank.TankUpgradeWrapper;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import org.brahypno.sophisticated_smeltery.upgrade.CastingUpgradeWrapper;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeWrapper;
import slimeknights.tconstruct.fluids.TinkerFluids;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;
import slimeknights.tconstruct.smeltery.block.component.SearedTankBlock;
import org.brahypno.sophisticated_smeltery.casting.PortableCasting;

@PrefixGameTestTemplate(false)
public final class CastingExpansionGameTests {
    private static ItemStack cast(String name) {
        return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("tconstruct", name)));
    }
    private static BackpackWrapper storage(boolean scorched, int iron) {
        var storage = new BackpackWrapper(new ItemStack(ModItems.NETHERITE_BACKPACK.get()));
        storage.getInventoryHandler();
        storage.getUpgradeHandler().setStackInSlot(0, new ItemStack(ModItems.TANK_UPGRADE.get()));
        storage.getUpgradeHandler().setStackInSlot(1, new ItemStack(scorched
                ? SophisticatedSmeltery.ADVANCED_SCORCHED_CASTING_UPGRADE.get() : SophisticatedSmeltery.ADVANCED_SEARED_CASTING_UPGRADE.get()));
        tank(storage).fill(new FluidStack(TinkerFluids.moltenIron.get(), iron), FluidAction.EXECUTE, true);
        return storage;
    }
    private static CastingUpgradeWrapper casting(BackpackWrapper storage) {
        return (CastingUpgradeWrapper)storage.getUpgradeHandler().getSlotWrappers().get(1);
    }
    private static TankUpgradeWrapper tank(BackpackWrapper storage) {
        return storage.getUpgradeHandler().getTypeWrappers(TankUpgradeItem.TYPE).iterator().next();
    }
    private static MeltingUpgradeWrapper furnace(BackpackWrapper storage) {
        return (MeltingUpgradeWrapper)storage.getUpgradeHandler().getSlotWrappers().get(2);
    }
    private static void addFurnace(BackpackWrapper storage, int iron) {
        storage.getUpgradeHandler().setStackInSlot(2, ControllerBinding.bind(new ItemStack(SophisticatedSmeltery.MELTING_UPGRADE.get()),
                new ItemStack(TinkerSmeltery.smelteryController)));
        furnace(storage).getComponents().setStackInSlot(0, new ItemStack(TinkerSmeltery.searedBricks, 32));
        furnace(storage).setHeating(false);
        furnace(storage).getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), iron), FluidAction.EXECUTE);
        furnace(storage).persist();
    }
    private static void tick(GameTestHelper helper, CastingUpgradeWrapper casting, int count) {
        for (int tick = 0; tick < count; tick++) casting.tick(null, helper.getLevel(), BlockPos.ZERO);
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void largeCastingOutputFollowsBackpackCapacityAndSurvivesRemoval(GameTestHelper helper) {
        var storage = storage(true, 0);
        var upgrades = storage.getUpgradeHandler();
        var gold = ModItems.STACK_UPGRADE_TIER_2.get();
        var iron = ModItems.STACK_UPGRADE_TIER_1.get();
        var caster = casting(storage);
        helper.assertTrue(caster.casting().outputLimit(new ItemStack(Items.IRON_INGOT)) == 64, "Default output capacity");
        helper.assertTrue(upgrades.insertItem(2, new ItemStack(gold), false).isEmpty(), "Install the 4x stack upgrade normally");
        caster = casting(storage);
        var inventory = caster.casting().inventory();
        inventory.setStackInSlot(0, cast("ingot_cast"));
        inventory.setStackInSlot(1, new ItemStack(Items.IRON_INGOT, 127));
        var tank = new FluidTank(90);
        tank.fill(new FluidStack(TinkerFluids.moltenIron.get(), 90), FluidAction.EXECUTE);
        helper.assertTrue(inventory.getSlotLimit(0) == 1 && inventory.getSlotLimit(1) == 256,
                "Stack upgrade scales only the output slot");
        var snowball = new ItemStack(Items.SNOWBALL);
        helper.assertTrue(caster.casting().outputLimit(snowball) == storage.getInventoryHandler().getBaseStackLimit(snowball),
                "Small base stacks follow the host item rules");
        helper.assertTrue(caster.casting().pour(helper.getLevel(), tank) == 90, "Cast across the signed-byte limit");
        tick(helper, caster, 60);
        helper.assertTrue(inventory.getStackInSlot(1).getCount() == 128, "Complete casting above 127");

        var tagged = new ItemStack(Items.IRON_INGOT, 256);
        tagged.getOrCreateTag().putString("test", "saved output");
        inventory.setStackInSlot(1, tagged);
        helper.assertTrue(!gold.canRemoveUpgradeFrom(storage, false).isSuccessful()
                        && !gold.canSwapUpgradeFor(new ItemStack(iron), 2, storage, false).isSuccessful(),
                "Core rejects removing or downgrading a stack upgrade needed by casting output");
        ItemStack removed = upgrades.extractItem(1, 1, false);
        ItemStack saved = ItemStack.of(removed.save(new CompoundTag()));
        helper.assertTrue(upgrades.insertItem(1, saved, false).isEmpty(), "Reinstall the saved casting upgrade");
        caster = casting(storage);
        inventory = caster.casting().inventory();
        helper.assertTrue(ItemStack.matches(inventory.getStackInSlot(1), tagged), "Reinstall preserves size and tags even when a legacy Count would be zero");
        helper.assertTrue(inventory.extractItem(1, 64, false).getCount() == 64
                        && inventory.extractItem(1, 64, false).getCount() == 64 && inventory.getStackInSlot(1).getCount() == 128
                        && gold.canSwapUpgradeFor(new ItemStack(iron), 2, storage, false).isSuccessful(),
                "Taking two normal stacks leaves exactly what the lower tier can support");

        upgrades.setStackInSlot(2, ItemStack.EMPTY);
        caster = casting(storage);
        inventory = caster.casting().inventory();
        helper.assertTrue(inventory.getStackInSlot(1).getCount() == 128 && inventory.getSlotLimit(1) == 64,
                "Rebuilding after an external downgrade does not discard the over-capacity items");
        inventory.setStackInSlot(1, new ItemStack(Items.IRON_INGOT, 128));
        tank.fill(new FluidStack(TinkerFluids.moltenIron.get(), 90), FluidAction.EXECUTE);
        helper.assertTrue(caster.casting().pour(helper.getLevel(), tank) == 0 && tank.getFluidAmount() == 90
                        && inventory.getStackInSlot(1).getCount() == 128,
                "An externally reduced capacity holds the existing output and blocks another pour");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void standaloneSwitchPreservesReturnCoolingAndSavedSettings(GameTestHelper helper) {
        var storage = storage(false, 45);
        var casting = casting(storage);
        casting.casting().inventory().setStackInSlot(0, cast("ingot_cast"));
        casting.setAutomatic(true);
        tick(helper, casting, 100);
        helper.assertTrue(casting.controller().isEmpty() && casting.casting().fluid().getAmount() == 45, "Tank alone feeds partial casting");
        casting.setCastingEnabled(false);
        helper.assertTrue(casting.returnFluid(helper.getLevel()) == 45 && tank(storage).getContents().getAmount() == 45,
                "Disabled standalone casting can return partial liquid to the actual backpack tank");
        tank(storage).fill(new FluidStack(TinkerFluids.moltenIron.get(), 135), FluidAction.EXECUTE, false);
        tick(helper, casting, 60);
        helper.assertTrue(casting.pour(helper.getLevel()) == 0 && tank(storage).getContents().getAmount() == 180, "Off blocks automatic and manual pouring");
        casting.setCastingEnabled(true);
        tick(helper, casting, 10);
        casting.setCastingEnabled(false);
        casting.setOutputToStorage(true);
        storage.getUpgradeHandler().setStackInSlot(3, new ItemStack(SophisticatedSmeltery.SEARED_CASTING_UPGRADE.get()));
        casting = casting(storage);
        helper.assertTrue(!casting.isCastingEnabled() && casting.isOutputToStorage() && !casting.canRemove(), "Persist switch, destination and busy removal lock across rebuild");
        tick(helper, casting, 100);
        helper.assertTrue(storage.getInventoryHandler().getStackInSlot(0).is(Items.IRON_INGOT)
                && tank(storage).getContents().getAmount() == 90 && casting.canRemove(), "Off still cools and delivers the existing batch, without starting another");
        casting.setCastingEnabled(true);
        tick(helper, casting, 60);
        helper.assertTrue(storage.getInventoryHandler().getStackInSlot(0).getCount() == 2 && tank(storage).getContents().isEmpty(),
                "Turning back on resumes tank-fed automatic casting and delivers the next batch");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void sourcePriorityAndOutputCapacityConserveFluid(GameTestHelper helper) {
        var storage = storage(false, 180);
        addFurnace(storage, 45);
        furnace(storage).getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
        furnace(storage).persist();
        var casting = casting(storage);
        casting.casting().inventory().setStackInSlot(0, cast("ingot_cast"));
        helper.assertTrue(casting.pour(helper.getLevel()) == 90 && tank(storage).getContents().getAmount() == 135
                && furnace(storage).getTank().getContained() == 90, "Use bottom iron first, top up from tank without touching upper gold");
        tick(helper, casting, 60);
        helper.assertTrue(casting.pour(helper.getLevel()) == 90 && tank(storage).getContents().getAmount() == 45
                && furnace(storage).getTank().getContained() == 90,
                "Gold cannot mix with stacked iron, but matching iron from the tank remains usable");
        tick(helper, casting, 60);
        helper.assertTrue(casting.casting().inventory().getStackInSlot(1).getCount() == 2, "Both sources preserve exact output and fluid quantities");

        tank(storage).fill(new FluidStack(TinkerFluids.moltenIron.get(), 135), FluidAction.EXECUTE, true);
        var output = casting.casting().inventory();
        // Gold can use the bottom furnace fluid; use a foreign item to test rejection of all sources.
        output.setStackInSlot(1, new ItemStack(Items.DIAMOND));
        helper.assertTrue(casting.pour(helper.getLevel()) == 0, "Different result cannot overwrite output");
        ItemStack namedIron = new ItemStack(Items.IRON_INGOT);
        namedIron.getOrCreateTag().putInt("custom", 1);
        output.setStackInSlot(1, namedIron);
        helper.assertTrue(casting.pour(helper.getLevel()) == 0, "Different NBT cannot merge");
        output.setStackInSlot(1, new ItemStack(Items.IRON_INGOT, 64));
        helper.assertTrue(casting.pour(helper.getLevel()) == 0 && tank(storage).getContents().getAmount() == 180
                && furnace(storage).getTank().getContained() == 90, "Full result consumes neither source");
        output.setStackInSlot(1, new ItemStack(Items.IRON_INGOT, 63));
        helper.assertTrue(casting.pour(helper.getLevel()) == 90, "Accept exactly remaining stack space from matching source");
        tick(helper, casting, 60);
        helper.assertTrue(output.getStackInSlot(1).getCount() == 64 && tank(storage).getContents().getAmount() == 90, "Merge without overflow");
        output.extractItem(1, 1, false);
        helper.assertTrue(casting.pour(helper.getLevel()) == 90 && output.extractItem(1, 63, false).getCount() == 63,
                "Old output remains removable during the next cooldown");
        helper.assertTrue(output.extractItem(0, 1, false).isEmpty(), "Active mold stays locked");
        tick(helper, casting, 60);
        helper.assertTrue(output.getStackInSlot(1).getCount() == 1 && tank(storage).getContents().isEmpty(), "Next batch finishes once");
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void outputDeliveryHandlesFullStorageAndDynamicResults(GameTestHelper helper) {
        for (boolean meltingAtEnd : new boolean[]{false, true}) {
            var storage = storage(false, 270);
            addFurnace(storage, 0);
            var melting = furnace(storage);
            if (meltingAtEnd) melting.toggleMeltingSlotPosition();
            var host = storage.getInventoryHandler();
            var casting = casting(storage);
            var output = casting.casting().inventory();
            output.setStackInSlot(0, cast("ingot_cast"));
            casting.setOutputToStorage(true);
            int count = melting.getMeltingSlotCount();
            helper.assertTrue(count > 1 && count < host.getSlots(), "Fixture has both melting and ordinary slots");
            int meltingSlot = melting.getFirstMeltingSlot();
            int ordinarySlot = meltingAtEnd ? 0 : count;
            host.setStackInSlot(meltingSlot, new ItemStack(Items.IRON_INGOT));
            casting.pour(helper.getLevel());
            tick(helper, casting, 60);
            helper.assertTrue(host.getStackInSlot(meltingSlot).getCount() == 1
                    && host.getStackInSlot(ordinarySlot).is(Items.IRON_INGOT), "Deliver to an ordinary slot even when a matching melting stack exists");

            for (int slot = 0; slot < host.getSlots(); slot++) {
                if (!melting.isMeltingSlot(slot)) host.setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
            }
            for (int batch = 0; batch < 2; batch++) {
                casting.pour(helper.getLevel());
                tick(helper, casting, 60);
            }
            helper.assertTrue(host.getStackInSlot(meltingSlot).getCount() == 1 && host.getStackInSlot(meltingSlot + 1).isEmpty()
                    && output.getStackInSlot(1).is(Items.IRON_INGOT) && output.getStackInSlot(1).getCount() == 2,
                    "Keep both results in casting while ordinary slots are full, including with empty and matching melting slots");

            host.setStackInSlot(ordinarySlot, ItemStack.EMPTY);
            tick(helper, casting, 2);
            helper.assertTrue(host.getStackInSlot(ordinarySlot).is(Items.IRON_INGOT) && host.getStackInSlot(ordinarySlot).getCount() == 2
                    && host.getStackInSlot(meltingSlot).getCount() == 1 && output.getStackInSlot(1).isEmpty(),
                    "Retry into newly available ordinary space and deliver each result once");
        }
        for (boolean switched : new boolean[]{false, true}) {
            var dynamicStorage = storage(false, 0);
            tank(dynamicStorage).fill(new FluidStack(switched ? TinkerFluids.moltenGold.get() : TinkerFluids.moltenIron.get(), 90), FluidAction.EXECUTE, true);
            var dynamicCasting = casting(dynamicStorage);
            dynamicCasting.setMode(switched ? PortableCasting.Mode.TABLE : PortableCasting.Mode.BASIN);
            ItemStack input = switched ? new ItemStack(Items.IRON_INGOT)
                    : new ItemStack(TinkerSmeltery.searedTank.get(SearedTankBlock.TankType.INGOT_TANK));
            input.getOrCreateTag().putInt("retained", 1729);
            dynamicCasting.casting().inventory().setStackInSlot(0, input);
            dynamicCasting.setOutputToStorage(true);
            helper.assertTrue(dynamicCasting.pour(helper.getLevel()) == 90, "Use the native recipe's actual amount");
            tick(helper, dynamicCasting, 60);
            ItemStack result = dynamicStorage.getInventoryHandler().getStackInSlot(0);
            if (switched) helper.assertTrue(result.is(cast("ingot_cast").getItem()), "Deliver the switchSlots result, consuming the ingot template");
            else {
                var handler = result.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).orElseThrow(IllegalStateException::new);
                helper.assertTrue(result.getTag().getInt("retained") == 1729 && handler.getFluidInTank(0).getAmount() == 90,
                        "Preserve the result's dynamic fluid and custom NBT");
            }
            helper.assertTrue(dynamicCasting.casting().inventory().getStackInSlot(0).isEmpty() && dynamicCasting.casting().inventory().getStackInSlot(1).isEmpty()
                    && tank(dynamicStorage).getContents().isEmpty(), "Deliver exactly once, without leaving a duplicate template or fluid");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", templateNamespace = SophisticatedSmeltery.MODID)
    public static void scorchedLockRefillsExactConsumedTemplateAndSurvivesReload(GameTestHelper helper) {
        var storage = storage(true, 270);
        var casting = casting(storage);
        ItemStack template = cast("ingot_sand_cast");
        template.getOrCreateTag().putInt("template", 7);
        casting.casting().inventory().setStackInSlot(0, template.copy());
        casting.casting().toggleCastLock();
        storage.getInventoryHandler().setStackInSlot(0, cast("ingot_sand_cast"));
        storage.getInventoryHandler().setStackInSlot(1, template.copyWithCount(2));
        casting.setAutomatic(true);
        storage.getUpgradeHandler().setStackInSlot(3, new ItemStack(SophisticatedSmeltery.SEARED_CASTING_UPGRADE.get()));
        casting = casting(storage);
        helper.assertTrue(ItemStack.isSameItemSameTags(template, casting.casting().lockedCast()), "Lock survives a real wrapper rebuild");
        helper.assertTrue(!casting.casting().inventory().isItemValid(0, cast("ingot_cast")), "Locked slot refuses another mold");
        tick(helper, casting, 200);
        helper.assertTrue(casting.casting().inventory().getStackInSlot(1).getCount() == 3 && tank(storage).getContents().isEmpty()
                && storage.getInventoryHandler().getStackInSlot(1).isEmpty() && storage.getInventoryHandler().getStackInSlot(0).getCount() == 1,
                "Three casts consume exactly three matching templates, leaving the different-NBT template untouched");
        tank(storage).fill(new FluidStack(TinkerFluids.moltenIron.get(), 90), FluidAction.EXECUTE, false);
        tick(helper, casting, 60);
        helper.assertTrue(tank(storage).getContents().getAmount() == 90, "Missing locked template waits without consuming an unrelated item");
        storage.getInventoryHandler().setStackInSlot(1, template.copy());
        tick(helper, casting, 60);
        helper.assertTrue(casting.casting().inventory().getStackInSlot(1).getCount() == 4, "Adding a matching template resumes automatically");
        helper.succeed();
    }
}
