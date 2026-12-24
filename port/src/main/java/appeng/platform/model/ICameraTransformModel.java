/*
 * Unofficial Fabric port of Applied Energistics 2.
 * Copyright (c) 2026, Fabric port contributors.
 *
 * Licensed under the GNU Lesser General Public License v3.0 (see LICENSE).
 */

package appeng.platform.model;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;

/**
 * FABRIC: Stand-in for NeoForge's IBakedModelExtension#applyTransform. NeoForge's item renderer lets the model apply
 * its own item transform to the pose stack and renders the model it returns (ClientHooks.handleCameraTransforms).
 * Vanilla applies the transform itself, so ItemRendererMixin makes this call instead for models that implement this
 * interface. Only models that need to see the pose stack implement it.
 */
public interface ICameraTransformModel {
    /**
     * Applies the item transform for the display context to the pose stack, like
     * {@link BakedModels#applyTransform}, and returns the model to render.
     */
    BakedModel applyTransform(ItemDisplayContext displayContext, PoseStack poseStack, boolean applyLeftHandTransform);
}
