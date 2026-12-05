package org.brahypno.sophisticated_smeltery.client;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import net.p3pp3rf1y.sophisticatedcore.client.gui.StorageScreenBase;
import net.p3pp3rf1y.sophisticatedcore.client.gui.UpgradeSettingsTab;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.Button;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.ButtonDefinition;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.ButtonDefinitions;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.Label;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.ToggleButton;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.WidgetBase;
import net.p3pp3rf1y.sophisticatedcore.client.gui.utils.Dimension;
import net.p3pp3rf1y.sophisticatedcore.client.gui.utils.GuiHelper;
import net.p3pp3rf1y.sophisticatedcore.client.gui.utils.Position;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeContainer;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import slimeknights.mantle.client.screen.ElementScreen;
import slimeknights.tconstruct.smeltery.client.screen.HeatingStructureScreen;
import slimeknights.tconstruct.smeltery.client.screen.module.GuiFuelModule;
import slimeknights.tconstruct.smeltery.client.screen.module.GuiSmelteryTank;

public final class MeltingUpgradeTab extends UpgradeSettingsTab<MeltingUpgradeContainer> {
    private static final int TAB_WIDTH = 138;
    private static final int TITLE_X = 20;
    private static final int POSITION_BUTTON_X = TAB_WIDTH - Dimension.SQUARE_12.width() - 6;
    private static final int DISTRIBUTE_BUTTON_X = POSITION_BUTTON_X - Dimension.SQUARE_12.width() - 2;
    private static final int FUEL_X = 115;
    private static final int FIRE_Y = 25;
    private static final int FUEL_TANK_OFFSET = 16;
    private static final int FUEL_TANK_WIDTH = 16;
    private static final int FUEL_TANK_HEIGHT = 88;
    private static final ElementScreen FIRE = GuiFuelModule.makeFire(HeatingStructureScreen.BACKGROUND);
    private static final ElementScreen UNLIT_FIRE = FIRE.move(153, 15, FIRE.w, FIRE.h);
    private final Label furnaceTitle;
    private GuiSmelteryTank tankGui;
    private GuiFuelModule fuelGui;
    private Object displayedTank;
    private UUID armedAbsorption;
    private long absorptionDeadline;

    public MeltingUpgradeTab(MeltingUpgradeContainer container, Position position, StorageScreenBase<?> screen) {
        super(container, position, screen, container.getUpgradeWrapper().isOperational() ? Component.empty() : container.getUpgradeStack().getHoverName(),
                container.getUpgradeStack().getHoverName());
        if (!container.getUpgradeWrapper().isOperational()) {
            furnaceTitle = null;
            openTabDimension = new Dimension(TAB_WIDTH, 200);
            return;
        }
        Component title = container.getUpgradeWrapper().getFurnace().controller().getDisplayName();
        furnaceTitle = addHideableChildWithoutSizing(new Label(new Position(x + TITLE_X, y + 8), title, () -> DISTRIBUTE_BUTTON_X - TITLE_X - 3));
        addHideableChild(new SlotPositionButton(new Position(x + POSITION_BUTTON_X, y + 6), container));
        addHideableChild(new DistributeButton(new Position(x + DISTRIBUTE_BUTTON_X, y + 6), container));
        addHideableChild(new NativeTank(new Position(x + 5, y + 24)));
        addHideableChild(new NativeFuel(new Position(x + FUEL_X, y + FIRE_Y)));
        addHideableChild(new BucketTransferModeButton(new Position(x + 65 + BucketTransferModeButton.MODE_BUTTON_OFFSET, y + 138),
                () -> container.getUpgradeWrapper().getTransferDirection(), () -> container.action("bucketMode")));
        if (container.getUpgradeWrapper().hasTransmuteControls()) {
            addHideableChild(new TransmuteControlButton(new Position(x + 74, y + 174), container, false));
            addHideableChild(new TransmuteControlButton(new Position(x + 99, y + 174), container, true));
        }
        for (int index = 0; index < Math.min(2, container.getUpgradeWrapper().getBackpackTanks().size()); index++) {
            int tank = index;
            addHideableChild(new TextButton(new Position(x + 5 + index * 56, y + 201),
                    () -> text("tank_button", tank + 1), button -> container.transfer(tank, button == 0),
                    () -> List.of(text("backpack_tank", tank + 1), text("transfer_hint"))));
        }
        var wrapper = container.getUpgradeWrapper();
        if (wrapper.supportsMigration()) {
            addHideableChild(new MigrationButton(new Position(x + 65, y + 157), MigrationAction.MERGE));
            addHideableChild(new MigrationButton(new Position(x + 88, y + 157), MigrationAction.ABSORB));
        }
        openTabDimension = new Dimension(TAB_WIDTH, wrapper.getBackpackTanks().isEmpty() ? 200 : 224);
    }

    @Override protected void onTabOpen() {
        super.onTabOpen();
        if (furnaceTitle != null) {
            // The base tab gives its empty title label the full header hitbox.
            children.removeIf(child -> child instanceof Label && child != furnaceTitle);
        }
    }

    static Component text(String key, Object... args) { return Component.translatable("gui.sophisticated_smeltery." + key, args); }

    private enum MigrationAction {
        MERGE("togglePackedFurnace"),
        ABSORB("absorbPackedFurnace");

        private final String message;

        MigrationAction(String message) {
            this.message = message;
        }
    }

    private final class MigrationButton extends WidgetBase {
        private final MigrationAction action;

        private MigrationButton(Position position, MigrationAction action) {
            super(position, new Dimension(18, 17));
            this.action = action;
        }

        private boolean canAct() {
            return getContainer().getUpgradeWrapper().canMergePacked();
        }

        private boolean awaitingConfirmation() {
            return armedAbsorption != null && armedAbsorption.equals(getContainer().getUpgradeWrapper().packedId())
                    && Util.getMillis() <= absorptionDeadline;
        }

        @Override protected void renderBg(GuiGraphics graphics, Minecraft minecraft, int mouseX, int mouseY) {
            int color = canAct() && isHovered ? 0xff858585 : 0xff5c5c5c;
            graphics.fill(x, y, x + getWidth(), y + getHeight(), color);
        }

        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean enabled = canAct();
            if (action == MigrationAction.MERGE) {
                boolean merged = enabled && getContainer().getUpgradeWrapper().packedSummary().getBoolean("merged");
                // The casting icon already has gray and green variants. Tint the gray sprite for yellow.
                if (merged) graphics.setColor(1.0f, 0.87f, 0.24f, 1.0f);
                CastingUpgradeTab.renderAutomaticIcon(graphics, x + 1, y, enabled && !merged);
            } else {
                // Use the green shift-click target arrow and the matching red arrow in the Core atlas.
                boolean confirming = enabled && awaitingConfirmation();
                if (!enabled) graphics.setColor(1.0f, 0.65f, 1.0f, 0.5f);
                graphics.blit(GuiHelper.ICONS, x + 1, y, confirming ? 128 : 48, confirming ? 16 : 48, 16, 16);
            }
            graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
        }

        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0 || !isMouseOver(mouseX, mouseY) || !canAct()) return false;
            if (action == MigrationAction.ABSORB && !awaitingConfirmation()) {
                armedAbsorption = getContainer().getUpgradeWrapper().packedId();
                absorptionDeadline = Util.getMillis() + 2_000;
                return true;
            }
            armedAbsorption = null;
            getContainer().action(action.message);
            return true;
        }

        @Override public void renderTooltip(Screen screen, GuiGraphics graphics, int mouseX, int mouseY) {
            if (!isMouseOver(mouseX, mouseY)) return;
            var container = getContainer();
            var wrapper = container.getUpgradeWrapper();
            var summary = wrapper.packedSummary();
            boolean merged = summary.getBoolean("merged");
            var details = new java.util.ArrayList<Component>();
            details.add(text(switch (action) {
                case MERGE -> merged ? "migration.unmerge" : "migration.merge";
                case ABSORB -> "migration.absorb";
            }));
            if (wrapper.packedId() == null) {
                details.add(text("migration.liquid_hint"));
            } else {
                var packed = ControllerBinding.getControllerName(wrapper.packedController());
                var bound = ControllerBinding.getControllerName(ControllerBinding.getController(container.getUpgradeStack()));
                if (!wrapper.canMergePacked()) {
                    details.add(text("migration.mismatch", packed, bound));
                }
                int[] size = summary.getIntArray("size");
                if (size.length == 3) details.add(text("migration.details", packed, size[0], size[1], size[2], summary.getInt("count")));
                appendPackedContents(summary, details);
                if (wrapper.canMergePacked()) {
                    if (action == MigrationAction.ABSORB) {
                        if (summary.contains("materials")) details.add(text("migration.capacity_after_merge", wrapper.capacityAfterPackedAbsorption()));
                        details.add(awaitingConfirmation() ? text("migration.absorb_confirm") : text("migration.absorb_hint", packed));
                    } else {
                        if (merged) details.add(text("migration.contribution", wrapper.packedCapacityContribution()));
                        else if (summary.contains("materials")) details.add(text("migration.capacity_after_merge", wrapper.capacityAfterPackedMerge()));
                        details.add(merged ? text("migration.detach_hint") : text("migration.merge_hint", packed, bound));
                    }
                }
                if (!merged) details.add(text("migration.overflow_hint"));
            }
            graphics.renderComponentTooltip(font, details, mouseX, mouseY);
        }
    }

    private static void appendPackedContents(CompoundTag summary, List<Component> details) {
        var items = summary.getList("previewItems", Tag.TAG_COMPOUND);
        var fluids = summary.getList("previewFluids", Tag.TAG_COMPOUND);
        if (!items.isEmpty()) {
            details.add(text("migration.preview_items"));
            for (int index = 0; index < items.size(); index++) {
                CompoundTag entry = items.getCompound(index);
                var item = BuiltInRegistries.ITEM.get(ResourceLocation.tryParse(entry.getString("id")));
                details.add(text("migration.item_amount", new ItemStack(item).getHoverName(), entry.getLong("amount")));
            }
        }
        if (!fluids.isEmpty()) {
            details.add(text("migration.preview_fluids"));
            for (int index = 0; index < fluids.size(); index++) {
                CompoundTag entry = fluids.getCompound(index);
                var fluid = BuiltInRegistries.FLUID.get(ResourceLocation.tryParse(entry.getString("id")));
                details.add(text("migration.fluid_amount", new FluidStack(fluid, 1).getDisplayName(), entry.getLong("amount")));
            }
        }
        if (summary.getInt("moreTypes") > 0) details.add(text("migration.preview_more", summary.getInt("moreTypes")));
    }

    private static final class DistributeButton extends Button {
        private DistributeButton(Position position, MeltingUpgradeContainer container) {
            super(position, new ButtonDefinition(Dimension.SQUARE_12, GuiHelper.SMALL_BUTTON_BACKGROUND,
                    GuiHelper.SMALL_BUTTON_HOVERED_BACKGROUND, null, text("distribute_melting_inputs")),
                    button -> container.action("distributeMeltingInputs"));
        }

        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return button == 0 && super.mouseClicked(mouseX, mouseY, button);
        }

        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            for (int column = 0; column < 3; column++) {
                int left = x + 2 + 3 * column;
                graphics.fill(left, y + 4, left + 2, y + 8, 0xff404040);
                graphics.fill(left, y + 4, left + 2, y + 7, 0xffeeeeee);
            }
        }
    }

    private static final class SlotPositionButton extends ToggleButton<Boolean> {
        private SlotPositionButton(Position position, MeltingUpgradeContainer container) {
            super(position, ButtonDefinitions.createSmallToggleButtonDefinition(ButtonDefinitions.getBooleanStateData(
                            new StateData(null, text("melting_slots_end")), new StateData(null, text("melting_slots_start")))),
                    button -> container.action("meltingSlotPosition"), () -> container.getUpgradeWrapper().areMeltingSlotsAtEnd());
        }

        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return button == 0 && super.mouseClicked(mouseX, mouseY, button);
        }

        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            graphics.drawCenteredString(font, getState.get() ? "↓" : "↑", x + 6, y + 2, 0xffffffff);
        }
    }

    private void updateNativeModules() {
        var wrapper = getContainer().getUpgradeWrapper();
        if (displayedTank == wrapper.getTank()) return;
        displayedTank = wrapper.getTank();
        tankGui = new GuiSmelteryTank(screen, wrapper.getTank(), x - screen.getGuiLeft() + 5,
                y - screen.getGuiTop() + 24, 106, 106,
                BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(wrapper.getFurnace().controller().getType()));
        int fuelX = x - screen.getGuiLeft() + FUEL_X;
        int fireY = y - screen.getGuiTop() + FIRE_Y;
        fuelGui = new GuiFuelModule(screen, wrapper.getFurnace().fuel(), fuelX, fireY + FUEL_TANK_OFFSET,
                FUEL_TANK_WIDTH, FUEL_TANK_HEIGHT, fuelX + 1, fireY, false, HeatingStructureScreen.BACKGROUND);
    }

    @Override protected void moveSlotsToTab() {
        var slots = getContainer().getSlots();
        for (int index = 0; index < 9; index++) {
            slots.get(index).x = x - screen.getGuiLeft() + 5 + index % 3 * 18;
            slots.get(index).y = y - screen.getGuiTop() + 139 + index / 3 * 18;
        }
        slots.get(9).x = x - screen.getGuiLeft() + 65;
        slots.get(9).y = y - screen.getGuiTop() + 139;
        slots.get(10).x = x - screen.getGuiLeft() + 65 + BucketTransferModeButton.OUTPUT_SLOT_OFFSET;
        slots.get(10).y = y - screen.getGuiTop() + 139;
    }

    @Override protected void renderBg(GuiGraphics graphics, Minecraft minecraft, int mouseX, int mouseY) {
        if (getWidth() <= 125) {
            super.renderBg(graphics, minecraft, mouseX, mouseY);
        } else {
            // Skip the texture's entire left corner, keeping the attachment edge continuous.
            int half = getHeight() / 2;
            GuiHelper.renderTiledControlBackground(graphics, x, y, getWidth(), getHeight(),
                    134, 0, 122, 256, 0, 6, half, getHeight() - half);
            graphics.blit(GuiHelper.GUI_CONTROLS, x - 3, y, 128, 256 - getHeight(), 3, getHeight());
        }
        if (!getContainer().isOpen()) return;
        GuiHelper.renderSlotsBackground(graphics, x + 4, y + 138, 3, 3);
        BucketTransferModeButton.renderContainerRow(graphics, x + 65, y + 139,
                getContainer().getUpgradeWrapper().getContainers().getStackInSlot(0).isEmpty());
    }

    private final class NativeTank extends WidgetBase {
        private NativeTank(Position position) { super(position, new Dimension(106, 106)); }
        @Override protected void renderBg(GuiGraphics graphics, Minecraft minecraft, int mouseX, int mouseY) {
            updateNativeModules();
            graphics.fill(x - 1, y - 1, x + 107, y + 107, 0xff737373);
            graphics.fill(x, y, x + 106, y + 106, 0xff252525);
            graphics.flush();
            tankGui.renderFluids(graphics.pose());
        }
        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            graphics.pose().pushPose();
            graphics.pose().translate(screen.getGuiLeft(), screen.getGuiTop(), 0);
            tankGui.renderHighlight(graphics, mouseX, mouseY);
            graphics.pose().popPose();
        }
        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (!isMouseOver(mouseX, mouseY) || button > 1) return false;
            updateNativeModules();
            getContainer().fluidClick(tankGui.getFluidClicked((int)mouseX - screen.getGuiLeft(), (int)mouseY - screen.getGuiTop()), button == 1);
            return true;
        }
        @Override public void renderTooltip(Screen screen, GuiGraphics graphics, int mouseX, int mouseY) {
            updateNativeModules();
            tankGui.drawTooltip(graphics, mouseX, mouseY);
        }
    }

    private final class NativeFuel extends WidgetBase {
        private NativeFuel(Position position) {
            super(position, new Dimension(FUEL_TANK_WIDTH, FUEL_TANK_OFFSET + FUEL_TANK_HEIGHT));
        }

        private int currentTemperature() {
            var wrapper = getContainer().getUpgradeWrapper();
            var furnace = wrapper.getFurnace();
            return wrapper.isHeating() && furnace.dimensions().volume() > 0 ? furnace.heatingTemperature() : 0;
        }

        @Override protected void renderBg(GuiGraphics graphics, Minecraft minecraft, int mouseX, int mouseY) {
            updateNativeModules();
            int tankY = y + FUEL_TANK_OFFSET;
            graphics.fill(x - 1, tankY - 1, x + FUEL_TANK_WIDTH + 1, tankY + FUEL_TANK_HEIGHT + 1, 0xff737373);
            graphics.fill(x, tankY, x + FUEL_TANK_WIDTH, tankY + FUEL_TANK_HEIGHT, 0xff252525);
            graphics.flush();
            boolean hot = currentTemperature() > 0;
            if (hot) UNLIT_FIRE.draw(graphics, x + 1, y);
            fuelGui.draw(graphics);
            var fuel = getContainer().getUpgradeWrapper().getFurnace().fuel();
            if (!hot) {
                // Paused burn time remains in the fuel module while the furnace is off.
                UNLIT_FIRE.draw(graphics, x + 1, y);
            } else if (!fuel.hasFuel() || fuel.getFuelQuality() <= 0) {
                // Transmute heaters can supply heat without burning fuel.
                FIRE.draw(graphics, x + 1, y);
            }
        }
        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) { }
        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (mouseY < y + FUEL_TANK_OFFSET || !isMouseOver(mouseX, mouseY) || button > 1) return false;
            getContainer().fuelClick(button == 1);
            return true;
        }
        @Override public void renderTooltip(Screen screen, GuiGraphics graphics, int mouseX, int mouseY) {
            if (isMouseOver(mouseX, mouseY) && mouseY < y + FIRE.h && mouseX >= x + 1 && mouseX < x + 1 + FIRE.w) {
                var wrapper = getContainer().getUpgradeWrapper();
                Component tooltip = wrapper.isHeating() ? text("temperature", currentTemperature()) : text("heating_off");
                graphics.renderTooltip(font, tooltip, mouseX, mouseY);
                return;
            }
            updateNativeModules();
            fuelGui.addTooltip(graphics, mouseX, mouseY, getContainer().getUpgradeWrapper().getFurnace().fuel().hasSources());
        }
    }

    private static final class TextButton extends WidgetBase {
        private final Supplier<Component> label;
        private final IntConsumer action;
        private final Supplier<List<Component>> tooltip;
        private TextButton(Position position, Supplier<Component> label, IntConsumer action, Supplier<List<Component>> tooltip) {
            super(position, new Dimension(54, 17));
            this.label = label;
            this.action = action;
            this.tooltip = tooltip;
        }
        @Override protected void renderBg(GuiGraphics graphics, Minecraft minecraft, int mouseX, int mouseY) {
            graphics.fill(x, y, x + getWidth(), y + getHeight(), isHovered ? 0xff858585 : 0xff5c5c5c);
        }
        @Override protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            graphics.drawString(font, font.plainSubstrByWidth(label.get().getString(), getWidth() - 4), x + 2, y + 4, 0xffffffff, false);
        }
        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (!isMouseOver(mouseX, mouseY) || button > 1) return false;
            action.accept(button); return true;
        }
        @Override public void renderTooltip(Screen screen, GuiGraphics graphics, int mouseX, int mouseY) {
            if (isMouseOver(mouseX, mouseY)) graphics.renderTooltip(font, tooltip.get(), Optional.empty(), mouseX, mouseY);
        }
    }
}
