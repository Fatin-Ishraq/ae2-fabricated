package appeng.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import appeng.client.gui.AEBaseScreen;
import appeng.menu.slot.AppEngSlot;

/**
 * Ensure we render {@link AppEngSlot#getDisplayStack()} instead of {@link AppEngSlot#getItem()}, and let AE2 screens
 * draw their own slot highlight.
 */
@Mixin(AbstractContainerScreen.class)
public class AbstractContainerScreenMixin {
    @Shadow
    @Nullable
    protected Slot hoveredSlot;

    @ModifyVariable(method = "renderSlot", index = 5, at = @At(value = "STORE", ordinal = 0))
    protected ItemStack ae2_changeStackForDisplay(ItemStack stack, GuiGraphics guiGraphics, Slot slot) {
        if (slot instanceof AppEngSlot aeSlot) {
            return aeSlot.getDisplayStack();
        }
        return stack;
    }

    /**
     * NeoForge replaces this call with one that passes the slot, which {@link AEBaseScreen} overrides.
     */
    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;renderSlotHighlight(Lnet/minecraft/client/gui/GuiGraphics;III)V"))
    private void ae2_renderSlotHighlight(GuiGraphics guiGraphics, int x, int y, int blitOffset,
            Operation<Void> original, GuiGraphics renderGuiGraphics, int mouseX, int mouseY, float partialTick) {
        if ((Object) this instanceof AEBaseScreen<?> screen && this.hoveredSlot != null) {
            screen.renderSlotHighlight(guiGraphics, this.hoveredSlot, mouseX, mouseY, partialTick);
        } else {
            original.call(guiGraphics, x, y, blitOffset);
        }
    }
}
