package com.hugosmp.debrisminer;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.potion.Potions;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;

public class AutoShopAndRepairHandler {

    // === CAU HINH SLOT TRONG /SHOP CUA HUGO SMP ===
    // Ban mo /shop tren Hugo SMP va dem o (bat dau tu 0 o goc tren ben trai) de chinh lai neu can
    private static final String SHOP_COMMAND = "shop";
    private static final int CATEGORY_POTION_SLOT = 11;   // O danh muc Thuoc
    private static final int ITEM_FIRE_RES_SLOT = 13;     // O mua Thuoc Khang Lua
    private static final int CATEGORY_MISC_SLOT = 15;     // O danh muc Vat pham / XP
    private static final int ITEM_XP_BOTTLE_SLOT = 22;    // O mua Binh Kinh Nghiem

    private static final int MIN_PICKAXE_DURABILITY = 150;
    private static final double TARGET_REPAIR_RATIO = 0.90;
    private static final int MIN_FIRE_RES_TICKS = 600; // Con duoi 30s thi uong/mua them

    public enum MaintenanceState {
        NONE,
        OPENING_SHOP_FIRE_RES,
        CLICKING_CAT_FIRE_RES,
        BUYING_FIRE_RES,
        DRINKING_FIRE_RES,
        OPENING_SHOP_XP,
        CLICKING_CAT_XP,
        BUYING_XP,
        REPAIRING_PICKAXE
    }

    private MaintenanceState state = MaintenanceState.NONE;
    private int actionDelayTicks = 0;

    public boolean handleMaintenance(MinecraftClient client) {
        if (client.player == null || client.interactionManager == null) return false;

        if (actionDelayTicks > 0) {
            actionDelayTicks--;
            return state != MaintenanceState.NONE;
        }

        if (state == MaintenanceState.NONE) {
            if (needsFireResistance(client)) {
                if (findFireResPotionSlot(client.player.getInventory()) != -1) {
                    state = MaintenanceState.DRINKING_FIRE_RES;
                } else {
                    client.player.networkHandler.sendChatCommand(SHOP_COMMAND);
                    state = MaintenanceState.OPENING_SHOP_FIRE_RES;
                    actionDelayTicks = 15;
                }
                return true;
            }

            if (needsPickaxeRepair(client)) {
                if (countXpBottles(client.player.getInventory()) >= 16) {
                    state = MaintenanceState.REPAIRING_PICKAXE;
                } else {
                    client.player.networkHandler.sendChatCommand(SHOP_COMMAND);
                    state = MaintenanceState.OPENING_SHOP_XP;
                    actionDelayTicks = 15;
                }
                return true;
            }

            return false;
        }

        switch (state) {
            case OPENING_SHOP_FIRE_RES -> {
                if (client.currentScreen instanceof GenericContainerScreen screen) {
                    clickSlot(client, screen, CATEGORY_POTION_SLOT, false);
                    state = MaintenanceState.CLICKING_CAT_FIRE_RES;
                    actionDelayTicks = 10;
                }
            }
            case CLICKING_CAT_FIRE_RES -> {
                if (client.currentScreen instanceof GenericContainerScreen screen) {
                    clickSlot(client, screen, ITEM_FIRE_RES_SLOT, false);
                    state = MaintenanceState.BUYING_FIRE_RES;
                    actionDelayTicks = 10;
                }
            }
            case BUYING_FIRE_RES -> {
                if (client.currentScreen instanceof GenericContainerScreen screen) {
                    clickSlot(client, screen, ITEM_FIRE_RES_SLOT, false);
                    client.player.closeHandledScreen();
                    state = MaintenanceState.DRINKING_FIRE_RES;
                    actionDelayTicks = 10;
                }
            }
            case DRINKING_FIRE_RES -> {
                if (!needsFireResistance(client)) {
                    client.options.useKey.setPressed(false);
                    state = MaintenanceState.NONE;
                    return false;
                }
                int potionSlot = findFireResPotionSlot(client.player.getInventory());
                if (potionSlot == -1) {
                    client.options.useKey.setPressed(false);
                    state = MaintenanceState.NONE;
                    return false;
                }
                equipToHotbarAndSelect(client, potionSlot, 7);
                if (client.player.getMainHandStack().isOf(Items.SPLASH_POTION)) {
                    client.player.setPitch(90.0f);
                    client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
                    actionDelayTicks = 10;
                } else {
                    client.options.useKey.setPressed(true);
                }
            }
            case OPENING_SHOP_XP -> {
                if (client.currentScreen instanceof GenericContainerScreen screen) {
                    clickSlot(client, screen, CATEGORY_MISC_SLOT, false);
                    state = MaintenanceState.CLICKING_CAT_XP;
                    actionDelayTicks = 10;
                }
            }
            case CLICKING_CAT_XP -> {
                if (client.currentScreen instanceof GenericContainerScreen screen) {
                    clickSlot(client, screen, ITEM_XP_BOTTLE_SLOT, true);
                    state = MaintenanceState.BUYING_XP;
                    actionDelayTicks = 10;
                }
            }
            case BUYING_XP -> {
                client.player.closeHandledScreen();
                state = MaintenanceState.REPAIRING_PICKAXE;
                actionDelayTicks = 10;
            }
            case REPAIRING_PICKAXE -> {
                ItemStack pickaxe = findPickaxe(client.player.getInventory());
                if (pickaxe.isEmpty() || isPickaxeRepairedEnough(pickaxe)) {
                    state = MaintenanceState.NONE;
                    return false;
                }

                int xpSlot = findXpBottleSlot(client.player.getInventory());
                if (xpSlot == -1) {
                    client.player.networkHandler.sendChatCommand(SHOP_COMMAND);
                    state = MaintenanceState.OPENING_SHOP_XP;
                    actionDelayTicks = 15;
                    return true;
                }

                int pickSlot = findPickaxeSlot(client.player.getInventory());
                equipToHotbarAndSelect(client, pickSlot, 0);
                moveItemToOffhand(client, xpSlot);

                client.player.setPitch(90.0f);
                client.interactionManager.interactItem(client.player, Hand.OFF_HAND);
                actionDelayTicks = 3;
            }
        }

        return true;
    }

    private boolean needsFireResistance(MinecraftClient client) {
        var effect = client.player.getStatusEffect(StatusEffects.FIRE_RESISTANCE);
        return effect == null || effect.getDuration() < MIN_FIRE_RES_TICKS;
    }

    private boolean needsPickaxeRepair(MinecraftClient client) {
        ItemStack pickaxe = findPickaxe(client.player.getInventory());
        if (pickaxe.isEmpty() || !pickaxe.isDamageable()) return false;
        int remaining = pickaxe.getMaxDamage() - pickaxe.getDamage();
        return remaining <= MIN_PICKAXE_DURABILITY;
    }

    private boolean isPickaxeRepairedEnough(ItemStack pickaxe) {
        int remaining = pickaxe.getMaxDamage() - pickaxe.getDamage();
        return (double) remaining / pickaxe.getMaxDamage() >= TARGET_REPAIR_RATIO;
    }

    private int findFireResPotionSlot(PlayerInventory inv) {
        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isOf(Items.POTION) || stack.isOf(Items.SPLASH_POTION)) {
                PotionContentsComponent contents = stack.get(DataComponentTypes.POTION_CONTENTS);
                if (contents != null && (contents.matches(Potions.FIRE_RESISTANCE) || contents.matches(Potions.LONG_FIRE_RESISTANCE))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private int findXpBottleSlot(PlayerInventory inv) {
        for (int i = 0; i < inv.size(); i++) {
            if (inv.getStack(i).isOf(Items.EXPERIENCE_BOTTLE)) return i;
        }
        return -1;
    }

    private int countXpBottles(PlayerInventory inv) {
        int total = 0;
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (s.isOf(Items.EXPERIENCE_BOTTLE)) total += s.getCount();
        }
        return total;
    }

    private ItemStack findPickaxe(PlayerInventory inv) {
        int slot = findPickaxeSlot(inv);
        return slot != -1 ? inv.getStack(slot) : ItemStack.EMPTY;
    }

    private int findPickaxeSlot(PlayerInventory inv) {
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (s.isOf(Items.NETHERITE_PICKAXE) || s.isOf(Items.DIAMOND_PICKAXE)) return i;
        }
        return -1;
    }

    private void clickSlot(MinecraftClient client, GenericContainerScreen screen, int slotId, boolean shiftClick) {
        SlotActionType action = shiftClick ? SlotActionType.QUICK_MOVE : SlotActionType.PICKUP;
        client.interactionManager.clickSlot(screen.getScreenHandler().syncId, slotId, 0, action, client.player);
    }

    private void equipToHotbarAndSelect(MinecraftClient client, int invSlot, int hotbarIndex) {
        if (invSlot < 0) return;
        if (invSlot < 9) {
            client.player.getInventory().selectedSlot = hotbarIndex;
            if (invSlot != hotbarIndex) {
                int syncId = client.player.playerScreenHandler.syncId;
                client.interactionManager.clickSlot(syncId, invSlot + 36, hotbarIndex, SlotActionType.SWAP, client.player);
            }
            return;
        }
        int syncId = client.player.playerScreenHandler.syncId;
        client.interactionManager.clickSlot(syncId, invSlot, hotbarIndex, SlotActionType.SWAP, client.player);
        client.player.getInventory().selectedSlot = hotbarIndex;
    }

    private void moveItemToOffhand(MinecraftClient client, int invSlot) {
        if (invSlot == 40) return;
        int screenSlot = (invSlot < 9) ? (invSlot + 36) : invSlot;
        int syncId = client.player.playerScreenHandler.syncId;
        client.interactionManager.clickSlot(syncId, screenSlot, 40, SlotActionType.SWAP, client.player);
    }
}
