package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * MCEF 每次启动都会无条件联网下载 314 字节的 CEF 校验文件，即使 skip-download=true。
 * 镜像站一慢，客户端就永远卡在 "Downloading Checksum 0%"。本地 CEF 已经完整解压时，
 * 直接告诉它校验一致，跳过这次网络请求。
 */
@Mixin(targets = "com.cinemamod.mcef.MCEFDownloader", remap = false)
public abstract class McefChecksumSkipMixin {

    @Inject(method = "downloadJavaCefChecksum", at = @At("HEAD"), cancellable = true, remap = false)
    private void etherperf$skipChecksumWhenLibrariesPresent(CallbackInfoReturnable<Boolean> cir) {
        if (EtherPerf.mcefLibrariesPresent()) {
            cir.setReturnValue(true);
        }
    }
}
