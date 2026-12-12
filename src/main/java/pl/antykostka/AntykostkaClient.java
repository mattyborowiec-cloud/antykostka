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
 * Antykostka - po "pomieszaniu" paska (eventowka, kostka itp.) jeden klawisz
 * przywraca zapamietany uklad hotbara.
 *
 * Uklad jest zapamietywany:
 *  - automatycznie po wejsciu do swiata,
 *  - automatycznie po zamknieciu ekwipunku (E) - czyli gdy sam cos ulozysz,
 *  - recznie klawiszem "Zapisz uklad paska" (domyslnie J).
 * Przywracanie: klawisz "Przywroc pasek" (domyslnie K).
 */
public class AntykostkaClient implements ClientModInitializer {

    private static KeyBinding restoreKey;
    private static KeyBinding saveKey;

    private static final ItemStack[] snapshot = new ItemStack[9];
    private static boolean hasSnapshot = false;

    @Override
    public void onInitializeClient() {
        restoreKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.restore", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.antykostka"));
        saveKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.save", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "category.antykostka"));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> hasSnapshot = false);

        // Zapis po zamknieciu ekwipunku - wtedy uklad zmieniasz Ty, nie event.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof InventoryScreen) {
                ScreenEvents.remove(screen).register(s -> saveSnapshot(client));
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null) return;

            // Pierwszy zapis chwile po wejsciu do swiata (az ekwipunek sie zsynchronizuje).
            if (!hasSnapshot && client.player.age > 40) {
                saveSnapshot(client);
            }

            while (saveKey.wasPressed()) {
                saveSnapshot(client);
                client.player.sendMessage(Text.translatable("message.antykostka.saved"), true);
            }
            while (restoreKey.wasPressed()) {
                if (!hasSnapshot) {
                    client.player.sendMessage(Text.translatable("message.antykostka.nosnapshot"), true);
                } else {
                    restore(client);
                    client.player.sendMessage(Text.translatable("message.antykostka.restored"), true);
                }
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

    private static boolean matches(ItemStack a, ItemStack b) {
        return !a.isEmpty() && !b.isEmpty()
                && a.getItem() == b.getItem()
                && a.getName().getString().equals(b.getName().getString());
    }

    private static void restore(MinecraftClient client) {
        PlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return;

        ItemStack[] cur = new ItemStack[9];
        for (int i = 0; i < 9; i++) cur[i] = player.getInventory().getStack(i).copy();

        boolean[] fixed = new boolean[9];
        for (int i = 0; i < 9; i++) {
            if (matches(cur[i], snapshot[i])) fixed[i] = true;
        }

        for (int i = 0; i < 9; i++) {
            if (fixed[i] || snapshot[i].isEmpty()) continue;
            for (int j = 0; j < 9; j++) {
                if (j == i || fixed[j]) continue;
                if (matches(cur[j], snapshot[i])) {
                    // Hotbar slot j = slot 36 + j w ekranie ekwipunku gracza;
                    // SWAP z przyciskiem i zamienia go z hotbarem nr i.
                    client.interactionManager.clickSlot(
                            player.playerScreenHandler.syncId, 36 + j, i, SlotActionType.SWAP, player);
                    ItemStack tmp = cur[i];
                    cur[i] = cur[j];
                    cur[j] = tmp;
                    fixed[i] = true;
                    break;
                }
            }
        }
    }
}
