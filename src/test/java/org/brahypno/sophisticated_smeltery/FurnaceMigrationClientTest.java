package org.brahypno.sophisticated_smeltery;

import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.registries.ForgeRegistries;
import net.p3pp3rf1y.sophisticatedbackpacks.api.CapabilityBackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackStorage;
import net.p3pp3rf1y.sophisticatedcore.client.gui.StorageScreenBase;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.WidgetBase;
import org.brahypno.sophisticated_smeltery.client.MeltingUpgradeTab;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import org.brahypno.sophisticated_smeltery.furnace.FurnaceMigration;
import org.brahypno.sophisticated_smeltery.furnace.PackedFurnaces;
import org.brahypno.sophisticated_smeltery.mixin.HeatingControllerAccess;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeContainer;
import org.lwjgl.glfw.GLFW;
import slimeknights.tconstruct.fluids.TinkerFluids;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;
import slimeknights.tconstruct.smeltery.block.controller.ControllerBlock;
import slimeknights.tconstruct.smeltery.block.entity.controller.HeatingStructureBlockEntity;

@Mod.EventBusSubscriber(modid = SophisticatedSmeltery.MODID, value = Dist.CLIENT)
public final class FurnaceMigrationClientTest {
    private static final boolean ENABLED = Boolean.getBoolean("sophisticatedsmeltery.furnaceMigrationSmoke");
    private static int stage;
    private static int ticks;
    private static String expectedTooltip;
    private static boolean tooltipSeen;
    private static volatile BlockPos transmuteSource;
    private static volatile BlockPos transmuteDestination;
    private static boolean packedSynced;
    private static boolean deployedSynced;
    private static volatile BlockPos overviewAnchor;
    private static int overviewTicks;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || stage == 7) return;
        Minecraft mc = Minecraft.getInstance();
        if (++ticks > 5400) throw new IllegalStateException("Furnace migration client timed out at stage " + stage);
        if (stage == 0 && mc.screen != null && mc.screen.getClass().getSimpleName().equals("AccessibilityOnboardingScreen")) {
            mc.setScreen(new TitleScreen());
        }
        if (stage == 0 && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            mc.options.guiScale().set(1);
            GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1280, 720);
            stage = 1;
            mc.createWorldOpenFlows().createFreshLevel("migration-" + System.currentTimeMillis(),
                    new LevelSettings("Furnace migration UI test", GameType.CREATIVE, false, Difficulty.PEACEFUL,
                            true, new GameRules(), WorldDataConfiguration.DEFAULT), new WorldOptions(42L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        }
        if (ModList.get().isLoaded("esotericism_tinker")) {
            tickTransmute(mc);
            return;
        }
        if (stage == 20 && overviewAnchor != null && mc.player != null && mc.level != null
                && mc.level.getBlockState(overviewAnchor.above(62)).is(TinkerSmeltery.searedGlass.get())
                && mc.player.getY() > overviewAnchor.getY() + 25 && ++overviewTicks >= 40) {
            screenshot("maximum-smeltery-redeployed");
            stage = 7;
            mc.stop();
            return;
        }
        if ((stage == 1 || stage == 3) && mc.player != null && mc.screen == null && mc.getSingleplayerServer() != null) {
            boolean sameType = stage == 3;
            stage++;
            var server = mc.getSingleplayerServer();
            var playerId = mc.player.getUUID();
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var anchor = player.blockPosition().offset(sameType ? -5 : 5, 2, 0);
                var furnace = FurnaceMigrationGameTests.makeSmeltery(player.serverLevel(), anchor);
                if (sameType) {
                    furnace.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
                    furnace.getMeltingInventory().setStackInSlot(0, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT));
                }
                ItemStack backpack = sameType
                        ? FurnaceMigrationGameTests.backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(), new ItemStack(TinkerSmeltery.smelteryController))
                        : FurnaceMigrationGameTests.backpack(SophisticatedSmeltery.ADVANCED_FOUNDRY_UPGRADE.get(), new ItemStack(TinkerSmeltery.foundryController));
                player.setItemInHand(InteractionHand.MAIN_HAND, backpack);
                if (sameType) {
                    var inventory = FurnaceMigrationGameTests.getUpgrade(backpack).getStorage().getInventoryHandler();
                    for (int slot = 0; slot < inventory.getSlots(); slot++) {
                        inventory.setStackInSlot(slot, new ItemStack(net.minecraft.world.item.Items.COBBLESTONE));
                    }
                }
                check(FurnaceMigration.interact(player.serverLevel(), player, furnace,
                        FurnaceMigrationGameTests.getUpgrade(backpack)).equals("packed"), "Pack fixture furnace");
                player.inventoryMenu.broadcastChanges();
                backpack.getItem().use(player.level(), player, InteractionHand.MAIN_HAND);
            });
        }
    }

    private static void tickTransmute(Minecraft mc) {
        if (mc.player == null || mc.screen != null || mc.getSingleplayerServer() == null) return;
        var server = mc.getSingleplayerServer();
        var playerId = mc.player.getUUID();
        if (stage == 1) {
            stage = 10;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var level = player.serverLevel();
                BlockPos source = player.blockPosition().offset(2, 1, 2);
                BlockPos destination = player.blockPosition().offset(-2, 1, 2);
                var controller = transmuteBlock("transmute_controller").defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
                var bricks = transmuteBlock("ashen_bricks").defaultBlockState();
                for (BlockPos pos : BlockPos.betweenClosed(source.offset(-1, -1, 0), source.offset(1, 1, 2))) {
                    if (!pos.equals(source.south())) level.setBlockAndUpdate(pos, bricks);
                }
                level.setBlockAndUpdate(source.south().east(), transmuteBlock("ashen_fuel_tank").defaultBlockState());
                level.setBlockAndUpdate(source.east(), transmuteBlock("ashen_drain").defaultBlockState());
                level.setBlockAndUpdate(source.south().below(), transmuteBlock("ashen_heater").defaultBlockState());
                level.setBlockAndUpdate(source, controller);
                level.setBlockAndUpdate(destination, controller);
                var furnace = (HeatingStructureBlockEntity)level.getBlockEntity(source);
                ((HeatingControllerAccess)furnace).sophisticatedsmeltery$checkStructure();
                check(furnace.getStructure() != null, "World Transmute furnace forms: " + furnace.getStructureResult());
                furnace.getTank().fill(new FluidStack(TinkerFluids.moltenIron.get(), 90), FluidAction.EXECUTE);
                furnace.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 90), FluidAction.EXECUTE);
                furnace.getMeltingInventory().setStackInSlot(0, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT));
                var tank = (slimeknights.tconstruct.smeltery.block.entity.ITankBlockEntity)level.getBlockEntity(source.south().east());
                tank.getTank().fill(new FluidStack(TinkerFluids.moltenGold.get(), 180), FluidAction.EXECUTE);
                var backpack = FurnaceMigrationGameTests.backpack(SophisticatedSmeltery.ADVANCED_TRANSMUTE_UPGRADE.get(), new ItemStack(controller.getBlock()));
                FurnaceMigrationGameTests.getUpgrade(backpack).getComponents().setStackInSlot(0, new ItemStack(bricks.getBlock(), 25));
                player.setItemInHand(InteractionHand.MAIN_HAND, backpack);
                player.inventoryMenu.broadcastChanges();
                transmuteDestination = destination;
                transmuteSource = source;
            });
        } else if (stage == 10 && transmuteSource != null && formed(mc, transmuteSource)
                && mc.player.getMainHandItem().getItem() instanceof net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackItem) {
            stage = 17;
            clickController(mc, transmuteSource, false);
        } else if (stage == 17 && mc.level.getBlockEntity(transmuteSource) instanceof HeatingStructureBlockEntity source
                && source.getTank().getContained() == 0) {
            check(formed(mc, transmuteSource), "Ordinary client right-click drains both layers and leaves the structure in place");
            stage = 23;
            clickController(mc, transmuteSource, false);
        } else if (stage == 23 && mc.level.getBlockEntity(transmuteSource) instanceof HeatingStructureBlockEntity source
                && source.getTank().getContained() == 180) {
            check(source.getTank().getFluidInTank(0).getFluid() == TinkerFluids.moltenIron.get()
                    && source.getTank().getFluidInTank(1).getFluid() == TinkerFluids.moltenGold.get(),
                    "Clicking the empty controller puts both layers back in order");
            stage = 24;
            clickController(mc, transmuteSource, false);
        } else if (stage == 24 && mc.level.getBlockEntity(transmuteSource) instanceof HeatingStructureBlockEntity source
                && source.getTank().getContained() == 0) {
            stage = 11;
            clickController(mc, transmuteSource, true);
        } else if (stage == 11 && packedSynced && !formed(mc, transmuteSource)) {
            stage = 12;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var backpack = player.getMainHandItem();
                check(FurnaceMigrationGameTests.getUpgrade(backpack).packedId() != null, "Client click packed Transmute");
                backpack.getItem().use(player.level(), player, InteractionHand.MAIN_HAND);
            });
        } else if (stage == 14) {
            var target = (HeatingStructureBlockEntity)mc.level.getBlockEntity(transmuteDestination);
            target.updateFluidsFromPacket(java.util.List.of(new FluidStack(TinkerFluids.moltenGold.get(), 90)));
            target.getTank().read(new net.minecraft.nbt.CompoundTag()); // Reproduce an empty tank with a stale model.
            check(!displayedFluid(target).isEmpty(), "The fixture has a stale rendered fluid");
            stage = 15;
            clickController(mc, transmuteDestination, true);
        } else if (stage == 15 && deployedSynced && formed(mc, transmuteDestination)) {
            var target = (HeatingStructureBlockEntity)mc.level.getBlockEntity(transmuteDestination);
            var clientDrain = mc.level.getBlockEntity(transmuteDestination.east());
            if (!(clientDrain instanceof slimeknights.tconstruct.smeltery.block.entity.component.DrainBlockEntity drain)) return;
            check(displayedFluid(target).isEmpty() && drain.getDisplayFluid().isEmpty(),
                    "The empty deployment clears the controller and drain models on the client");
            stage = 16;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var furnace = (HeatingStructureBlockEntity)player.serverLevel().getBlockEntity(transmuteDestination);
                var upgrade = FurnaceMigrationGameTests.getUpgrade(player.getMainHandItem());
                check(furnace.getStructure() != null && furnace.getTank().getContained() == 0
                        && upgrade.packedId() == null && upgrade.getTank().getContained() == 360
                        && ((slimeknights.tconstruct.smeltery.block.entity.ITankBlockEntity)player.serverLevel()
                        .getBlockEntity(transmuteDestination.south().east())).getTank().isEmpty(),
                        "Client redeployed original Transmute structure and kept merged fluid in the backpack");
                mc.execute(() -> {
                    stage = 7;
                    SophisticatedSmeltery.LOGGER.info("TRANSMUTE MIGRATION CLIENT PASSED: packed state arrives with feedback, GUI shows merged capacity, deployment clears both snapshots");
                    mc.stop();
                });
            });
        }
    }

    private static FluidStack displayedFluid(HeatingStructureBlockEntity controller) {
        return controller.getModelData().get(slimeknights.tconstruct.library.client.model.ModelProperties.FLUID_STACK);
    }

    @SubscribeEvent
    public static void packedFeedback(ClientChatReceivedEvent.System event) {
        if (!ENABLED || !event.isOverlay() || !(event.getMessage().getContents() instanceof TranslatableContents message)) return;
        boolean packing = stage == 11 && message.getKey().equals("gui.sophisticated_smeltery.migration.packed");
        boolean deploying = stage == 15 && message.getKey().equals("gui.sophisticated_smeltery.migration.deployed");
        check(!java.util.Set.of("gui.sophisticated_smeltery.migration.merged", "gui.sophisticated_smeltery.migration.unmerged",
                "gui.sophisticated_smeltery.migration.absorbed").contains(message.getKey()), "The menu does not emit a redundant success overlay");
        if (!packing && !deploying) return;
        checkBackpackSnapshots(packing, false);
        if (packing) packedSynced = true;
        if (deploying) deployedSynced = true;
    }

    private static void checkBackpackSnapshots(boolean packed, boolean merged) {
        var backpack = Minecraft.getInstance().player.getMainHandItem().getCapability(CapabilityBackpackWrapper.getCapabilityInstance())
                .orElseThrow(IllegalStateException::new);
        var id = backpack.getContentsUuid().orElseThrow();
        var contents = BackpackStorage.get().getBackpackContents(id).orElseThrow();
        var upgrades = contents.getCompound("upgradeInventory").getList("Items", Tag.TAG_COMPOUND);
        boolean tagged = false;
        boolean snapshotMerged = false;
        for (int i = 0; i < upgrades.size(); i++) {
            ItemStack stack = ItemStack.of(upgrades.getCompound(i));
            if (stack.hasTag() && stack.getTag().hasUUID(PackedFurnaces.UPGRADE_REFERENCE)) {
                tagged = true;
                snapshotMerged = stack.getTag().getCompound("packedFurnaceSummary").getBoolean("merged");
            }
        }
        boolean renderSnapshot = backpack.getRenderInfo().getUpgradeItems().stream()
                .anyMatch(stack -> stack.hasTag() && stack.getTag().hasUUID(PackedFurnaces.UPGRADE_REFERENCE));
        check(tagged == packed && renderSnapshot == packed && snapshotMerged == merged,
                "Backpack contents and render snapshots match the visible state");
    }

    private static net.minecraft.world.level.block.Block transmuteBlock(String name) {
        return ForgeRegistries.BLOCKS.getValue(ResourceLocation.fromNamespaceAndPath("esotericism_tinker", name));
    }

    private static boolean formed(Minecraft mc, BlockPos pos) {
        var state = mc.level.getBlockState(pos);
        return state.hasProperty(ControllerBlock.IN_STRUCTURE) && state.getValue(ControllerBlock.IN_STRUCTURE);
    }

    private static void clickController(Minecraft mc, BlockPos pos, boolean sneak) {
        var player = mc.player;
        var connection = mc.getConnection();
        if (sneak) connection.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY));
        player.setShiftKeyDown(sneak);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos.north()).add(0, 0, 0.5), Direction.NORTH, pos, false);
        check(mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit).consumesAction(), "Consume Transmute controller click");
        player.setShiftKeyDown(false);
        if (sneak) connection.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY));
    }

    @SubscribeEvent
    public static void render(ScreenEvent.Render.Post event) {
        if (!ENABLED || (stage != 2 && stage != 4 && stage != 5 && stage != 6 && stage != 12 && stage != 13
                && stage != 18 && stage != 21 && stage != 22 && stage != 25)
                || !(event.getScreen() instanceof StorageScreenBase<?> screen)) return;
        var container = screen.getMenu().getUpgradeContainers().values().stream()
                .filter(MeltingUpgradeContainer.class::isInstance).map(MeltingUpgradeContainer.class::cast).findFirst().orElseThrow();
        var tab = screen.getUpgradeSettingsControl().children().stream()
                .filter(MeltingUpgradeTab.class::isInstance).map(MeltingUpgradeTab.class::cast).findFirst().orElseThrow();
        if (!container.isOpen()) {
            screen.mouseClicked(tab.getX() + 8, tab.getY() + 12, 0);
            return;
        }
        var wrapper = container.getUpgradeWrapper();
        if (stage == 18 && wrapper.packedId() == null) {
            checkBackpackSnapshots(false, false);
            check(wrapper.packedId() == null && wrapper.getTank().getCapacity() > 0 && wrapper.getTank().getContained() == 90,
                    "The confirmed permanent merge clears the structure and restores its capacity");
            check(!wrapper.getComponents().getStackInSlot(0).isEmpty(), "The confirmed permanent merge shows real component stacks");
            stage = 20;
            SophisticatedSmeltery.LOGGER.info("FURNACE MIGRATION CLIENT PASSED: live merge/detach, disabled tooltip, and double-click permanent merge");
            var minecraft = Minecraft.getInstance();
            minecraft.player.closeContainer();
            minecraft.options.hideGui = true;
            buildOverview(minecraft);
            return;
        }
        if (stage == 12) check(wrapper.packedId() != null, "The first upgrade tab render shows the packed furnace");
        if (wrapper.packedId() == null) return;
        var button = tab.children().stream().filter(WidgetBase.class::isInstance).map(WidgetBase.class::cast)
                .filter(child -> child.getWidth() == 18 && child.getHeight() == 17 && child.getX() == tab.getX() + 65)
                .findFirst().orElseThrow();
        int x = button.getX() + 5;
        int y = button.getY() + 5;
        check(y + 12 < screen.height, "Merge button is visible on-screen, bottom=" + (y + 12) + ", height=" + screen.height);
        if (stage == 12) {
            checkWidgetTooltip(event, screen, button, x, y,
                    Component.translatable("gui.sophisticated_smeltery.migration.preview_items").getString());
            checkWidgetTooltip(event, screen, button, x, y,
                    Component.translatable("gui.sophisticated_smeltery.migration.fluid_amount",
                            new FluidStack(TinkerFluids.moltenGold.get(), 1).getDisplayName(), 180L).getString());
            screenshot(event, "packed-contents");
            check(wrapper.hasTransmuteControls() && wrapper.canMergePacked() && button.mouseClicked(x, y, 0),
                    "Click Merge on an advanced Transmute upgrade");
            stage = 13;
        } else if (stage == 13 && wrapper.packedSummary().getBoolean("merged")) {
            checkBackpackSnapshots(true, true);
            check(wrapper.getFurnace().heatingTemperature() > 0 && wrapper.getTank().getContained() == 360,
                    "Merged Transmute heater, controller fluid and fluid stored in its separate tank are usable");
            checkTankTooltip(event, screen, tab,
                    slimeknights.tconstruct.smeltery.client.screen.module.GuiSmelteryTank.TOOLTIP_CAPACITY.getString());
            screenshot(event, "merged-capacity");
            stage = 14;
            Minecraft.getInstance().player.closeContainer();
        } else if (stage == 2) {
            check(!wrapper.canMergePacked(), "Mixed-type merge disabled");
            var packed = ControllerBinding.getControllerName(wrapper.packedController());
            var bound = ControllerBinding.getControllerName(ControllerBinding.getController(container.getUpgradeStack()));
            expectedTooltip = Component.translatable("gui.sophisticated_smeltery.migration.mismatch", packed, bound).getString();
            tooltipSeen = false;
            button.renderTooltip(screen, event.getGuiGraphics(), x, y);
            check(tooltipSeen, "Disabled merge button renders the two furnace names");
            check(!button.mouseClicked(x, y, 0), "Disabled button rejects clicks");
            stage = 3;
            Minecraft.getInstance().player.closeContainer();
        } else if (stage == 4) {
            check(wrapper.canMergePacked() && button.mouseClicked(x, y, 0), "Same-type button sends merge");
            stage = 21;
        } else if (stage == 21 && screen.getMenu().getErrorUpgradeSlotChangeResult().isPresent()) {
            var error = screen.getMenu().getErrorUpgradeSlotChangeResult().orElseThrow().getErrorMessage().orElseThrow();
            check(error.getContents() instanceof TranslatableContents translated
                    && translated.getKey().equals("gui.sophisticated_smeltery.migration.capacity")
                    && !wrapper.packedSummary().getBoolean("merged"), "The menu shows why the full backpack rejects the merge");
            var mc = Minecraft.getInstance();
            var server = mc.getSingleplayerServer();
            var id = mc.player.getUUID();
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(id);
                var inventory = FurnaceMigrationGameTests.getUpgrade(player.getMainHandItem()).getStorage().getInventoryHandler();
                for (int slot = 0; slot < inventory.getSlots(); slot++) inventory.setStackInSlot(slot, ItemStack.EMPTY);
                player.containerMenu.broadcastChanges();
            });
            stage = 22;
        } else if (stage == 22 && wrapper.getStorage().getInventoryHandler().getStackInSlot(0).isEmpty()) {
            check(button.mouseClicked(x, y, 0), "Retry the merge once space is available");
            stage = 5;
        } else if (stage == 5 && wrapper.packedSummary().getBoolean("merged")) {
            checkBackpackSnapshots(true, true);
            check(wrapper.getTank().getCapacity() > 0, "Server syncs virtual capacity to the client");
            check(button.mouseClicked(x, y, 0), "Detach button sends request");
            stage = 6;
        } else if (stage == 6 && !wrapper.packedSummary().getBoolean("merged")) {
            checkBackpackSnapshots(true, false);
            check(wrapper.getTank().getCapacity() == 0 && wrapper.getTank().getContained() == 90,
                    "Server syncs over-capacity molten fluid when the structure is detached");
            var permanent = permanentMergeButton(tab);
            check(permanent.mouseClicked(permanent.getX() + 5, permanent.getY() + 5, 0) && wrapper.packedId() != null,
                    "First permanent click arms confirmation");
            stage = 25;
        } else if (stage == 25) {
            var permanent = permanentMergeButton(tab);
            int confirmX = permanent.getX() + 5;
            int confirmY = permanent.getY() + 5;
            checkWidgetTooltip(event, screen, permanent, confirmX, confirmY,
                    Component.translatable("gui.sophisticated_smeltery.migration.absorb_confirm").getString());
            screenshot(event, "permanent-confirmation");
            stage = 18;
            check(permanent.mouseClicked(confirmX, confirmY, 0), "Second permanent click sends the request");
        }
    }

    private static WidgetBase permanentMergeButton(MeltingUpgradeTab tab) {
        return tab.children().stream().filter(WidgetBase.class::isInstance).map(WidgetBase.class::cast)
                .filter(child -> child.getWidth() == 18 && child.getHeight() == 17 && child.getX() == tab.getX() + 88)
                .findFirst().orElseThrow();
    }

    private static void screenshot(ScreenEvent.Render.Post event, String name) {
        event.getGuiGraphics().flush();
        screenshot(name);
    }

    private static void screenshot(String name) {
        Minecraft minecraft = Minecraft.getInstance();
        var path = minecraft.gameDirectory.toPath().resolve("screenshots").resolve(name + ".png");
        try (var image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
            Files.createDirectories(path.getParent());
            image.writeToFile(path);
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot save " + path, exception);
        }
    }

    private static void buildOverview(Minecraft minecraft) {
        var server = minecraft.getSingleplayerServer();
        var playerId = minecraft.player.getUUID();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(playerId);
            var level = player.serverLevel();
            BlockPos anchor = player.blockPosition().south(120).atY(110);
            FurnaceMigrationGameTests.buildSmelteryShell(level, anchor.offset(-7, -1, 0), anchor.offset(8, 62, 15));
            FurnaceMigrationGameTests.maximumSmelteryComponents(anchor).forEach(level::setBlockAndUpdate);
            var furnace = FurnaceMigrationGameTests.controller(level, anchor);
            ((HeatingControllerAccess)furnace).sophisticatedsmeltery$checkStructure();
            ItemStack backpack = FurnaceMigrationGameTests.backpack(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get(),
                    new ItemStack(TinkerSmeltery.smelteryController));
            player.setItemInHand(InteractionHand.MAIN_HAND, backpack);
            var upgrade = FurnaceMigrationGameTests.getUpgrade(backpack);
            check(FurnaceMigration.interact(level, player, furnace, upgrade).equals("packed")
                    && FurnaceMigration.interact(level, player, furnace, upgrade).equals("deployed"), "Build the photographed maximum furnace through migration");
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.teleportTo(level, anchor.getX() + 25.5, anchor.getY() + 34.0, anchor.getZ() - 70.5, 18.0f, 2.0f);
            overviewAnchor = anchor;
        });
    }

    private static void checkTankTooltip(ScreenEvent.Render.Post event, StorageScreenBase<?> screen, MeltingUpgradeTab tab, String expected) {
        var tank = tab.children().stream().filter(WidgetBase.class::isInstance).map(WidgetBase.class::cast)
                .filter(child -> child.getWidth() == 106 && child.getHeight() == 106).findFirst().orElseThrow();
        checkWidgetTooltip(event, screen, tank, tank.getX() + 50, tank.getY() + 50, expected);
    }

    private static void checkWidgetTooltip(ScreenEvent.Render.Post event, StorageScreenBase<?> screen,
                                           WidgetBase widget, int x, int y, String expected) {
        expectedTooltip = expected;
        tooltipSeen = false;
        widget.renderTooltip(screen, event.getGuiGraphics(), x, y);
        expectedTooltip = null;
        check(tooltipSeen, "Rendered tooltip includes " + expected);
    }

    @SubscribeEvent
    public static void tooltip(RenderTooltipEvent.GatherComponents event) {
        if (ENABLED && expectedTooltip != null) {
            tooltipSeen |= event.getTooltipElements().stream()
                    .flatMap(element -> element.left().stream())
                    .anyMatch(text -> text.getString().equals(expectedTooltip));
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
