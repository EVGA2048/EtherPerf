package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 旧整合包里的 {@code mcef.properties} 写着 {@code skip-download=true}，在只带了 Windows
 * CEF 的包里会把 Linux/macOS 玩家的下载也一并跳过，随后加载不存在的平台库直接崩溃。
 * 当前平台库不完整时强制允许 MCEF 下载对应的构建。
 */
@Mixin(targets = "com.cinemamod.mcef.MCEFSettings", remap = false)
public abstract class McefSettingsMixin {

    @Inject(method = "isSkipDownload", at = @At("HEAD"), cancellable = true, remap = false)
    private void etherperf$downloadMissingPlatform(CallbackInfoReturnable<Boolean> cir) {
        if (!EtherPerf.mcefLibrariesPresent()) {
            cir.setReturnValue(false);
        }
    }
}
