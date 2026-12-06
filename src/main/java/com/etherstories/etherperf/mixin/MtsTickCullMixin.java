package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import minecrafttransportsimulator.entities.components.AEntityA_Base;
import minecrafttransportsimulator.entities.components.AEntityB_Existing;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MTS 在客户端对 EntityManager 里所有实体跑完整物理 tick（含所有部件），
 * 而它把实体同步范围开到 512 区块，远处车辆每个 tick 都在空转。
 * 这里跳过超过 mtsTickDistanceBlocks 的实体 tick；它们本来就不可见，
 * 位置仍由服务端同步，靠近后会自动恢复本地模拟。
 */
@Mixin(targets = "minecrafttransportsimulator.baseclasses.EntityManager", remap = false)
public abstract class MtsTickCullMixin {

    @Inject(method = "doTick", at = @At("HEAD"), cancellable = true, remap = false)
    private static void etherperf$cullFarTick(AEntityA_Base entity, CallbackInfo ci) {
        int limit = EtherPerf.mtsTickDistanceBlocks();
        if (limit <= 0 || !(entity instanceof AEntityB_Existing existing) || existing.position == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.gameRenderer == null) {
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double dx = existing.position.x - cam.x;
        double dy = existing.position.y - cam.y;
        double dz = existing.position.z - cam.z;
        if (dx * dx + dy * dy + dz * dz > (double) limit * limit) {
            ci.cancel();
        }
    }
}
