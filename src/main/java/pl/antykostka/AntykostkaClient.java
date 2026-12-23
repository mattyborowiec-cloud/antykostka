package pl.antykostka;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Antykostka - przywraca TYLKO podstawowy pasek (hotbar, 9 slotow). Bez otwierania ekwipunku.
 *
 * K - przywroc pasek, J - zapisz uklad paska recznie.
 *
 * Uklad paska jest zapamietywany na biezaco. Gdy pasek nagle sie "przetasuje"
 * (te same przedmioty, inna kolejnosc, bez Twojego udzialu), mod przestaje aktualizowac
 * zapis i czeka, az nacisniesz K.
 *
 * Przywracanie: jedna zamiana, przerwa, sprawdzenie czy serwer ja przyjal, nastepna zamiana.
 * Jesli serwer (antycheat) odrzuca zamiany, mod mowi o tym na pasku akcji.
 */
public class AntykostkaClient implements ClientModInitializer {

    private static final int MAX_STEPS = 12;
    private static final int STEP_DELAY = 5; // ticki miedzy zamianami (~0,25 s)

    private static KeyBinding restoreKey;
    private static KeyBinding saveKey;

    private static final ItemStack[] snapshot = new ItemStack[9];
    private static boolean hasSnapshot = false;
    private static boolean scrambled = false;
    private static ItemStack[] prev = null;

    private static boolean active = false;
    private static boolean waiting = false;
    private static ItemStack[] before = null;
    private static int steps = 0;
    private static int rejected = 0;
    private static int cooldown = 0;

    @Override
    public void onInitializeClient() {
        restoreKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.restore", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "category.antykostka"));
        saveKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.antykostka.save", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "category.antykostka"));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            hasSnapshot = false;
            scrambled = false;
            active = false;
            waiting = false;
            prev = null;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            PlayerEntity player = client.player;
            if (player == null) return;

            if (active) {
                tickRestore(client, player);
            } else {
                detect(client, player);
            }
            prev = hotbar(player);

            while (saveKey.wasPressed()) {
                copyInto(snapshot, hotbar(player));
                hasSnapshot = true;
                scrambled = false;
                player.sendMessage(Text.literal("Uklad paska zapisany."), true);
            }
            while (restoreKey.wasPressed()) {
                startRestore(client, player);
            }
        });
    }

    // ---------- pomocnicze ----------

    private static ItemStack[] hotbar(PlayerEntity p) {
        ItemStack[] h = new ItemStack[9];
        for (int i = 0; i < 9; i++) h[i] = p.getInventory().getStack(i).copy();
        return h;
    }

    private static void copyInto(ItemStack[] target, ItemStack[] src) {
        for (int i = 0; i < 9; i++) target[i] = src[i].copy();
    }

    private static boolean allEqual(ItemStack[] a, ItemStack[] b) {
        for (int i = 0; i < 9; i++) {
            if (!ItemStack.areEqual(a[i], b[i])) return false;
        }
        return true;
    }

    private static boolean same(ItemStack a, ItemStack b) {
        return !a.isEmpty() && !b.isEmpty()
                && a.getItem() == b.getItem()
                && a.getName().getString().equals(b.getName().getString());
    }

    /** Czy cur to tylko przestawiona kolejnosc przedmiotow z prev (te same przedmioty)? */
    private static boolean isPermutation(ItemStack[] a, ItemStack[] b) {
        boolean[] used = new boolean[9];
        int na = 0, nb = 0;
        for (int i = 0; i < 9; i++) {
            if (!a[i].isEmpty()) na++;
            if (!b[i].isEmpty()) nb++;
        }
        if (na != nb) return false;
        for (int i = 0; i < 9; i++) {
            if (a[i].isEmpty()) continue;
            boolean found = false;
            for (int j = 0; j < 9; j++) {
                if (!used[j] && same(a[i], b[j])) {
                    used[j] = true;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    // ---------- sledzenie ukladu paska ----------

    private static void detect(MinecraftClient client, PlayerEntity player) {
        ItemStack[] cur = hotbar(player);
        if (prev == null) {
            if (!hasSnapshot) {
                copyInto(snapshot, cur);
                hasSnapshot = true;
            }
            return;
        }
        if (allEqual(prev, cur)) return;

        if (client.currentScreen != null) {
            // Zmiana w czasie, gdy sam grzebiesz w ekwipunku - to Twoj uklad.
            copyInto(snapshot, cur);
            hasSnapshot = true;
            scrambled = false;
        } else if (isPermutation(prev, cur)) {
            // Te same przedmioty, inna kolejnosc, bez Twojego udzialu = pomieszanie.
            scrambled = true;
        } else if (!scrambled) {
            // Zwykla zmiana (podniesiony/zuzyty przedmiot) - aktualizuj zapis.
            copyInto(snapshot, cur);
            hasSnapshot = true;
        }
    }

    // ---------- przywracanie ----------

    /** Nastepna zamiana {slot_zrodlowy, slot_docelowy} albo null, gdy nic do zrobienia. */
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
        if (client.currentScreen != null) return;
        if (nextSwap(player) == null) {
            scrambled = false;
            player.sendMessage(Text.literal("Pasek juz jest w dobrej kolejnosci."), true);
            return;
        }
        active = true;
        waiting = false;
        steps = 0;
        rejected = 0;
        cooldown = 0;
    }

    private static void finish(PlayerEntity player, String message, boolean ok) {
        active = false;
        waiting = false;
        if (ok) scrambled = false;
        player.sendMessage(Text.literal(message), true);
    }

    private static void tickRestore(MinecraftClient client, PlayerEntity player) {
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (client.interactionManager == null) {
            active = false;
            return;
        }

        // Sprawdz, czy poprzednia zamiana zostala przyjeta przez serwer.
        if (waiting) {
            waiting = false;
            if (before != null && allEqual(before, hotbar(player))) {
                rejected++;
                if (rejected >= 2) {
                    finish(player, "Serwer odrzuca zamiane slotow - nie da sie przywrocic paska.", false);
                    return;
                }
            } else {
                rejected = 0;
            }
        }

        int[] swap = (steps < MAX_STEPS) ? nextSwap(player) : null;
        if (swap == null) {
            boolean ok = nextSwap(player) == null;
            finish(player, ok ? "Pasek przywrocony!" : "Nie udalo sie w pelni przywrocic paska.", ok);
            return;
        }

        before = hotbar(player);
        // Slot hotbaru j = slot 36 + j w ekwipunku gracza;
        // SWAP z przyciskiem i zamienia go z hotbarem nr i. Ekwipunek NIE jest otwierany.
        client.interactionManager.clickSlot(
                player.playerScreenHandler.syncId, 36 + swap[0], swap[1], SlotActionType.SWAP, player);
        steps++;
        waiting = true;
        cooldown = STEP_DELAY;
    }
}
