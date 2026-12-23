package pl.antykostka;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Antykostka (wzorowana na istniejacych modach AntyKostka):
 *  - Ctrl + I (albo J)  = ZAPISZ uklad paska (hotbaru)   - zrob to, gdy pasek jest ulozony dobrze
 *  - Ctrl + O (albo K)  = PRZYWROC zapisany uklad paska
 *
 * Uklad zapisuje sie TYLKO recznie (nic nie jest zgadywane automatycznie).
 * Przy przywracaniu przedmioty sa brane z calego ekwipunku (pasek + glowny ekwipunek),
 * wiec dziala tez, gdy eventowka wymieszala przedmioty miedzy paskiem a plecakiem.
 * Ekwipunek nie jest otwierany; zamiany sa robione pojedynczo z przerwa.
 * Dziala tez, gdy masz otwarty swoj ekwipunek (E).
 */
public class AntykostkaClient implements ClientModInitializer {

    private static final int MAX_STEPS = 14;
    private static final int STEP_DELAY = 1; // ticki miedzy zamianami (1 = bardzo szybko)

    private static KeyBinding restoreKey;
    private static KeyBinding saveKey;

    private static final ItemStack[] snapshot = new ItemStack[9];
    private static boolean hasSnapshot = false;

    private static boolean ctrlIDown = false;
    private static boolean ctrlODown = false;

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
            active = false;
            waiting = false;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            PlayerEntity player = client.player;
            if (player == null) return;

            if (active) tickRestore(client, player);

            boolean doSave = false;
            boolean doRestore = false;

            while (saveKey.wasPressed()) doSave = true;
            while (restoreKey.wasPressed()) doRestore = true;

            // Ctrl+I / Ctrl+O - dziala tez z otwartym ekwipunkiem.
            if (client.currentScreen == null || client.currentScreen instanceof HandledScreen<?>) {
                long window = client.getWindow().getHandle();
                boolean ctrl = InputUtil.isKeyPressed(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                        || InputUtil.isKeyPressed(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
                boolean i = ctrl && InputUtil.isKeyPressed(window, GLFW.GLFW_KEY_I);
                boolean o = ctrl && InputUtil.isKeyPressed(window, GLFW.GLFW_KEY_O);
                if (i && !ctrlIDown) doSave = true;
                if (o && !ctrlODown) doRestore = true;
                ctrlIDown = i;
                ctrlODown = o;
            } else {
                ctrlIDown = false;
                ctrlODown = false;
            }

            if (doSave) save(player);
            if (doRestore) startRestore(client, player);
        });
    }

    // ---------- zapis ----------

    private static void save(PlayerEntity player) {
        int count = 0;
        for (int i = 0; i < 9; i++) {
            snapshot[i] = player.getInventory().getStack(i).copy();
            if (!snapshot[i].isEmpty()) count++;
        }
        hasSnapshot = true;
        player.sendMessage(Text.literal("Zapisano uklad paska (przedmiotow: " + count + ")."), true);
    }

    // ---------- dopasowanie ----------

    private static boolean match(ItemStack a, ItemStack b, boolean loose) {
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.getItem() != b.getItem()) return false;
        return loose || a.getName().getString().equals(b.getName().getString());
    }

    private static ItemStack[] inventoryCopy(PlayerEntity p) {
        ItemStack[] r = new ItemStack[36];
        for (int i = 0; i < 36; i++) r[i] = p.getInventory().getStack(i).copy();
        return r;
    }

    private static boolean sameInventory(ItemStack[] a, ItemStack[] b) {
        for (int i = 0; i < 36; i++) {
            if (!ItemStack.areEqual(a[i], b[i])) return false;
        }
        return true;
    }

    /**
     * Nastepna zamiana {zrodlo 0..35, cel hotbar 0..8} albo null, gdy wszystko na miejscu.
     * Zrodlem moze byc dowolny slot ekwipunku (0-8 pasek, 9-35 plecak).
     */
    private static int[] nextSwap(PlayerEntity player) {
        PlayerInventory inv = player.getInventory();
        for (int pass = 0; pass < 2; pass++) {
            boolean loose = (pass == 1);
            for (int i = 0; i < 9; i++) {
                if (snapshot[i].isEmpty()) continue;
                if (match(inv.getStack(i), snapshot[i], loose)) continue; // juz na miejscu
                for (int src = 0; src < 36; src++) {
                    if (src == i) continue;
                    // nie zabieraj przedmiotu z paska, ktory sam jest na swoim miejscu
                    if (src < 9 && !snapshot[src].isEmpty()
                            && match(inv.getStack(src), snapshot[src], loose)) continue;
                    if (match(inv.getStack(src), snapshot[i], loose)) return new int[]{src, i};
                }
            }
        }
        return null;
    }

    // ---------- przywracanie ----------

    private static void startRestore(MinecraftClient client, PlayerEntity player) {
        if (active || client.interactionManager == null) return;
        if (!hasSnapshot) {
            player.sendMessage(Text.literal("Najpierw zapisz uklad: Ctrl+I (albo J), gdy pasek jest dobrze ulozony."), true);
            return;
        }
        if (player.currentScreenHandler != player.playerScreenHandler) return; // otwarta skrzynia itp.
        if (nextSwap(player) == null) {
            player.sendMessage(Text.literal("Pasek juz jest zgodny z zapisanym ukladem."), true);
            return;
        }
        active = true;
        waiting = false;
        steps = 0;
        rejected = 0;
        cooldown = 0;
    }

    private static void finish(PlayerEntity player, String message) {
        active = false;
        waiting = false;
        player.sendMessage(Text.literal(message), true);
    }

    private static void tickRestore(MinecraftClient client, PlayerEntity player) {
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (client.interactionManager == null || player.currentScreenHandler != player.playerScreenHandler) {
            active = false;
            return;
        }

        // Czy poprzednia zamiana zostala przyjeta przez serwer?
        if (waiting) {
            waiting = false;
            if (before != null && sameInventory(before, inventoryCopy(player))) {
                rejected++;
                if (rejected >= 2) {
                    finish(player, "Serwer odrzuca zamiane slotow - nie da sie przywrocic paska.");
                    return;
                }
            } else {
                rejected = 0;
            }
        }

        int[] swap = (steps < MAX_STEPS) ? nextSwap(player) : null;
        if (swap == null) {
            boolean ok = nextSwap(player) == null;
            finish(player, ok ? "Pasek przywrocony!" : "Nie udalo sie w pelni przywrocic paska.");
            return;
        }

        before = inventoryCopy(player);
        // Numeracja slotow w ekwipunku gracza: plecak 9-35 = indeks, pasek 36-44 = 36 + indeks.
        int slotId = swap[0] < 9 ? 36 + swap[0] : swap[0];
        client.interactionManager.clickSlot(
                player.playerScreenHandler.syncId, slotId, swap[1], SlotActionType.SWAP, player);
        steps++;
        waiting = true;
        cooldown = STEP_DELAY;
    }
}
