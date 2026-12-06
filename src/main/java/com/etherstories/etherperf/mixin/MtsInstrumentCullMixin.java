package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import minecrafttransportsimulator.baseclasses.TransformationMatrix;
import minecrafttransportsimulator.entities.components.AEntityE_Interactable;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 仪表盘同样是独立纹理 + 文字/指针混绘，光影下问题更多（MTS 已知 issue #2159）。
 * 隔着几十米看车时仪表根本不可读，超过 mtsDetailDistanceBlocks 直接跳过。
 */
@Mixin(targets = "minecrafttransportsimulator.rendering.RenderInstrument", remap = false)
public abstract class MtsInstrumentCullMixin {

    @Inject(method = "drawInstrument", at = @At("HEAD"), cancellable = true, remap = false)
    private static void etherperf$cullDistantInstruments(AEntityE_Interactable<?> entity,
                                                         TransformationMatrix transform, int partNumber,
                                                         boolean lightsUp, boolean inVehicle,
                                                         float partialTicks, CallbackInfo ci) {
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
