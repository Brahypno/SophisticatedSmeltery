package org.brahypno.sophisticated_smeltery.recipe;

import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;
import org.brahypno.sophisticated_smeltery.SophisticatedSmeltery;
import org.brahypno.sophisticated_smeltery.furnace.ControllerBinding;
import org.brahypno.sophisticated_smeltery.upgrade.MeltingUpgradeItem;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;

/** Unordered binding and rebinding, preserving the exact old controller stack. */
public final class ControllerBindingRecipe extends CustomRecipe {
    public ControllerBindingRecipe(ResourceLocation id, CraftingBookCategory category) { super(id, category); }

    private int[] ingredients(CraftingContainer grid) {
        int upgrade = -1, controller = -1;
        for (int slot = 0; slot < grid.getContainerSize(); slot++) {
            ItemStack stack = grid.getItem(slot);
            if (stack.isEmpty()) continue;
            if (stack.getItem() instanceof MeltingUpgradeItem && upgrade == -1 && ControllerBinding.cleanForBinding(stack)) upgrade = slot;
            else if (controller == -1 && ControllerBinding.supports(stack)) controller = slot;
            else return null;
        }
        return upgrade >= 0 && controller >= 0
                && !craftBinding(grid.getItem(upgrade), grid.getItem(controller)).isEmpty()
                ? new int[]{upgrade, controller} : null;
    }

    @Override public boolean matches(CraftingContainer grid, Level level) { return ingredients(grid) != null; }

    @Override public ItemStack assemble(CraftingContainer grid, RegistryAccess registries) {
        int[] slots = ingredients(grid);
        return slots == null ? ItemStack.EMPTY : craftBinding(grid.getItem(slots[0]), grid.getItem(slots[1]));
    }

    static ItemStack craftBinding(ItemStack input, ItemStack controller) {
        ItemStack upgrade = input;
        if (controller.is(TinkerSmeltery.foundryController.get().asItem())
                && (!input.hasTag() || !input.getTag().contains(ControllerBinding.CONTROLLER))) {
            // Use the existing advanced Smeltery item ID for the unbound plate on each host.
            if (SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.isPresent() && input.is(SophisticatedSmeltery.ADVANCED_SMELTERY_UPGRADE.get())) {
                upgrade = new ItemStack(SophisticatedSmeltery.ADVANCED_FOUNDRY_UPGRADE.get());
            } else if (SophisticatedSmeltery.STORAGE_ADVANCED_SMELTERY_UPGRADE.isPresent() && input.is(SophisticatedSmeltery.STORAGE_ADVANCED_SMELTERY_UPGRADE.get())) {
                upgrade = new ItemStack(SophisticatedSmeltery.STORAGE_ADVANCED_FOUNDRY_UPGRADE.get());
            }
            if (upgrade != input && input.hasTag()) upgrade.setTag(input.getTag().copy());
        }
        return ((MeltingUpgradeItem)upgrade.getItem()).acceptsController(controller)
                ? ControllerBinding.bind(upgrade, controller) : ItemStack.EMPTY;
    }

    @Override public NonNullList<ItemStack> getRemainingItems(CraftingContainer grid) {
        NonNullList<ItemStack> remaining = NonNullList.withSize(grid.getContainerSize(), ItemStack.EMPTY);
        int[] slots = ingredients(grid);
        if (slots != null) remaining.set(slots[0], ControllerBinding.getController(grid.getItem(slots[0])));
        return remaining;
    }

    @Override public boolean canCraftInDimensions(int width, int height) { return width * height >= 2; }
    @Override public RecipeSerializer<?> getSerializer() { return SophisticatedSmeltery.BIND_CONTROLLER.get(); }
}
