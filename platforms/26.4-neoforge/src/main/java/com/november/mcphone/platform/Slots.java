package com.november.mcphone.platform;

import java.util.function.Predicate;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * 原版 {@link Slot} 上跨版本换过签名的方法与构造器 —— 全仓唯一碰它们的地方。
 * 26.4 起 {@link Slot} 构造器新增 {@link Slot.Section} 参数。
 */
public final class Slots {

    private Slots() {}

    public static void setByPlayer(Slot slot, ItemStack newStack, ItemStack oldStack) {
        slot.setByPlayer(newStack, oldStack);
    }

    public static Slot container(Container container, int slotIndex, int x, int y) {
        return new Slot(container, slotIndex, x, y, Slot.Section.CONTAINER);
    }

    public static Slot singleFiltered(Container container, int slotIndex, int x, int y,
                                      Predicate<ItemStack> mayPlace) {
        return new Slot(container, slotIndex, x, y, Slot.Section.INPUT) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return mayPlace.test(stack);
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        };
    }

    public static Slot inventory(Container playerInventory, int slotIndex, int x, int y) {
        return new Slot(playerInventory, slotIndex, x, y, Slot.Section.INVENTORY);
    }

    public static Slot hotbar(Container playerInventory, int slotIndex, int x, int y) {
        return new Slot(playerInventory, slotIndex, x, y, Slot.Section.HOTBAR);
    }
}