package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import hi.block.entity.CameraBlockEntity;
import hi.client.camera.CameraFeedRenderer;
import hi.client.camera.CameraFeedTextureManager.FeedTexture;
import hi.entity.FpvDroneEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 摄像头画面会通过 Veil 透视管线把世界再渲染一遍。Sable 子维度 + Iris 光影的组合下，
 * 这条路径偶尔会在 Iris 绑定 framebuffer 时抛
 * {@code GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT}，异常一路冒到主循环直接把客户端带崩。
 *
 * <p>在调用点捕获一次，通知 EtherPerf 关闭本局实时画面（保留最后一帧），让游戏继续跑。
 * 目标类来自 Create: The Air Wars，remap = false 保持方法名原样。
 */
@Mixin(targets = "hi.client.camera.CameraFeedTextureManager", remap = false)
public abstract class CameraFeedGuardMixin {

    @Redirect(method = "renderRequestedFeeds", at = @At(value = "INVOKE",
            target = "Lhi/client/camera/CameraFeedRenderer;render(Lhi/client/camera/CameraFeedTextureManager$FeedTexture;Lhi/block/entity/CameraBlockEntity;)V"),
            remap = false, require = 0)
    private static void etherperf$guardCameraBlockFeed(FeedTexture texture, CameraBlockEntity camera) {
        try {
            CameraFeedRenderer.render(texture, camera);
        } catch (Throwable failure) {
            EtherPerf.onCameraFeedFailure(failure);
        } finally {
            EtherPerf.restoreAfterCameraFeed();
        }
    }

    @Redirect(method = "renderRequestedFeeds", at = @At(value = "INVOKE",
            target = "Lhi/client/camera/CameraFeedRenderer;render(Lhi/client/camera/CameraFeedTextureManager$FeedTexture;Lhi/entity/FpvDroneEntity;)V"),
            remap = false, require = 0)
    private static void etherperf$guardDroneFeed(FeedTexture texture, FpvDroneEntity drone) {
        try {
            CameraFeedRenderer.render(texture, drone);
        } catch (Throwable failure) {
            EtherPerf.onCameraFeedFailure(failure);
        } finally {
            EtherPerf.restoreAfterCameraFeed();
        }
    }
}
