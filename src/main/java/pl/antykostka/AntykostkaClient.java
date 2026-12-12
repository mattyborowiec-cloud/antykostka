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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Antykostka - po "pomieszaniu" paska jeden klawisz przywraca zapamietany uklad hotbara.
 *
 * Wersja serwerowa: mod na chwile otwiera ekwipunek (jak zwykly gracz), robi zamiany
 * pojedynczo z przerwa miedzy nimi i zamyka ekwipunek.
 *
 * K - przywroc pasek, J - zapisz uklad paska.
 */
public class AntykostkaClient implements ClientModInitializer {

    private static KeyBinding restoreKey;
    private static KeyBinding saveKey;

    private static final ItemStack[] snapshot = new ItemStack[9];
    private static boolean hasSnapshot = false;

    // kolejka zamian: {slot zrodlowy w hotbarze, numer docelowego hotbara}
    private static final ArrayDeque<int[]> queue = new ArrayDeque<>();
    private static int totalSwaps = 0;
    private static int cooldown = 0;
    private static int closeDelay = 0;
    private static boolean openedByMod = false;

    @Override
    public void onInitializeClient() {
        restoreKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.restore", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.antykostka"));
        saveKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.save", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "category.antykostka"));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            hasSnapshot = false;
            queue.clear();
            openedByMod = false;
        });

        // Zapis po zamknieciu ekwipunku - wtedy uklad zmieniasz Ty, nie event.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof InventoryScreen) {
                ScreenEvents.remove(screen).register(s -> {
                    if (queue.isEmpty()) saveSnapshot(client);
                });
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null) return;

            // Pierwszy zapis chwile po wejsciu do swiata.
            if (!hasSnapshot && client.player.age > 40) {
                saveSnapshot(client);
            }

            // Wykonywanie zamian z kolejki, jedna na jakis czas.
            if (!queue.isEmpty()) {
                if (cooldown > 0) {
                    cooldown--;
                } else if (client.interactionManager != null) {
                    int[] s = queue.poll();
                    client.interactionManager.clickSlot(
                            client.player.playerScreenHandler.syncId,
                            36 + s[0], s[1], SlotActionType.SWAP, client.player);
                    cooldown = 2;
                    if (queue.isEmpty()) {
                        closeDelay = 4;
                        client.player.sendMessage(Text.literal("Pasek przywrocony! (zamian: " + totalSwaps + ")"), true);
                    }
                }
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
                client.player.sendMessage(Text.literal("Uklad paska zapisany."), true);
            }
            while (restoreKey.wasPressed()) {
                startRestore(client);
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

    private static boolean strict(ItemStack a, ItemStack b) {
        return !a.isEmpty() && !b.isEmpty()
                && a.getItem() == b.getItem()
                && a.getName().getString().equals(b.getName().getString());
    }

    private static boolean loose(ItemStack a, ItemStack b) {
        return !a.isEmpty() && !b.isEmpty() && a.getItem() == b.getItem();
    }

    private static void startRestore(MinecraftClient client) {
        PlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return;
        if (!queue.isEmpty()) return;

        if (!hasSnapshot) {
            player.sendMessage(Text.literal("Brak zapisanego ukladu paska."), true);
            return;
        }
        if (client.currentScreen != null && !(client.currentScreen instanceof InventoryScreen)) return;

        List<int[]> plan = buildPlan(player);
        if (plan.isEmpty()) {
            player.sendMessage(Text.literal("Pasek juz jest w dobrej kolejnosci."), true);
            return;
        }

        if (client.currentScreen == null) {
            client.setScreen(new InventoryScreen(player));
            openedByMod = true;
        }
        queue.addAll(plan);
        totalSwaps = plan.size();
        cooldown = 2; // chwila na "otwarcie" ekwipunku
    }

    private static List<int[]> buildPlan(PlayerEntity player) {
        ItemStack[] cur = new ItemStack[9];
        for (int i = 0; i < 9; i++) cur[i] = player.getInventory().getStack(i).copy();

        boolean[] fixed = new boolean[9];
        for (int i = 0; i < 9; i++) {
            if (strict(cur[i], snapshot[i])) fixed[i] = true;
        }

        List<int[]> plan = new ArrayList<>();

        // Przebieg 1: dokladne dopasowanie (typ + nazwa).
        for (int i = 0; i < 9; i++) {
            if (fixed[i] || snapshot[i].isEmpty()) continue;
            for (int j = 0; j < 9; j++) {
                if (j == i || fixed[j]) continue;
                if (strict(cur[j], snapshot[i])) {
                    plan.add(new int[]{j, i});
                    ItemStack t = cur[i]; cur[i] = cur[j]; cur[j] = t;
                    fixed[i] = true;
                    break;
                }
            }
        }

        // Przebieg 2: luzne dopasowanie (sam typ przedmiotu) dla reszty.
        for (int i = 0; i < 9; i++) {
            if (!fixed[i] && loose(cur[i], snapshot[i])) fixed[i] = true;
        }
        for (int i = 0; i < 9; i++) {
            if (fixed[i] || snapshot[i].isEmpty()) continue;
            for (int j = 0; j < 9; j++) {
                if (j == i || fixed[j]) continue;
                if (loose(cur[j], snapshot[i])) {
                    plan.add(new int[]{j, i});
                    ItemStack t = cur[i]; cur[i] = cur[j]; cur[j] = t;
                    fixed[i] = true;
                    break;
                }
            }
        }
        return plan;
    }
}
