package com.example.flintmacro.mixin;

import com.example.flintmacro.FlintMacro;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game applies mouse movement here once per frame, so our turns happen at the same point. */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @Inject(method = "handleAccumulatedMovement", at = @At("TAIL"))
    private void flintmacro$turn(CallbackInfo ci) { FlintMacro.onFrame(); }
}
