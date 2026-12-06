package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import minecrafttransportsimulator.baseclasses.TransformationMatrix;
import minecrafttransportsimulator.entities.components.AEntityD_Definable;
import minecrafttransportsimulator.jsondefs.JSONText;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MTS 的 3D 文字（仪表、车牌、加油机数字等）是逐字四边形 + 每字体/每纹理切换，作者自己都说
 * 这是渲染管线里最贵的东西，开光影时还会走额外的 shader 路径。几十米外根本看不清，
 * 这里超过 mtsDetailDistanceBlocks 直接不画；0 = 关闭裁剪。
 */
@Mixin(targets = "minecrafttransportsimulator.rendering.RenderText", remap = false)
public abstract class MtsTextCullMixin {

    @Inject(method = "draw3DText", at = @At("HEAD"), cancellable = true, remap = false)
    private static void etherperf$cullDistantText(String text, AEntityD_Definable<?> entity,
                                                  TransformationMatrix transform, JSONText jsonText,
                                                  boolean lightsUp, boolean inVehicle, CallbackInfo ci) {
        int limit = EtherPerf.mtsDetailDistanceBlocks();
        if (limit <= 0 || entity == null || entity.position == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameRenderer == null) {
            return;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double dx = entity.position.x - cam.x;
        double dy = entity.position.y - cam.y;
        double dz = entity.position.z - cam.z;
        if (dx * dx + dy * dy + dz * dz > (double) limit * limit) {
            ci.cancel();
        }
    }
}
