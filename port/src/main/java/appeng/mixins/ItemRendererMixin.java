/*
 * Unofficial Fabric port of Applied Energistics 2.
 * Copyright (c) 2026, Fabric port contributors.
 *
 * Licensed under the GNU Lesser General Public License v3.0 (see LICENSE).
 */

package appeng.mixins;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;

import appeng.platform.model.ICameraTransformModel;

/**
 * FABRIC: NeoForge's ItemRenderer lets the model apply its own item transform and renders the model it returns
 * (IBakedModelExtension#applyTransform). The meteorite compass uses this to read the full pose, including the camera
 * rotation in first person, to point its needle. Vanilla applies the transform itself, so this makes the same call for
 * models that implement {@link ICameraTransformModel}. It runs before Fabric's renderer takes over at
 * isCustomRenderer, which then renders the returned model.
 */
@Mixin(ItemRenderer.class)
public class ItemRendererMixin {
    @WrapOperation(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/model/ItemTransform;apply(ZLcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void ae2$applyModelTransform(ItemTransform transform, boolean leftHand, PoseStack poseStack,
            Operation<Void> original, @Local(argsOnly = true) ItemDisplayContext displayContext,
            @Local(argsOnly = true) LocalRef<BakedModel> model) {
        if (model.get() instanceof ICameraTransformModel cameraTransformModel) {
            model.set(cameraTransformModel.applyTransform(displayContext, poseStack, leftHand));
        } else {
            original.call(transform, leftHand, poseStack);
        }
    }
}
