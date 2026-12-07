package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * MCEF 在平台库还没下载完/下载失败时会直接调用 {@code System.load}，抛出
 * {@code UnsatisfiedLinkError} 把客户端带崩。库不完整时让初始化返回 false，
 * MCEF 自己会走“Could not initialize”分支；下次启动或库下载完成后再试。
 */
@Mixin(targets = "com.cinemamod.mcef.CefUtil", remap = false)
public abstract class McefInitGuardMixin {
    private static final Logger LOG = LogManager.getLogger("etherperf");

    @Inject(method = "init", at = @At("HEAD"), cancellable = true, require = 0)
    private static void etherperf$skipInitWhenLibrariesMissing(CallbackInfoReturnable<Boolean> cir) {
        if (!EtherPerf.mcefLibrariesPresent()) {
            LOG.warn("MCEF libraries for this platform are missing; skipping CEF startup");
            cir.setReturnValue(false);
        }
    }
}
