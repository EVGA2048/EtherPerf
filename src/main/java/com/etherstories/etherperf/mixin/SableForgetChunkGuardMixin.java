package com.etherstories.etherperf.mixin;

import dev.ryanhcode.sable.api.sublevel.ClientSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在包处理入口就丢弃“已不存在的子维度 plot”的 ForgetLevelChunk，避免继续走到
 * Sable 的 {@code ClientChunkCache.drop}：Sable 2.0.6 在那里 cancel 之后会抛
 * {@code UnsupportedOperationException}，客户端把它当成网络协议错误并断开连接。
 *
 * <p>比只改 drop 更稳：不依赖 Sable Mixin 的注入顺序。plot 区块不在主世界缓存里，
 * 忽略这个卸载包是安全的。
 */
@Mixin(ClientPacketListener.class)
public abstract class SableForgetChunkGuardMixin {

    @Shadow
    @Final
    private ClientLevel level;

    @Inject(method = "handleForgetLevelChunk", at = @At("HEAD"), cancellable = true)
    private void etherperf$ignorePlotChunkForget(ClientboundForgetLevelChunkPacket packet, CallbackInfo ci) {
        try {
            ClientSubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container != null && container.inBounds(packet.pos())) {
                ci.cancel();
            }
        } catch (Throwable ignored) {
            // 没有 Sable 时保持原版行为。
        }
    }
}
