package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Air Wars 每帧在所有监视器上调用 {@code renderRequestedFeeds()}，每次都会把整个世界
 * 通过 Veil 透视管线再画一遍。JFR 里这一项占渲染线程约 28%，所以这里允许整体跳过。
 * 目标类来自 create_the_air_wars，remap = false 保持方法名原样。
 */
@Mixin(targets = "hi.client.camera.CameraFeedTextureManager", remap = false)
public abstract class CameraFeedRenderMixin {

    @Inject(method = "renderRequestedFeeds", at = @At("HEAD"), cancellable = true, remap = false)
    private static void etherperf$skipFeedRender(CallbackInfo ci) {
        if (!EtherPerf.cameraFeedsEnabled()) {
            ci.cancel();
        }
    }
}
