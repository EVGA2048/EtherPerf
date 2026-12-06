package com.etherstories.etherperf.mixin;

import com.etherstories.etherperf.EtherPerf;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import minecrafttransportsimulator.rendering.RenderableData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * renderingMode=2 走 MultiBufferSource 合批，但代价是每帧把所有顶点重新塞进 BufferBuilder：
 * 机场十几辆小车很划算，单架大飞机时会变成 fillExtendedData + glBufferSubData 的灾难。
 *
 * <p>这里做混合：顶点缓冲超过 mtsHybridCachedFloats 个 float 的大网格，强制走模式 1 的
 * 缓存 VertexBuffer 路径（一网格一次 draw，不重建）；小网格继续合批。两边取长。
 */
@Mixin(targets = "mcinterface1211.InterfaceRender", remap = false)
public abstract class MtsHybridRenderModeMixin {

    @ModifyExpressionValue(
            method = "renderVertices",
            at = @At(value = "INVOKE", target = "Ljava/lang/Integer;intValue()I"),
            remap = false)
    private int etherperf$useCachedPathForLargeMeshes(int original, RenderableData data, boolean changed) {
        if (data == null || data.vertexObject == null || data.vertexObject.vertices == null) {
            return original;
        }
        // limit() 才是真实顶点数据长度；capacity() 是分配大小，可能远大于实际数据，
        // 用它会导致几乎所有网格都被误判成大网格、全部走缓存路径。
        int floats = data.vertexObject.vertices.limit();
        EtherPerf.noteMtsMeshSize(floats);
        int threshold = EtherPerf.mtsHybridCachedFloats();
        if (original == 2 && threshold > 0 && floats >= threshold) {
            return 0;
        }
        return original;
    }
}
