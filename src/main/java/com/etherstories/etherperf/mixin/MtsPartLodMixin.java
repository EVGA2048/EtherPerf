package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import minecrafttransportsimulator.entities.components.AEntityB_Existing;
import minecrafttransportsimulator.rendering.RenderableData;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MTS 每辆车可能有几百个极小的细节部件（螺丝、仪表、内饰）。距离超过
 * mtsSmallPartDistanceBlocks 后，顶点数少于 mtsSmallPartFloats 的部件直接跳过，
 * 减少远处车辆的 draw call，也让车辆进入视野时的帧时间峰值更小。
 *
 * <p>距离取当前正在渲染的整车（MtsRenderCullMixin 写入 ThreadLocal）；在 GUI
 * 物品渲染等场景下没有当前实体，不做裁剪。
 */
@Mixin(targets = "mcinterface1211.InterfaceRender", remap = false)
public abstract class MtsPartLodMixin {

    @Inject(method = "renderVertices", at = @At("HEAD"), cancellable = true, remap = false)
    private void etherperf$cullSmallParts(RenderableData data, boolean changed, CallbackInfo ci) {
        int distLimit = EtherPerf.mtsSmallPartDistanceBlocks();
        int floatLimit = EtherPerf.mtsSmallPartFloats();
        if (distLimit <= 0 || floatLimit <= 0 || data == null
                || data.vertexObject == null || data.vertexObject.vertices == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        // 有界面（背包/GUI）时不做裁剪，避免影响物品图标渲染。
        if (mc.level == null || mc.gameRenderer == null || mc.screen != null) {
            return;
        }
        Object anchorObj = EtherPerf.currentMtsEntity();
        if (!(anchorObj instanceof AEntityB_Existing anchor) || anchor.position == null) {
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double dx = anchor.position.x - cam.x;
        double dy = anchor.position.y - cam.y;
        double dz = anchor.position.z - cam.z;
        if (dx * dx + dy * dy + dz * dz <= (double) distLimit * distLimit) {
            return;
        }
        if (data.vertexObject.vertices.limit() >= floatLimit) {
            return;
        }
        ci.cancel();
    }
}
