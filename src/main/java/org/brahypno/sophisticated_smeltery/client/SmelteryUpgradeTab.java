package org.brahypno.sophisticated_smeltery.client;

import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.p3pp3rf1y.sophisticatedbackpacks.client.gui.SBPButtonDefinitions;
import net.p3pp3rf1y.sophisticatedcore.client.gui.StorageScreenBase;
import net.p3pp3rf1y.sophisticatedcore.client.gui.UpgradeSettingsTab;
import net.p3pp3rf1y.sophisticatedcore.client.gui.controls.ToggleButton;
import net.p3pp3rf1y.sophisticatedcore.client.gui.utils.GuiHelper;
import net.p3pp3rf1y.sophisticatedcore.client.gui.utils.Position;
import net.p3pp3rf1y.sophisticatedcore.common.gui.UpgradeContainerBase;
import net.p3pp3rf1y.sophisticatedstorage.client.gui.StorageButtonDefinitions;

abstract class SmelteryUpgradeTab<C extends UpgradeContainerBase<?, ?>> extends UpgradeSettingsTab<C> {
    protected SmelteryUpgradeTab(C container, Position position, StorageScreenBase<?> screen, Component title, Component tooltip) {
        super(container, position, screen, title, tooltip);
    }

    protected ToggleButton<Boolean> createShiftClickTargetButton(Position position, Runnable toggleDestination, Supplier<Boolean> shiftIntoStorage) {
        var definition = screen.getMenu().getStorageWrapper().getStorageType().equals("backpack")
                ? SBPButtonDefinitions.SHIFT_CLICK_TARGET : StorageButtonDefinitions.SHIFT_CLICK_TARGET;
        return new ToggleButton<>(position, definition, button -> {
            if (button == 0) toggleDestination.run();
        }, shiftIntoStorage);
    }

    @Override protected void renderBg(GuiGraphics graphics, Minecraft minecraft, int mouseX, int mouseY) {
        if (getWidth() < 125) {
            super.renderBg(graphics, minecraft, mouseX, mouseY);
            return;
        }
        // Tile from beyond the texture's left corner so its highlight cannot leak into the panel.
        int half = getHeight() / 2;
        GuiHelper.renderTiledControlBackground(graphics, x, y, getWidth(), getHeight(),
                134, 0, 122, 256, 0, 6, half, getHeight() - half);
        graphics.blit(GuiHelper.GUI_CONTROLS, x - 3, y, 128, 256 - getHeight(), 3, getHeight());
    }
}
