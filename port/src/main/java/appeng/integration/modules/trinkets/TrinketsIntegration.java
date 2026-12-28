package appeng.integration.modules.trinkets;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import dev.emi.trinkets.api.TrinketsApi;

/**
 * FABRIC: Accessory slots through Trinkets (https://modrinth.com/mod/trinkets), an optional mod. This replaces
 * upstream's Curios integration, which is NeoForge-only: the "Curios" hotkey action and item locator use these slots.
 * <p>
 * Which items fit which slot is data: {@code data/trinkets/tags/item/legs/belt.json} and {@code legs/pouch.json}, and
 * {@code data/trinkets/entities/ae2.json} enables the belt slot for players.
 */
public final class TrinketsIntegration {
    private static final boolean LOADED = FabricLoader.getInstance().isModLoaded("trinkets");

    private TrinketsIntegration() {
    }

    public static boolean isLoaded() {
        return LOADED;
    }

    /**
     * All accessory slots of the player, empty ones included, in a fixed order (by slot group, then slot name), so
     * that an index into this list identifies the same slot on the client and the server. The stacks are the live
     * stacks in the slots.
     */
    public static List<ItemStack> getSlots(Player player) {
        return LOADED ? Impl.getSlots(player) : List.of();
    }

    /**
     * Only loaded when Trinkets is installed.
     */
    private static final class Impl {
        static List<ItemStack> getSlots(Player player) {
            var component = TrinketsApi.getTrinketComponent(player);
            if (component.isEmpty()) {
                return List.of();
            }
            var stacks = new ArrayList<ItemStack>();
            for (var group : new TreeMap<>(component.get().getInventory()).values()) {
                for (var inventory : new TreeMap<>(group).values()) {
                    for (int i = 0; i < inventory.getContainerSize(); i++) {
                        stacks.add(inventory.getItem(i));
                    }
                }
            }
            return stacks;
        }
    }
}
