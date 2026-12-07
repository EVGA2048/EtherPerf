package com.etherstories.etherperf.mixin;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sable 2.0.6 的 {@code ClientChunkCache.drop} 对“在 plot 范围内”的 chunk 会先 cancel，
 * 再抛 {@code UnsupportedOperationException("Cannot drop chunks in plot")}。玩家在物理结构
 * 上重生、子维度已经被移除时，服务端会补发 ForgetLevelChunk，这个异常会被当成网络协议错误，
 * 直接把玩家踢出服务器。
 *
 * <p>在 Sable 的 HEAD 注入之前（priority 更高）静默 cancel：plot chunk 本来就不在主世界
 * 缓存里，跳过原版 drop 即可，不需要抛异常。Sable 不存在或容器还没初始化时保持原版行为。
 */
@Mixin(value = ClientChunkCache.class, priority = 2000)
public abstract class SablePlotChunkDropFixMixin {

    @Shadow
    @Final
    ClientLevel level;

    @Inject(method = "drop", at = @At("HEAD"), cancellable = true)
    private void etherperf$ignorePlotChunkDrop(ChunkPos pos, CallbackInfo ci) {
        try {
            ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container != null && container.inBounds(pos)) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // 没有 Sable 时继续走原版逻辑。
        }
    }
}
