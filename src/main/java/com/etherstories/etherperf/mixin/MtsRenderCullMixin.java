package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import minecrafttransportsimulator.entities.components.AEntityB_Existing;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MTS 把所有车辆注册为 clientTrackingRange = 512 区块（8192 格），
 * 而 InterfaceRender.doRenderCall 会遍历 renderableEntities 逐个 render，
 * 既不做距离裁剪也不做视锥裁剪 —— 只要实体在客户端实体管理器里，每帧都会提交绘制。
 * 车多的时候这就是主要的帧时间来源。
 *
 * <p>这里做两层裁剪：超过 mtsRenderDistanceBlocks 直接跳过；距离较远时再按相机朝向
 * 剔除背后的车辆（doRenderCall 本身没有视锥裁剪，站在车堆里时这一半能省下来）。
 * 只影响客户端绘制，不改变实体 tick 和同步。
 */
@Mixin(targets = "minecrafttransportsimulator.entities.components.AEntityC_Renderable", remap = false)
public abstract class MtsRenderCullMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, remap = false)
    private void etherperf$cullRender(boolean inVehicle, float partialTicks, CallbackInfo ci) {
        // 实测机场 28% 的帧时间耗在 Iris 的 shadow pass 里重画所有 MTS 车辆。
        if (!EtherPerf.mtsShadowPassEnabled() && EtherPerf.isRenderingShadowPass()) {
            ci.cancel();
            return;
        }
        int limit = EtherPerf.mtsRenderDistanceBlocks();
        if (limit <= 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.gameRenderer == null) {
            return;
        }
        AEntityB_Existing self = (AEntityB_Existing) (Object) this;
        if (self.position == null) {
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double dx = self.position.x - cam.x;
        double dy = self.position.y - cam.y;
        double dz = self.position.z - cam.z;
        double dist2 = dx * dx + dy * dy + dz * dz;
        if (dist2 > (double) limit * limit) {
            ci.cancel();
            return;
        }
        // 背后裁剪：32 格内的车辆不裁，避免第三人称边缘/刚跳下车时闪没。
        if (dist2 > 32.0 * 32.0) {
            org.joml.Vector3f look = mc.gameRenderer.getMainCamera().getLookVector();
            double dot = dx * look.x() + dy * look.y() + dz * look.z();
            if (dot < -0.35 * Math.sqrt(dist2)) {
                ci.cancel();
            }
        }
    }
}
