package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Xaero 世界地图在 RenderFrameEvent.Post 里每帧处理地图块：读纹理算颜色、写缓存、
 * 上传贴图，JFR 里占渲染线程约 15%。地图不需要 60fps 更新，这里按帧数节流。
 * 默认每 4 帧处理一次，可用 /xaeromap 修改；1 = 关闭节流。
 */
@Mixin(targets = "xaero.map.events.ClientEventsNeoForge", remap = false)
public abstract class XaeroMapThrottleMixin {

    private static int etherperf$frameCounter;

    // 目标是实例方法，处理器也必须是实例方法，否则 Mixin 传给 ci 的会是 null。
    @Inject(method = "renderTickPost", at = @At("HEAD"), cancellable = true, remap = false)
    private void etherperf$throttleMapTick(RenderFrameEvent.Post event, CallbackInfo ci) {
        int interval = EtherPerf.xaeroMapInterval();
        if (interval <= 1) {
            return;
        }
        if ((etherperf$frameCounter++ % interval) != 0) {
            ci.cancel();
        }
    }
}
