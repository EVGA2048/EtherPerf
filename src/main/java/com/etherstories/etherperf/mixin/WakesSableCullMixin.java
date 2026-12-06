package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Wakes 的 Sable 兼容层每个客户端 tick 都会对每个子维度扫描包围盒周边，用
 * {@code Level.getFluidState()} 探测水面。大型飞船的包围盒周长很长，扫描量按
 * 结构尺寸 × tick 数增长；而 SecurityCraft 在 ClientChunkCache.getChunk 上的
 * Mixin 会为每次查询分配 CallbackInfoReturnable，导致分配速率飙到数百 MB/s、
 * 频繁触发 GC，帧数直接跌到个位数。
 *
 * <p>尾迹只在玩家附近可见，这里跳过距离超过阈值（默认 128 格）的子维度扫描。
 * 配置项 wakesSubLevelDistanceBlocks，0 = 不裁剪。
 */
@Mixin(targets = "com.leclowndu93150.wakes.compat.sable.SableCompat", remap = false)
public abstract class WakesSableCullMixin {

    @Inject(method = "tickSubLevelWake", at = @At("HEAD"), cancellable = true, remap = false)
    private static void etherperf$cullFarSubLevelWake(SubLevel subLevel, CallbackInfo ci) {
        int limit = EtherPerf.wakesSubLevelDistanceBlocks();
        if (limit <= 0 || subLevel == null || subLevel.isRemoved()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.gameRenderer == null) {
            return;
        }
        // logicalPose 是子维度在世界坐标下的逻辑位置（与玩家交互判定用的是同一套坐标）。
        Vector3dc pos = subLevel.logicalPose().position();
        if (pos == null) {
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double dx = pos.x() - cam.x;
        double dy = pos.y() - cam.y;
        double dz = pos.z() - cam.z;
        if (dx * dx + dy * dy + dz * dz > (double) limit * limit) {
            ci.cancel();
        }
    }
}
