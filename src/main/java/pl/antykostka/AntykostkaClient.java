package pl.antykostka;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Antykostka - przywraca TYLKO podstawowy pasek (hotbar, 9 slotow).
 * K - przywroc pasek, J - zapisz uklad paska.
 *
 * Dziala krok po kroku: jedna zamiana, chwila przerwy, ponowne sprawdzenie paska,
 * kolejna zamiana. Dzieki temu nic sie nie psuje, gdy serwer sie spozni albo odrzuci ruch.
 */
public class AntykostkaClient implements ClientModInitializer {

    private static final int MAX_STEPS = 12;

    private static KeyBinding restoreKey;
    private static KeyBinding saveKey;

    private static final ItemStack[] snapshot = new ItemStack[9];
    private static boolean hasSnapshot = false;

    private static boolean active = false;
    private static boolean openedByMod = false;
    private static int steps = 0;
    private static int cooldown = 0;
    private static int closeDelay = 0;

    @Override
    public void onInitializeClient() {
        restoreKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.restore", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.antykostka"));
        saveKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.save", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "category.antykostka"));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            hasSnapshot = false;
            active = false;
            openedByMod = false;
        });

        // Zapis po zamknieciu ekwipunku - wtedy uklad zmieniasz Ty, nie event.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof InventoryScreen) {
                ScreenEvents.remove(screen).register(s -> {
                    if (!active) saveSnapshot(client);
                });
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            PlayerEntity player = client.player;
            if (player == null) return;

            if (!hasSnapshot && player.age > 40) {
                saveSnapshot(client);
            }

            if (active) {
                tickRestore(client, player);
            } else if (closeDelay > 0) {
                closeDelay--;
                if (closeDelay == 0 && openedByMod) {
                    openedByMod = false;
                    if (client.currentScreen instanceof InventoryScreen) {
                        client.player.closeHandledScreen();
                    }
                }
            }

            while (saveKey.wasPressed()) {
                saveSnapshot(client);
                player.sendMessage(Text.literal("Uklad paska zapisany."), true);
            }
            while (restoreKey.wasPressed()) {
                startRestore(client, player);
            }
        });
    }

    private static void saveSnapshot(MinecraftClient client) {
        if (client.player == null) return;
        for (int i = 0; i < 9; i++) {
            snapshot[i] = client.player.getInventory().getStack(i).copy();
        }
        hasSnapshot = true;
    }

    private static boolean same(ItemStack a, ItemStack b) {
        return !a.isEmpty() && !b.isEmpty()
                && a.getItem() == b.getItem()
                && a.getName().getString().equals(b.getName().getString());
    }

    /** Zwraca nastepna zamiane {slot_zrodlowy, slot_docelowy} albo null, gdy nic do zrobienia. */
    private static int[] nextSwap(PlayerEntity player) {
        ItemStack[] cur = new ItemStack[9];
        boolean[] fixed = new boolean[9];
        for (int i = 0; i < 9; i++) {
            cur[i] = player.getInventory().getStack(i);
            fixed[i] = same(cur[i], snapshot[i]);
        }
        for (int i = 0; i < 9; i++) {
            if (fixed[i] || snapshot[i].isEmpty()) continue;
            for (int j = 0; j < 9; j++) {
                if (j == i || fixed[j]) continue;
                if (same(cur[j], snapshot[i])) return new int[]{j, i};
            }
        }
        return null;
    }

    private static void startRestore(MinecraftClient client, PlayerEntity player) {
        if (active || client.interactionManager == null) return;
        if (!hasSnapshot) {
            player.sendMessage(Text.literal("Brak zapisanego ukladu paska."), true);
            return;
        }
        if (client.currentScreen != null && !(client.currentScreen instanceof InventoryScreen)) return;

        if (nextSwap(player) == null) {
            player.sendMessage(Text.literal("Pasek juz jest w dobrej kolejnosci."), true);
            return;
        }

        if (client.currentScreen == null) {
            client.setScreen(new InventoryScreen(player));
            openedByMod = true;
        }
        active = true;
        steps = 0;
        cooldown = 3;
    }

    private static void tickRestore(MinecraftClient client, PlayerEntity player) {
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        int[] swap = (steps < MAX_STEPS) ? nextSwap(player) : null;
        if (swap == null || client.interactionManager == null) {
            active = false;
            closeDelay = 4;
            boolean ok = nextSwap(player) == null;
            player.sendMessage(Text.literal(ok ? "Pasek przywrocony!" : "Nie udalo sie w pelni przywrocic paska."), true);
            return;
        }
        // Slot hotbaru j = slot 36 + j w ekranie ekwipunku gracza;
        // SWAP z przyciskiem i zamienia go z hotbarem nr i.
        client.interactionManager.clickSlot(
                player.playerScreenHandler.syncId, 36 + swap[0], swap[1], SlotActionType.SWAP, player);
        steps++;
        cooldown = 3;
    }
}
