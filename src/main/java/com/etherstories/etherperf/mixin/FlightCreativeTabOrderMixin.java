package com.etherstories.etherperf.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Create: Flight Control 把自己的创造标签页插到 Redstone Blocks 之前，创造模式第一页多出
 * 一个标签，把 Spawn Eggs 顶到第二页。把这次 {@code withTabsBefore} 变成空操作，标签页按
 * 注册顺序排到最后，原版标签页的位置保持不变。
 */
@Mixin(CreativeModeTab.Builder.class)
public abstract class FlightCreativeTabOrderMixin {

    @Shadow
    private Component displayName;

    @Inject(method = "withTabsBefore", at = @At("HEAD"), cancellable = true, require = 0)
    private void etherperf$keepFlightTabAtEnd(ResourceKey<CreativeModeTab>[] tabs,
                                              CallbackInfoReturnable<CreativeModeTab.Builder> cir) {
        if (displayName != null
                && displayName.getContents() instanceof TranslatableContents contents
                && "itemGroup.create_flight_control.main".equals(contents.getKey())) {
            cir.setReturnValue((CreativeModeTab.Builder) (Object) this);
        }
    }
}
