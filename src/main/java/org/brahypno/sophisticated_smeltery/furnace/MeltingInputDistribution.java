package org.brahypno.sophisticated_smeltery.furnace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.p3pp3rf1y.sophisticatedcore.api.IStorageWrapper;
import net.p3pp3rf1y.sophisticatedcore.inventory.IInventoryPartHandler;
import net.p3pp3rf1y.sophisticatedcore.inventory.InventoryHandler;
import net.p3pp3rf1y.sophisticatedcore.inventory.ItemStackKey;
import net.p3pp3rf1y.sophisticatedcore.settings.memory.MemorySettingsCategory;
import net.p3pp3rf1y.sophisticatedcore.settings.nosort.NoSortSettingsCategory;

public final class MeltingInputDistribution {
    private MeltingInputDistribution() { }

    public static void distribute(IStorageWrapper storage, Player player, int first, int count) {
        InventoryHandler inventory = storage.getInventoryHandler();
        var settings = storage.getSettingsHandler();
        var memory = settings.getTypeCategory(MemorySettingsCategory.class);
        var noSort = settings.getTypeCategory(NoSortSettingsCategory.class);
        Map<ItemStackKey, Group> groups = new LinkedHashMap<>();
        List<Integer> emptySlots = new ArrayList<>();
        for (int slot = first; slot < first + count; slot++) {
            if (!inventory.isSlotAccessible(slot) || memory.isSlotSelected(slot) || noSort.isSlotSelected(slot)
                    || inventory.getInventoryPartitioner().getPartBySlot(slot).getClass() != IInventoryPartHandler.Default.class) continue;
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.isEmpty()) {
                emptySlots.add(slot);
            } else if (inventory.isItemValid(slot, stack, player)) {
                int limit = inventory.getStackLimit(slot, stack);
                if (stack.getCount() > limit) continue;
                Group group = groups.computeIfAbsent(ItemStackKey.of(stack), ignored -> new Group(stack));
                group.total += stack.getCount();
                group.slots.add(new Target(slot, limit));
            }
        }

        // Keep each occupied slot with its original item group. Give empty slots
        // to the compatible group with the most items per assigned slot.
        for (int slot : emptySlots) {
            Group best = null;
            int limit = 0;
            for (Group group : groups.values()) {
                if (group.total <= group.slots.size() || !group.precedes(best)
                        || !inventory.isItemValid(slot, group.stack, player)) continue;
                int candidateLimit = inventory.getStackLimit(slot, group.stack);
                if (candidateLimit <= 0) continue;
                best = group;
                limit = candidateLimit;
            }
            if (best != null) best.slots.add(new Target(slot, limit));
        }

        Map<Integer, ItemStack> updates = new LinkedHashMap<>();
        for (Group group : groups.values()) group.balance(updates);
        updates.forEach((slot, stack) -> {
            if (!ItemStack.matches(inventory.getStackInSlot(slot), stack)) inventory.setStackInSlot(slot, stack);
        });
    }

    private static final class Group {
        private final ItemStack stack;
        private final List<Target> slots = new ArrayList<>();
        private long total;

        private Group(ItemStack stack) {
            this.stack = stack;
        }

        private boolean precedes(Group other) {
            if (other == null) return true;
            int compare = Double.compare((double)total / slots.size(), (double)other.total / other.slots.size());
            return compare > 0 || compare == 0 && slots.size() < other.slots.size();
        }

        private void balance(Map<Integer, ItemStack> updates) {
            // Find the largest common count that fits, including any smaller slots.
            int low = 0;
            int high = slots.stream().mapToInt(Target::limit).max().orElseThrow();
            while (low < high) {
                int middle = low + (int)(((long)high - low + 1) / 2);
                if (countAt(middle) <= total) low = middle;
                else high = middle - 1;
            }
            long remainder = total - countAt(low);
            slots.sort(Comparator.comparingInt(Target::slot));
            for (Target target : slots) {
                int count = Math.min(low, target.limit());
                if (remainder > 0 && count < target.limit()) {
                    count++;
                    remainder--;
                }
                updates.put(target.slot(), stack.copyWithCount(count));
            }
        }

        private long countAt(int count) {
            return slots.stream().mapToLong(target -> Math.min(count, target.limit())).sum();
        }
    }

    private record Target(int slot, int limit) { }
}
