package org.brahypno.sophisticated_smeltery;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fluids.capability.templates.FluidTank;
import net.minecraftforge.fml.common.Mod;
import net.p3pp3rf1y.sophisticatedbackpacks.api.CapabilityBackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.init.ModItems;
import net.p3pp3rf1y.sophisticatedcore.client.gui.StorageScreenBase;
import net.p3pp3rf1y.sophisticatedcore.common.gui.StorageContainerMenuBase;
import org.brahypno.sophisticated_smeltery.client.CastingUpgradeTab;
import org.brahypno.sophisticated_smeltery.upgrade.CastingUpgradeContainer;
import org.brahypno.sophisticated_smeltery.upgrade.CastingUpgradeWrapper;
import org.lwjgl.glfw.GLFW;
import slimeknights.tconstruct.fluids.TinkerFluids;
import slimeknights.tconstruct.library.recipe.FluidValues;

@Mod.EventBusSubscriber(modid = SophisticatedSmeltery.MODID, value = Dist.CLIENT)
public final class CastingStackClientTest {
    private enum Stage { TITLE, FIXTURE, BEFORE_SAVE, SAVE, RELOAD, OPEN, LOADED, RIGHT_TAKE,
        LEFT_TAKE, DEPOSIT, SWAP, QUICK_MOVE, WITHDRAW_FROM_STORAGE, WITHDRAW_LAST, SERVER_CHECK, DONE }
    private static final boolean ENABLED = Boolean.getBoolean("sophisticatedsmeltery.castingStackSmoke");
    private static Stage stage = Stage.TITLE;
    private static int ticks;
    private static String world;
    private static CompletableFuture<Void> serverCheck;

    private static void advance(Stage next) {
        stage = next;
        ticks = 0;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || stage == Stage.DONE || event.phase != TickEvent.Phase.END) return;
        check(++ticks < 2400, "Casting stack client test timed out at " + stage);
        var mc = Minecraft.getInstance();
        if (stage == Stage.TITLE && mc.screen != null && mc.screen.getClass().getSimpleName().equals("AccessibilityOnboardingScreen")) {
            mc.setScreen(new TitleScreen());
        }
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            mc.options.guiScale().set(2);
            GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1280, 900);
            world = "casting-stack-" + System.currentTimeMillis();
            advance(Stage.FIXTURE);
            mc.createWorldOpenFlows().createFreshLevel(world,
                    new LevelSettings("Casting stack test", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true,
                            new GameRules(), WorldDataConfiguration.DEFAULT),
                    new WorldOptions(42L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        } else if (stage == Stage.FIXTURE && mc.player != null && mc.screen == null && mc.getOverlay() == null) {
            var server = mc.getSingleplayerServer();
            var playerId = mc.player.getUUID();
            serverCheck = server.submit(() -> giveCastingBackpack(server.getPlayerList().getPlayer(playerId)));
            advance(Stage.BEFORE_SAVE);
        } else if (stage == Stage.BEFORE_SAVE && serverCheck.isDone()) {
            serverCheck.join();
        } else if (stage == Stage.SAVE) {
            mc.player.closeContainer();
            mc.level.disconnect();
            mc.clearLevel(new TitleScreen());
            advance(Stage.RELOAD);
        } else if (stage == Stage.RELOAD && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null && mc.getOverlay() == null) {
            mc.createWorldOpenFlows().loadLevel(new TitleScreen(), world);
            advance(Stage.OPEN);
        } else if (stage == Stage.OPEN && mc.player != null && mc.screen == null && mc.getOverlay() == null) {
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            advance(Stage.LOADED);
        }
    }

    private static void giveCastingBackpack(ServerPlayer player) {
        ItemStack backpack = new ItemStack(ModItems.NETHERITE_BACKPACK.get());
        var storage = backpack.getCapability(CapabilityBackpackWrapper.getCapabilityInstance()).orElseThrow(IllegalStateException::new);
        storage.getInventoryHandler();
        var upgrades = storage.getUpgradeHandler();
        var castingUpgrade = new ItemStack(SophisticatedSmeltery.ADVANCED_SCORCHED_CASTING_UPGRADE.get());
        var stackUpgrade = new ItemStack(ModItems.STACK_UPGRADE_TIER_2.get());
        check(upgrades.insertItem(1, castingUpgrade, false).isEmpty(), "Install casting in the test backpack");
        check(upgrades.insertItem(0, stackUpgrade, false).isEmpty(), "Install a 4x stack upgrade in the test backpack");
        var casting = ((CastingUpgradeWrapper)upgrades.getSlotWrappers().get(1)).casting();
        casting.inventory().setStackInSlot(0, new ItemStack(BuiltInRegistries.ITEM.get(new ResourceLocation("tconstruct", "ingot_cast"))));
        int amount = 256 * FluidValues.INGOT;
        var source = new FluidTank(amount);
        source.fill(new FluidStack(TinkerFluids.moltenIron.get(), amount), FluidAction.EXECUTE);
        for (int count = 0; count < 256; count++) {
            check(casting.pour(player.level(), source) == FluidValues.INGOT, "Pour for ingot " + (count + 1));
            int cooling = Math.max(1, casting.coolingTime());
            for (int tick = 0; tick < cooling; tick++) casting.tick(player.level());
        }
        check(ingots(casting.inventory().getStackInSlot(1)) == 256 && source.isEmpty(), "Cast 256 ingots and empty the source");
        player.getInventory().selected = 0;
        player.getInventory().setItem(0, backpack);
        player.inventoryMenu.broadcastChanges();
        backpack.getItem().use(player.level(), player, InteractionHand.MAIN_HAND);
    }

    @SubscribeEvent public static void render(ScreenEvent.Render.Post event) {
        if (!ENABLED || ticks < 8 || !(event.getScreen() instanceof StorageScreenBase<?> screen)
                || stage.ordinal() < Stage.BEFORE_SAVE.ordinal() || stage == Stage.DONE) return;
        var mc = Minecraft.getInstance();
        var menu = screen.getMenu();
        var casting = container(menu);
        if (!casting.isOpen() && (stage == Stage.BEFORE_SAVE || stage == Stage.LOADED)) {
            var tab = screen.getUpgradeSettingsControl().children().stream().filter(CastingUpgradeTab.class::isInstance)
                    .map(CastingUpgradeTab.class::cast).findFirst().orElseThrow();
            click(screen, tab.getX() + 8, tab.getY() + 12, 0);
            ticks = 0;
            return;
        }
        Slot output = casting.getSlots().get(1);
        int count = ingots(output.getItem());
        int carried = ingots(menu.getCarried());
        switch (stage) {
            case BEFORE_SAVE -> {
                check(count == 256, "Display a full 4x output after actual casting");
                capture(event, "casting-stack-before-save");
                advance(Stage.SAVE);
            }
            case LOADED -> {
                check(count == 256 && output.getMaxStackSize() == 256 && casting.getSlots().get(0).hasItem(),
                        "Reloaded world retains the stack count, multiplier and cast");
                capture(event, "casting-stack-after-reload");
                clickSlot(screen, output, 1);
                advance(Stage.RIGHT_TAKE);
            }
            case RIGHT_TAKE -> {
                check(count == 224 && carried == 32, "Right click takes half a normal stack");
                clickSlot(screen, output, 0);
                advance(Stage.LEFT_TAKE);
            }
            case LEFT_TAKE -> {
                check(count == 192 && carried == 64, "Left click fills the matching cursor only to its vanilla limit");
                Slot hotbarSlot = menu.slots.stream().filter(slot -> slot.container == mc.player.getInventory() && slot.getContainerSlot() == 2)
                        .findFirst().orElseThrow();
                clickSlot(screen, hotbarSlot, 0);
                advance(Stage.DEPOSIT);
            }
            case DEPOSIT -> {
                check(menu.getCarried().isEmpty() && ingots(mc.player.getInventory().getItem(2)) == 64, "Place the cursor stack in the player inventory");
                mc.gameMode.handleInventoryMouseClick(menu.containerId, output.index, 1, ClickType.SWAP, mc.player);
                advance(Stage.SWAP);
            }
            case SWAP -> {
                check(count == 128 && ingots(mc.player.getInventory().getItem(1)) == 64, "Number-key swap leaves the rest in casting");
                mc.gameMode.handleInventoryMouseClick(menu.containerId, output.index, 0, ClickType.QUICK_MOVE, mc.player);
                advance(Stage.QUICK_MOVE);
            }
            case QUICK_MOVE -> {
                check(output.getItem().isEmpty() && ingots(mc.player.getInventory()) == 128, "Shift click empties casting into backpack storage first");
                withdrawFromStorage(mc, menu, 128);
                advance(Stage.WITHDRAW_FROM_STORAGE);
            }
            case WITHDRAW_FROM_STORAGE -> {
                check(ingots(mc.player.getInventory()) == 192, "One normal stack transfers from backpack storage");
                withdrawFromStorage(mc, menu, 64);
                advance(Stage.WITHDRAW_LAST);
            }
            case WITHDRAW_LAST -> {
                check(ingots(mc.player.getInventory()) == 256, "The last normal stack transfers from backpack storage");
                var server = mc.getSingleplayerServer();
                var playerId = mc.player.getUUID();
                serverCheck = server.submit(() -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    var serverMenu = (StorageContainerMenuBase<?>)player.containerMenu;
                    check(ingots(player.getInventory()) == 256 && serverMenu.getCarried().isEmpty()
                                    && container(serverMenu).getSlots().get(1).getItem().isEmpty()
                                    && serverMenu.slots.subList(0, serverMenu.getNumberOfStorageInventorySlots()).stream()
                                            .noneMatch(slot -> ingots(slot.getItem()) > 0),
                            "Server and client agree on all withdrawn ingots and empty output");
                });
                advance(Stage.SERVER_CHECK);
            }
            case SERVER_CHECK -> {
                if (!serverCheck.isDone()) return;
                serverCheck.join();
                capture(event, "casting-stack-after-withdrawal");
                SophisticatedSmeltery.LOGGER.info("CASTING STACK UI PASSED: 256 cast ingots after disk reload, right/left clicks, hotbar swap and shift extraction");
                advance(Stage.DONE);
                mc.player.closeContainer();
                mc.stop();
            }
            default -> { }
        }
    }

    private static void withdrawFromStorage(Minecraft mc, StorageContainerMenuBase<?> menu, int expected) {
        Slot stored = menu.slots.subList(0, menu.getNumberOfStorageInventorySlots()).stream()
                .filter(slot -> ingots(slot.getItem()) == expected).findFirst().orElseThrow();
        mc.gameMode.handleInventoryMouseClick(menu.containerId, stored.index, 0, ClickType.QUICK_MOVE, mc.player);
    }

    private static CastingUpgradeContainer container(StorageContainerMenuBase<?> menu) {
        return menu.getUpgradeContainers().values().stream().filter(CastingUpgradeContainer.class::isInstance)
                .map(CastingUpgradeContainer.class::cast).findFirst().orElseThrow();
    }

    private static int ingots(ItemStack stack) { return stack.is(Items.IRON_INGOT) ? stack.getCount() : 0; }

    private static int ingots(Inventory inventory) {
        int total = 0;
        for (ItemStack stack : inventory.items) {
            int count = ingots(stack);
            check(count <= 64, "Player inventory slots retain the vanilla stack cap");
            total += count;
        }
        return total;
    }

    private static void clickSlot(StorageScreenBase<?> screen, Slot slot, int button) {
        click(screen, screen.getGuiLeft() + slot.x + 8, screen.getGuiTop() + slot.y + 8, button);
    }

    private static void click(StorageScreenBase<?> screen, int x, int y, int button) {
        check(screen.mouseClicked(x, y, button), "Screen dispatches the actual click");
        screen.mouseReleased(x, y, button);
    }

    private static void capture(ScreenEvent.Render.Post event, String imageName) {
        event.getGuiGraphics().flush();
        try (var image = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
            image.writeToFile(Path.of("..", imageName + ".png"));
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
