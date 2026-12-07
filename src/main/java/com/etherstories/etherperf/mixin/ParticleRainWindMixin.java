package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

/**
 * Particle Rain 的 {@code WindManager.track} 会在每颗雨滴生成时调用一次
 * {@code applySpawnWind}（保留），然后把它加入 TRACKED，之后 {@code tick} 每 tick
 * 对每颗雨滴重算一遍风场——内部会查 biome/chunk。雨天 2500 颗雨滴时，spark 里
 * {@code WindManager.tick} 独占渲染线程约 20%。
 *
 * <p>关闭后只是不再把雨滴加入逐 tick 更新列表：生成时的风速仍然生效，雨照常飘/落，
 * TRACKED 也不会无限增长。可用 {@code /etherperf particlerainwind on} 恢复。
 */
@Pseudo
@Mixin(targets = "pigcart.particlerain.WindManager", remap = false)
public abstract class ParticleRainWindMixin {

    @Redirect(method = "track", at = @At(value = "INVOKE",
            target = "Ljava/util/List;add(Ljava/lang/Object;)Z"), remap = false, require = 0)
    private static boolean etherperf$skipWindTracking(List<Object> tracked, Object entry) {
        return EtherPerf.particleRainWindEnabled() && tracked.add(entry);
    }
}
