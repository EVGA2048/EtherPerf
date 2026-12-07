package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import com.mojang.blaze3d.systems.RenderSystem;
import minecrafttransportsimulator.baseclasses.BoundingBox;
import minecrafttransportsimulator.entities.components.AEntityB_Existing;
import minecrafttransportsimulator.entities.components.AEntityF_Multipart;
import minecrafttransportsimulator.entities.instances.APart;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.WeakHashMap;

/**
 * MTS 把所有车辆注册为 clientTrackingRange = 512 区块，而
 * {@code InterfaceRender.doRenderCall} 会遍历 renderableEntities 逐个 render，
 * 既不做距离/视锥裁剪，也不做遮挡判断——只要实体在客户端列表里，每帧都会提交绘制。
 *
 * <p>注意 MTS 的每个 APart（车轮、车门、机翼……）也是独立的 AEntityC_Renderable，
 * 因此裁剪必须按“整车”统一判断：用 APart.masterEntity 作为 key，一辆车要么整辆
 * 渲染、要么整辆跳过，否则会出现车辆逐渐解体。
 *
 * <p>判定结果按 master 缓存 60ms，避免每帧为几千个部件重复算视锥/射线。
 */
@Mixin(targets = "minecrafttransportsimulator.entities.components.AEntityC_Renderable", remap = false)
public abstract class MtsRenderCullMixin {

    private static final long CACHE_NANOS = 60_000_000L;
    /**
     * master entity -> {检查时间 nanoTime, 是否可见 0/1}。仅渲染线程访问。
     * 注意不能用自定义嵌套类：mixin 包里的类禁止被目标类直接引用。
     */
    private static final WeakHashMap<Object, long[]> CULL_CACHE = new WeakHashMap<>();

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
        Object anchor = masterOf(self);
        long now = System.nanoTime();
        long[] state = CULL_CACHE.get(anchor);
        if (state == null || now - state[0] > CACHE_NANOS) {
            state = compute(mc, anchor, limit, EtherPerf.mtsOcclusionCulling());
            CULL_CACHE.put(anchor, state);
        }
        if (state[1] == 0L) {
            ci.cancel();
            return;
        }
        // 供 InterfaceRender.renderVertices 做距离 LOD 时取整车距离。
        EtherPerf.setCurrentMtsEntity(anchor);
    }

    @Inject(method = "render", at = @At("TAIL"), remap = false)
    private void etherperf$afterRender(boolean inVehicle, float partialTicks, CallbackInfo ci) {
        EtherPerf.clearCurrentMtsEntity();
    }

    /** 部件取其 master（整车），整车取自身。 */
    private static Object masterOf(AEntityB_Existing self) {
        AEntityB_Existing anchor = self;
        if (self instanceof APart part) {
            AEntityF_Multipart<?> master = part.masterEntity;
            int guard = 0;
            while (master instanceof APart parent && parent.masterEntity != null && guard++ < 4) {
                master = parent.masterEntity;
            }
            if (master != null) {
                anchor = master;
            }
        }
        return anchor;
    }

    /** @return {检查时间 nanoTime, 是否可见 0/1} */
    private static long[] compute(Minecraft mc, Object anchorObj, int limit, boolean occlusion) {
        long[] state = new long[]{System.nanoTime(), 1L};
        if (!(anchorObj instanceof AEntityB_Existing anchor) || anchor.position == null) {
            return state;
        }
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        double dx = anchor.position.x - cam.x;
        double dy = anchor.position.y - cam.y;
        double dz = anchor.position.z - cam.z;
        double dist2 = dx * dx + dy * dy + dz * dz;
        if (dist2 > (double) limit * limit) {
            state[1] = 0L;
            return state;
        }
        double dist = Math.sqrt(dist2);
        // 近处的车不裁：包围箱不一定覆盖机翼/挂车，避免贴脸时闪没。
        if (dist < 12.0) {
            return state;
        }
        // 背后裁剪（最便宜）。
        org.joml.Vector3f look = mc.gameRenderer.getMainCamera().getLookVector();
        double dot = dx * look.x() + dy * look.y() + dz * look.z();
        if (dot < -0.2 * dist) {
            state[1] = 0L;
            return state;
        }
        double[] bounds = bounds(anchor);
        // 视锥裁剪：doRenderCall 连视锥都不算，侧后方看不见的车也在画。
        if (!isInFrustum(mc, cam, bounds)) {
            state[1] = 0L;
            return state;
        }
        // 遮挡裁剪：墙后/仓库里的车照样在画，这里用一次方块射线判断。
        if (occlusion && isOccluded(mc, anchor, cam, bounds, dist)) {
            state[1] = 0L;
        }
        return state;
    }

    /** @return {centerX, centerY, centerZ, radius}，带余量避免包围箱偏小。 */
    private static double[] bounds(AEntityB_Existing anchor) {
        BoundingBox box = anchor.boundingBox;
        if (box != null && box.globalCenter != null) {
            double r = Math.max(4.0,
                    Math.max(box.widthRadius, Math.max(box.heightRadius, box.depthRadius)) + 3.0);
            return new double[]{box.globalCenter.x, box.globalCenter.y, box.globalCenter.z, r};
        }
        return new double[]{anchor.position.x, anchor.position.y, anchor.position.z, 8.0};
    }

    private static boolean isInFrustum(Minecraft mc, Vec3 cam, double[] b) {
        try {
            // 注意 Frustum 构造器在 1.21.1 的参数顺序是 (modelView, projection)，
            // 内部按 projection * modelView 计算。之前传反了，导致视锥朝向错误
            // （正前方不渲染、侧后方反而渲染，向南/向北表现不同）。
            Camera camera = mc.gameRenderer.getMainCamera();
            org.joml.Quaternionf viewRotation = camera.rotation().conjugate(new org.joml.Quaternionf());
            org.joml.Matrix4f view = new org.joml.Matrix4f().rotation(viewRotation);
            Frustum frustum = new Frustum(view, RenderSystem.getProjectionMatrix());
            frustum.prepare(cam.x, cam.y, cam.z);
            return frustum.isVisible(new AABB(
                    b[0] - b[3], b[1] - b[3], b[2] - b[3],
                    b[0] + b[3], b[1] + b[3], b[2] + b[3]));
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isOccluded(Minecraft mc, AEntityB_Existing anchor, Vec3 cam,
                                      double[] b, double dist) {
        try {
            if (mc.player != null) {
                Vec3 target = new Vec3(b[0], b[1], b[2]);
                BlockHitResult hit = mc.level.clip(new ClipContext(cam, target,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
                if (hit.getType() == HitResult.Type.BLOCK) {
                    double hitDist = cam.distanceTo(hit.getLocation());
                    // 只有明显早于车体位置、且是不透明方块时才认为被挡住。
                    if (hitDist < dist - b[3] - 1.5) {
                        BlockState state = mc.level.getBlockState(hit.getBlockPos());
                        return state.isSolidRender(mc.level, hit.getBlockPos());
                    }
                }
            }
        } catch (Throwable ignored) {
            // fall through
        }
        return false;
    }
}
