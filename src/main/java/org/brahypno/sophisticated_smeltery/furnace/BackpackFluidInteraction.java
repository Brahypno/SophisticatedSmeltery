package org.brahypno.sophisticated_smeltery.furnace;

import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.p3pp3rf1y.sophisticatedbackpacks.api.CapabilityBackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackItem;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.IBackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.network.BackpackContentsMessage;
import net.p3pp3rf1y.sophisticatedbackpacks.network.SBPPacketHandler;
import net.p3pp3rf1y.sophisticatedcore.api.IStorageWrapper;
import org.brahypno.sophisticated_smeltery.mixin.RenderInfoAccess;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeItem;
import org.brahypno.sophisticated_smeltery.upgrade.AlloyerUpgradeItem;
import slimeknights.tconstruct.smeltery.block.entity.controller.HeatingStructureBlockEntity;
import slimeknights.tconstruct.smeltery.block.controller.ControllerBlock;

public final class BackpackFluidInteraction {
    private BackpackFluidInteraction() {}

    public static int transfer(IStorageWrapper storage, IFluidHandler target, boolean execute) {
        IFluidHandler backpack = storage.getFluidHandler().orElse(null);
        if (backpack == null) return 0;
        boolean hasFluid = false;
        for (int tank = 0; tank < target.getTanks(); tank++) {
            if (!target.getFluidInTank(tank).isEmpty()) { hasFluid = true; break; }
        }
        return (hasFluid ? FluidUtil.tryFluidTransfer(backpack, target, Integer.MAX_VALUE, execute)
                : FluidUtil.tryFluidTransfer(target, backpack, Integer.MAX_VALUE, execute)).getAmount();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void rightClick(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof BackpackItem)) return;
        var storage = event.getItemStack().getCapability(CapabilityBackpackWrapper.getCapabilityInstance()).orElse(null);
        if (storage == null || storage.getRenderInfo().getUpgradeItems().stream()
                .noneMatch(stack -> stack.getItem() instanceof MeltingUpgradeItem || stack.getItem() instanceof AlloyerUpgradeItem)) return;
        var block = event.getLevel().getBlockEntity(event.getPos());
        if (block instanceof HeatingStructureBlockEntity controller) {
            var upgrades = storage.getUpgradeHandler().getTypeWrappers(MeltingUpgradeItem.TYPE);
            if (upgrades.size() == 1) {
                var upgrade = upgrades.iterator().next();
                boolean sneaking = event.getEntity().isShiftKeyDown();
                if (sneaking && upgrade.supportsMigration() && FurnaceMigration.isCandidate(controller, upgrade.packedId() != null)) {
                    if (event.getLevel() instanceof ServerLevel level) {
                        var previous = upgrade.packedId();
                        String outcome = FurnaceMigration.interact(level, event.getEntity(), controller, upgrade);
                        if (!Objects.equals(previous, upgrade.packedId()) && event.getEntity() instanceof ServerPlayer player) {
                            syncPackedUpgrade(player, storage);
                        }
                        event.getEntity().displayClientMessage(FurnaceMigration.message(outcome, controller.getDisplayName()), true);
                    } else {
                        FurnaceMigrationInput.consumeUntilReleased();
                    }
                    consume(event);
                    return;
                }
                if (!sneaking && upgrade.isOperational() && controller.getBlockState().hasProperty(ControllerBlock.IN_STRUCTURE)
                        && controller.getBlockState().getValue(ControllerBlock.IN_STRUCTURE)) {
                    if (event.getLevel() instanceof ServerLevel level && controller.getStructure() != null) {
                        if (!level.mayInteract(event.getEntity(), event.getPos())) {
                            event.getEntity().displayClientMessage(FurnaceMigration.message("permission", controller.getDisplayName()), true);
                        } else {
                            var worldTank = controller.getTank();
                            var portableTank = upgrade.getTank();
                            boolean deposit = worldTank.getContained() == 0;
                            var source = deposit ? portableTank : worldTank;
                            var target = deposit ? worldTank : portableTank;
                            int moved = 0;
                            while (source.getContained() > 0 && target.getRemainingSpace() > 0) {
                                var layer = FluidUtil.tryFluidTransfer(target, source, target.getRemainingSpace(), true);
                                if (layer.isEmpty()) break;
                                moved += layer.getAmount();
                            }
                            if (moved > 0) {
                                controller.setChanged();
                                worldTank.syncFluids();
                                upgrade.persist();
                                event.getEntity().displayClientMessage(FurnaceMigration.message(deposit ? "liquid_deposited" : "liquid_moved", moved), true);
                            } else if (source.getContained() > 0) {
                                var targetName = deposit ? controller.getDisplayName() : upgrade.getUpgradeStack().getHoverName();
                                event.getEntity().displayClientMessage(FurnaceMigration.message("liquid_full", targetName), true);
                            }
                        }
                    } else if (event.getLevel().isClientSide) {
                        // Holding right-click must not reverse the transfer when the world tank empties.
                        FurnaceMigrationInput.consumeUntilReleased();
                    }
                    consume(event);
                    return;
                }
            }
        }
        if (block == null) return;
        IFluidHandler target = block.getCapability(ForgeCapabilities.FLUID_HANDLER, event.getFace()).orElse(null);
        if (target == null) return;
        if (!event.getLevel().isClientSide) transfer(storage, target, true);
        // Consume even a blocked transfer so a full tank does not place the backpack.
        consume(event);
    }

    public static void syncPackedUpgrade(ServerPlayer player, IStorageWrapper storage) {
        if (!(storage instanceof IBackpackWrapper)) return;
        // The backpack item and its contents tooltip have separate client snapshots.
        storage.getUpgradeHandler().setRenderUpgradeItems();
        ((RenderInfoAccess)storage.getRenderInfo()).sophisticatedsmeltery$save(true);
        storage.getContentsUuid().ifPresent(id -> {
            CompoundTag snapshot = new CompoundTag();
            snapshot.put("upgradeInventory", storage.getUpgradeHandler().serializeNBT());
            SBPPacketHandler.INSTANCE.sendToClient(player, new BackpackContentsMessage(id, snapshot));
        });
        player.inventoryMenu.broadcastChanges();
    }

    private static void consume(PlayerInteractEvent.RightClickBlock event) {
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
    }
}
