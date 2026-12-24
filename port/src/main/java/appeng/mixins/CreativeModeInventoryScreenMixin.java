package appeng.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;

import appeng.integration.modules.trinkets.TrinketsIntegration;

/**
 * Keeps an item that is taken out of a Trinkets slot in creative mode from staying in that slot on the server, where
 * it would be a duplicate that the hotkeys still find.
 */
@Mixin(CreativeModeInventoryScreen.class)
public class CreativeModeInventoryScreenMixin {
    /**
     * In creative mode, the client tells the server which slots a click has changed. Trinkets 3.10.0 recreates its
     * slots on the client whenever their content is synced, and recreated slots count as empty until the next check
     * for changes. Emptying such a slot is not seen as a change, so do that check before every click.
     */
    @Inject(method = "slotClicked", at = @At("HEAD"))
    private void ae2_checkTrinketSlots(CallbackInfo ci) {
        var player = Minecraft.getInstance().player;
        if (TrinketsIntegration.isLoaded() && player != null) {
            player.inventoryMenu.broadcastChanges();
        }
    }
}
