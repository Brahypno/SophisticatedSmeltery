package org.brahypno.sophisticated_smeltery;

import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.p3pp3rf1y.sophisticatedcore.client.gui.StorageScreenBase;
import net.p3pp3rf1y.sophisticatedcore.client.gui.UpgradeSettingsTab;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.Button;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.ToggleButton;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.ItemButton;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.WidgetBase;
import org.brahypno.sophisticated_smeltery.client.MeltingHeatingSwitch;
import org.brahypno.sophisticated_smeltery.client.MeltingUpgradeTab;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeContainer;
import org.lwjgl.glfw.GLFW;
import slimeknights.tconstruct.library.recipe.FluidValues;

/** Actual screen, scroll clipping, input dispatch, server packet and resize regression. Opt-in only. */
@Mod.EventBusSubscriber(modid = SophisticatedSmeltery.MODID, value = Dist.CLIENT)
public final class HeatingSwitchClientTest {
    private static int stage;
    private static int ticks;
    private static int frames;
    private static int size;
    private static int mobHealth;
    private static int stoppedMobHealth;
    private static int slotPositionClicks;
    private static boolean batchHeatingStarted;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("sophisticatedsmeltery.heatingSwitchSmoke") || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (stage >= 9) return;
        boolean positionSmoke = Boolean.getBoolean("sophisticatedsmeltery.meltingSlotPositionSmoke");
        boolean distributionSmoke = Boolean.getBoolean("sophisticatedsmeltery.meltingDistributionSmoke");
        boolean stackedSmoke = Boolean.getBoolean("sophisticatedsmeltery.stackedMeltingSmoke");
        boolean meltingSmoke = positionSmoke || distributionSmoke || stackedSmoke;
        if (++ticks > (meltingSmoke && stage >= 5 ? 1200 : 7200)) throw new IllegalStateException("Actual backpack UI test timed out at stage " + stage
                + ", melting slot position clicks=" + slotPositionClicks
                + ", screen=" + (mc.screen == null ? "null" : mc.screen.getClass().getName()));
        if (stage == 0 && mc.screen != null && mc.screen.getClass().getSimpleName().equals("AccessibilityOnboardingScreen")) {
            mc.setScreen(new TitleScreen());
        }
        if (stage == 0 && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            mc.options.guiScale().set(2);
            resize(mc, 1280, distributionSmoke || stackedSmoke ? 900 : 480);
            stage = 1;
            mc.createWorldOpenFlows().createFreshLevel("switch-test-" + System.currentTimeMillis(),
                    new LevelSettings("Switch UI test", GameType.CREATIVE, false, Difficulty.PEACEFUL,
                            true, new GameRules(), WorldDataConfiguration.DEFAULT), new WorldOptions(42L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        } else if (stage == 1 && mc.player != null && mc.getConnection() != null && mc.screen == null) {
            mc.getConnection().sendCommand(Boolean.getBoolean("sophisticatedsmeltery.foundryLayoutSmoke") ? "ssmeltery_test foundry" : "ssmeltery_test");
            stage = meltingSmoke ? 5 : 3;
            ticks = 0;
        }
    }

    @SubscribeEvent public static void render(ScreenEvent.Render.Post event) {
        if (!Boolean.getBoolean("sophisticatedsmeltery.heatingSwitchSmoke") || stage < 3 || stage >= 9
                || !(event.getScreen() instanceof StorageScreenBase<?> screen) || ++frames < 20) return;
        var mc = Minecraft.getInstance();
        var control = screen.children().stream().filter(MeltingHeatingSwitch.class::isInstance)
                .map(MeltingHeatingSwitch.class::cast).findFirst().orElseThrow();
        var container = screen.getMenu().getUpgradeContainers().values().stream().filter(MeltingUpgradeContainer.class::isInstance)
                .map(MeltingUpgradeContainer.class::cast).findFirst().orElseThrow();
        var tabs = screen.getUpgradeSettingsControl().children().stream().filter(UpgradeSettingsTab.class::isInstance)
                .map(child -> (UpgradeSettingsTab<?>)child).toList();
        boolean scrolling = screen.children().stream().anyMatch(child -> child.getClass().getSimpleName().equals("InventoryScrollPanel"));
        if (Boolean.getBoolean("sophisticatedsmeltery.missingControllerSmoke")) {
            var wrapper = container.getUpgradeWrapper();
            check(!wrapper.isOperational() && !wrapper.isHeating() && wrapper.getMeltingSlotCount() == 0
                    && wrapper.getTank().getContained() == 0, "Missing controller stays empty and inactive in the actual screen");
            if (stage == 3) {
                var melting = tabs.stream().filter(MeltingUpgradeTab.class::isInstance).findFirst().orElseThrow();
                click(screen, melting.getX() + 8, melting.getY() + 12);
                stage = 4;
            } else if (stage == 4 && container.isOpen()) {
                capture(event, "missing-controller-empty");
                SophisticatedSmeltery.LOGGER.info("MISSING CONTROLLER UI PASSED: actual backpack opens, blank tab expands, no furnace or heat, removable preserved upgrade");
                stage = 9;
                mc.player.closeContainer();
                mc.stop();
            }
            return;
        }
        if (stage == 3) {
            if (!Boolean.getBoolean("sophisticatedsmeltery.meltingInteractionSmoke")) CastingRecipeJeiProbe.verifyUniqueTierRecipes();
            check(scrolling == (size == 0), "Exercise both actual scrolling and non-scrolling backpack screens");
            check(control.getX() == screen.getGuiLeft() - 22 && control.getY() == screen.getGuiTop() + 8,
                    "Heating switch must use the native upgrade switch position");
            check(!container.getUpgradeWrapper().isHeating(), "Fixture must start with heating off");
            if (Boolean.getBoolean("sophisticatedsmeltery.mobMeltingSmoke")) {
                MobMeltingReloadClientTest.assertDisplayed(screen, capturedMob(container));
                mobHealth = capturedMob(container).currentHealth();
                check(mobHealth > 0 && (size == 0 || mobHealth == stoppedMobHealth), "Heating off preserves captured health");
            }
            for (var tab : tabs) assertIconAnchor(tab);
            capture(event, "switch-" + size + "-closed");
            click(screen, control.getX() + 3, control.getY() + 6);
            stage = 4;
        } else if (stage == 4 && container.getUpgradeWrapper().isHeating()) {
            if (Boolean.getBoolean("sophisticatedsmeltery.mobMeltingSmoke")) {
                var mob = capturedMob(container);
                if (mob.currentHealth() >= mobHealth) return;
                check(mob.currentHealth() == (int)Math.ceil(mob.entityNbt().getFloat("Health")),
                        "The actual screen receives both display health and precise release NBT");
                stoppedMobHealth = mob.currentHealth();
                capture(event, "mob-melting-" + size);
                SophisticatedSmeltery.LOGGER.info("ACTUAL MOB MELTING UI PASSED: health {} -> {}, shared heating switch, size={}",
                        mobHealth, stoppedMobHealth, size);
            }
            capture(event, "switch-" + size + "-on");
            click(screen, control.getX() + 3, control.getY() + 6);
            stage = 5;
        } else if (stage == 5 && !container.getUpgradeWrapper().isHeating()) {
            var melting = tabs.stream().filter(MeltingUpgradeTab.class::isInstance).findFirst().orElseThrow();
            click(screen, melting.getX() + 8, melting.getY() + 12);
            stage = 6;
        } else if (stage == 6 && container.isOpen()) {
            var melting = tabs.stream().filter(MeltingUpgradeTab.class::isInstance).findFirst().orElseThrow();
            if (Boolean.getBoolean("sophisticatedsmeltery.stackedMeltingSmoke")) {
                verifyStackedMelting(event, screen, melting, container, control);
                return;
            }
            if (Boolean.getBoolean("sophisticatedsmeltery.meltingDistributionSmoke")) {
                verifyDistribution(event, screen, melting, container);
                return;
            }
            if (Boolean.getBoolean("sophisticatedsmeltery.meltingSlotPositionSmoke")) {
                if (!verifySlotPosition(event, screen, melting, container)) return;
                if (size++ == 0) {
                    click(screen, melting.getX() + 8, melting.getY() + 12);
                    resize(mc, 1280, 900);
                    stage = 5;
                    frames = 0;
                } else {
                    SophisticatedSmeltery.LOGGER.info("MELTING SLOT POSITION UI PASSED: {}, scroll/no-scroll and start/end synchronization",
                            container.getUpgradeWrapper().getFurnace().controller().getDisplayName().getString());
                    stage = 9;
                    mc.player.closeContainer();
                    mc.stop();
                }
                return;
            }
            assertIconAnchor(melting);
            TabFrameClientProbe.verifyContinuousHeader(event, melting);
            MeltingInteractionClientTest.verifyContainerRow(screen, (MeltingUpgradeTab)melting, container);
            capture(event, "switch-" + size + "-melting-open");
            // The open panel covers the following tab. Close it before clicking the magnet.
            click(screen, melting.getX() + 8, melting.getY() + 12);
            stage = 7;
        } else if (stage == 7 && !container.isOpen()) {
            var magnet = tabs.stream().filter(tab -> !(tab instanceof MeltingUpgradeTab)).findFirst().orElseThrow();
            click(screen, magnet.getX() + 8, magnet.getY() + 12);
            stage = 8;
        } else if (stage == 8 && tabs.stream().anyMatch(tab -> !(tab instanceof MeltingUpgradeTab) && tab.getWidth() > 21)) {
            for (var tab : tabs) assertIconAnchor(tab);
            if (Boolean.getBoolean("sophisticatedsmeltery.castingUpgradeSmoke")) {
                var magnet = tabs.stream().filter(tab -> !(tab instanceof MeltingUpgradeTab) && tab.getWidth() > 21).findFirst().orElseThrow();
                TabFrameClientProbe.record(event, magnet);
            }
            capture(event, "switch-" + size + "-magnet-open");
            if (size++ == 0) {
                // Close the native magnet tab before resizing and reinitializing the screen.
                var magnet = tabs.stream().filter(tab -> !(tab instanceof MeltingUpgradeTab)).findFirst().orElseThrow();
                click(screen, magnet.getX() + 8, magnet.getY() + 12);
                resize(mc, 1280, 900);
                stage = 3;
            } else {
                SophisticatedSmeltery.LOGGER.info("ACTUAL BACKPACK UI PASSED: scroll/no-scroll, off/on/off server synchronization, native icon anchors and open-tab captures");
                if (Boolean.getBoolean("sophisticatedsmeltery.castingUpgradeSmoke")) CastingUpgradeClientTest.start();
                else if (Boolean.getBoolean("sophisticatedsmeltery.meltingInteractionSmoke")) MeltingInteractionClientTest.start();
                else if (Boolean.getBoolean("sophisticatedsmeltery.mobMeltingReloadSmoke")) MobMeltingReloadClientTest.start(stoppedMobHealth);
                else if (Boolean.getBoolean("sophisticatedsmeltery.transmuteControlsSmoke")) TransmuteControlsClientTest.start();
                else { mc.player.closeContainer(); mc.stop(); }
                stage = 9;
            }
        } else return;
        frames = 0;
    }

    private static void verifyStackedMelting(ScreenEvent.Render.Post event, StorageScreenBase<?> screen,
                                             UpgradeSettingsTab<?> melting, MeltingUpgradeContainer container, MeltingHeatingSwitch control) {
        var wrapper = container.getUpgradeWrapper();
        int left = wrapper.getStorage().getInventoryHandler().getStackInSlot(0).getCount();
        int output = wrapper.getTank().getContained();
        if (!batchHeatingStarted) {
            check(left == 16 && output == 0 && !wrapper.isHeating(), "Start both runs with 16 ingots and an empty tank");
            click(screen, control.getX() + 3, control.getY() + 6);
            batchHeatingStarted = true;
            return;
        }
        if (left == 16 || output == 0) return;
        int melted = size == 0 ? 1 : 16;
        check(left == 16 - melted && output == melted * FluidValues.INGOT,
                "The very first completed cycle syncs the configured input count and matching fluid volume");
        melting.children().stream().filter(WidgetBase.class::isInstance).map(WidgetBase.class::cast)
                .filter(child -> child.getWidth() == 106 && child.getHeight() == 106)
                .findFirst().orElseThrow().renderTooltip(screen, event.getGuiGraphics(), melting.getX() + 110, melting.getY() + 129);
        capture(event, size == 0 ? "stacked-melting-off" : "stacked-melting-on");
        var mc = Minecraft.getInstance();
        if (size++ == 0) {
            mc.player.closeContainer();
            mc.getConnection().sendCommand("ssmeltery_test stacked_melting");
            batchHeatingStarted = false;
            stage = 5;
            frames = 0;
        } else {
            SophisticatedSmeltery.LOGGER.info("STACKED MELTING UI PASSED: first cycle melted 1 ingot by default and 16 with the config enabled");
            stage = 9;
            mc.stop();
        }
    }

    private static void verifyDistribution(ScreenEvent.Render.Post event, StorageScreenBase<?> screen,
                                           UpgradeSettingsTab<?> melting, MeltingUpgradeContainer container) {
        var wrapper = container.getUpgradeWrapper();
        var inventory = wrapper.getStorage().getInventoryHandler();
        var position = melting.children().stream().filter(ToggleButton.class::isInstance)
                .map(ToggleButton.class::cast).findFirst().orElseThrow();
        var distribute = melting.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.getX() + button.getWidth() + 2 == position.getX()
                        && button.getY() == position.getY()).findFirst().orElseThrow();
        int count = wrapper.getMeltingSlotCount();
        check(count > 1 && count < 64 && inventory.getStackInSlot(inventory.getSlots() - 1).is(Items.GOLD_INGOT),
                "Use a multi-slot melting range with a stack outside it");
        if (slotPositionClicks == 0) {
            check(inventory.getStackInSlot(0).getCount() == 64, "Start with 64 items in one slot");
            distribute.renderTooltip(screen, event.getGuiGraphics(), distribute.getX() + 6, distribute.getY() + 6);
            capture(event, "melting-distribution-before");
            click(screen, distribute.getX() + 6, distribute.getY() + 6);
            slotPositionClicks++;
            frames = 0;
        } else if (inventory.getStackInSlot(0).getCount() < 64) {
            for (int slot = 0; slot < count; slot++) {
                var stack = inventory.getStackInSlot(slot);
                int expected = 64 / count + (slot < 64 % count ? 1 : 0);
                check(stack.is(Items.RAW_IRON) && stack.getCount() == expected, "The server syncs the balanced counts");
            }
            check(inventory.getStackInSlot(inventory.getSlots() - 1).getCount() == 7, "Outside stack stays intact");
            capture(event, "melting-distribution-after");
            SophisticatedSmeltery.LOGGER.info("MELTING DISTRIBUTION UI PASSED: 64 raw iron, one click, {} balanced slots", count);
            stage = 9;
            Minecraft.getInstance().stop();
        }
    }

    private static boolean verifySlotPosition(ScreenEvent.Render.Post event, StorageScreenBase<?> screen,
                                              UpgradeSettingsTab<?> melting, MeltingUpgradeContainer container) {
        var wrapper = container.getUpgradeWrapper();
        if (wrapper.areMeltingSlotsAtEnd() != (slotPositionClicks == 1)) return false;
        if (slotPositionClicks == 2) {
            slotPositionClicks = 0;
            return true;
        }
        if (slotPositionClicks == 1) {
            check(wrapper.isMeltingSlot(screen.getMenu().getNumberOfStorageInventorySlots() - 1),
                    "The client receives the melting range ending at the last storage slot");
        }
        MeltingInteractionClientTest.verifyContainerRow(screen, (MeltingUpgradeTab)melting, container);
        String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(wrapper.getFurnace().controller().getType()).getPath();
        capture(event, "melting-slots-" + name + "-" + size + (slotPositionClicks == 0 ? "-start" : "-end"));
        var button = melting.children().stream().filter(ToggleButton.class::isInstance)
                .map(ToggleButton.class::cast).findFirst().orElseThrow();
        check(button.getX() + button.getWidth() == melting.getX() + melting.getWidth() - 6
                        && button.getY() == melting.getY() + 6,
                "Place the melting slot position button in the upper-right corner");
        click(screen, button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2);
        slotPositionClicks++;
        frames = 0;
        return false;
    }

    private static void assertIconAnchor(UpgradeSettingsTab<?> tab) {
        var icon = tab.children().stream().filter(ItemButton.class::isInstance).map(ItemButton.class::cast).findFirst().orElseThrow();
        check(icon.getX() - tab.getX() == 1 && icon.getY() - tab.getY() == 4,
                "Closed and open icons must retain the native magnet anchor");
    }

    private static net.p3pp3rf1y.sophisticatedbackpacks.upgrades.mobcatcher.CapturedMob capturedMob(MeltingUpgradeContainer container) {
        var mobs = net.p3pp3rf1y.sophisticatedbackpacks.upgrades.mobcatcher.MobCatcherStorage.getCapturedMobs(
                (net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.IBackpackWrapper)container.getUpgradeWrapper().getStorage());
        check(mobs.size() == 1, "Actual backpack screen must contain the captured mob");
        return mobs.get(0);
    }

    private static void resize(Minecraft mc, int width, int height) {
        long window = mc.getWindow().getWindow();
        GLFW.glfwRestoreWindow(window);
        GLFW.glfwShowWindow(window);
        GLFW.glfwSetWindowSize(window, width, height);
        GLFW.glfwFocusWindow(window);
    }

    private static void click(StorageScreenBase<?> screen, int x, int y) {
        check(screen.mouseClicked(x, y, 0), "Screen must dispatch the actual click");
        screen.mouseReleased(x, y, 0);
    }

    private static void capture(ScreenEvent.Render.Post event, String name) {
        event.getGuiGraphics().flush();
        var target = Minecraft.getInstance().getMainRenderTarget();
        check(target.width >= 1280 && target.height >= 480, "Screenshot must have a valid framebuffer");
        try (var image = Screenshot.takeScreenshot(target)) { image.writeToFile(Path.of("..", name + ".png")); }
        catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
