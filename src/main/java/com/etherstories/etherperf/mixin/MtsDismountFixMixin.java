package com.etherstories.etherperf.mixin;

import minecrafttransportsimulator.baseclasses.Point3D;
import minecrafttransportsimulator.entities.components.AEntityB_Existing;
import minecrafttransportsimulator.mcinterface.IWrapperEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * MTS 每 tick 都会把载具的 motion 写进乘客的速度（updateRider），
 * 高速下车时玩家就带着这份速度被弹出去。下车瞬间清零乘客速度。
 * 只作用于客户端本地玩家，不改服务端权威位置。
 */
@Mixin(targets = "minecrafttransportsimulator.entities.components.AEntityB_Existing", remap = false)
public abstract class MtsDismountFixMixin {

    @Inject(method = "removeRider", at = @At("HEAD"), remap = false)
    private void etherperf$zeroRiderMotion(CallbackInfo ci) {
        AEntityB_Existing self = (AEntityB_Existing) (Object) this;
        IWrapperEntity rider = self.rider;
        if (rider != null && rider.isValid()) {
            rider.setVelocity(new Point3D(0, 0, 0));
        }
    }
}
