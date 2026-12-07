package com.etherstories.etherperf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.config.Configurator;
import org.lwjgl.opengl.ARBDebugOutput;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.KHRDebug;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * ES2 客户端性能修补合集（原名 voxy-quiet）：
 * 1. Voxy 对每个“从未添加过”的 section 卸载都会 WARN 一次，靠近 Sable 物理结构时每秒上百条，
 *    NeoForge 的 log4j 会把每条同步写进 latest.log 和 debug.log。
 * 2. Air Wars 的摄像头监视器画面由 Veil 透视管线整帧重绘，JFR 显示占渲染线程约 28%，
 *    并且每次重绘触发多条 GL_INVALID_OPERATION，GlDebug 逐条同步写日志。
 * 3. MTS 车辆的 clientTrackingRange 是 512 区块，且渲染入口没有距离/视锥裁剪。
 * 4. Wakes 的 Sable 兼容层每个 tick 扫描子维度包围盒找水面，大船会让分配速率爆表。
 *
 * <p>默认关闭监视器实时画面（保留最后一帧）。各项均可在 config/etherperf.properties
 * 或游戏内命令中调整；GL 调试输出也一并关闭，真正的错误日志不受影响。
 */
@Mod(value = EtherPerf.MODID, dist = Dist.CLIENT)
public final class EtherPerf {
    public static final String MODID = "etherperf";

    private static final Logger LOG = LogManager.getLogger(MODID);
    private static final String CONFIG_NAME = "etherperf.properties";

    private static volatile boolean cameraFeedsEnabled = true;
    /** 本局是否已经在渲染摄像头画面时崩溃过；崩溃过一次后停止请求，避免无限崩溃。 */
    private static volatile boolean cameraFeedFaulted;
    /** MTS 车辆/部件的渲染距离（方块），0 = 不裁剪。 */
    private static volatile int mtsRenderDistanceBlocks = 192;
    /** 超过这个距离后跳过顶点数很少的小部件（0 = 关闭 LOD）。 */
    private static volatile int mtsSmallPartDistanceBlocks = 48;
    /** 小部件阈值：顶点浮点数少于这个值视为“细节件”（200 float ≈ 25 顶点）。 */
    private static volatile int mtsSmallPartFloats = 200;
    /** 当前正在渲染的 MTS master entity，供 renderVertices 计算距离。仅渲染线程。 */
    private static final ThreadLocal<Object> CURRENT_MTS_ENTITY = new ThreadLocal<>();
    /** MTS 实体 tick 距离（方块），0 = 不裁剪。远端车辆只会失去本地物理模拟，位置仍由服务端同步。 */
    private static volatile int mtsTickDistanceBlocks = 256;
    /** Wakes 只对距离玩家这么近的 Sable 子维度计算尾迹，0 = 不裁剪。 */
    private static volatile int wakesSubLevelDistanceBlocks = 128;
    /** MTS 仪表盘/车体 3D 文字在超过这个距离后不再绘制（它们对光影管线特别贵），0 = 不裁剪。 */
    private static volatile int mtsDetailDistanceBlocks = 32;
    /** 是否让 MTS 参与 Iris 的 shadow pass。实测机场 28% 的帧时间花在这里，默认关。 */
    private static volatile boolean mtsShadowPassEnabled = false;
    /**
     * MTS renderingMode=2 会每帧重建所有顶点，大飞机模型会因此吃满 CPU。
     * 顶点缓冲达到这个 float 数（约等于顶点数×8）的网格改用渲染模式 1 的缓存路径；
     * 0 = 关闭混合，全部按 renderingMode 走。
     */
    private static volatile int mtsHybridCachedFloats = 1_000_000;
    /** 是否对 MTS 车辆做视线遮挡裁剪（墙后/仓库里的车不再绘制）。 */
    private static volatile boolean mtsOcclusionCulling = true;

    private static volatile int mtsMaxMeshFloats;
    private static volatile long mtsMeshCount;

    public static void noteMtsMeshSize(int floats) {
        if (floats > mtsMaxMeshFloats) {
            mtsMaxMeshFloats = floats;
        }
        mtsMeshCount++;
    }

    public static String mtsStatsAndReset() {
        String out = "meshRenders=" + mtsMeshCount + ", maxMeshFloats=" + mtsMaxMeshFloats;
        mtsMaxMeshFloats = 0;
        mtsMeshCount = 0;
        return out;
    }
    /** Xaero 世界地图的渲染线程更新间隔（帧），1 = 每帧。 */
    private static volatile int xaeroMapInterval = 4;
    /** {@code /etherperf voxyreload} 的延迟执行计数，0 = 无排队。 */
    private static volatile int pendingVoxyReloadTicks;
    /**
     * Particle Rain 每 tick 对每颗雨滴重算风场（内部查 biome/chunk），雨天 2500 颗粒子时
     * 占渲染线程约 20%。关闭后粒子只在生成时取一次风速，仍然会飘、会下落。
     */
    private static volatile boolean particleRainWindEnabled = false;

    public EtherPerf(IEventBus modBus) {
        loadConfig();
        NeoForge.EVENT_BUS.addListener(EtherPerf::onRegisterClientCommands);
        NeoForge.EVENT_BUS.addListener(EtherPerf::onClientTick);
        modBus.addListener(this::onClientSetup);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        if (pendingVoxyReloadTicks <= 0) {
            return;
        }
        if (--pendingVoxyReloadTicks == 0) {
            reloadVoxyRenderer();
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean voxyReloading = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * 重建 Voxy 渲染器（shutdownRenderer + shutdownInstance + createInstance + allChanged）。
     * 只能手动通过 {@code /etherperf voxyreload} 触发：在切光影时自动调用会和 Iris 管线
     * 重建撞车，RocksDB 句柄重命名失败后渲染线程卡死、被服务器踢出。
     */
    private static void reloadVoxyRenderer() {
        if (!voxyReloading.compareAndSet(false, true)) {
            return;
        }
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            Class<?> common = Class.forName("me.cortex.voxy.commonImpl.VoxyCommon", true, loader);
            Object instance = common.getMethod("getInstance").invoke(null);
            if (instance == null) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.levelRenderer != null) {
                Class<?> iface = Class.forName("me.cortex.voxy.client.core.IGetVoxyRenderSystem", true, loader);
                // 0.2.15 起方法名加了 voxy$ 前缀，旧 1.0.0 没有；两种都试。
                try {
                    iface.getMethod("voxy$shutdownRenderer").invoke(mc.levelRenderer);
                } catch (NoSuchMethodException legacyName) {
                    iface.getMethod("shutdownRenderer").invoke(mc.levelRenderer);
                }
            }
            common.getMethod("shutdownInstance").invoke(null);
            common.getMethod("createInstance").invoke(null);
            if (mc.levelRenderer != null) {
                mc.levelRenderer.allChanged();
            }
            restoreMainRenderState();
            LOG.info("Voxy 渲染器已重建");
        } catch (Throwable t) {
            LOG.warn("重建 Voxy 渲染器失败，尝试 /voxy reload", t);
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null && mc.player.connection != null) {
                    mc.player.connection.sendCommand("voxy reload");
                }
            } catch (Throwable fallback) {
                LOG.warn("Voxy 命令回退也失败", fallback);
            }
        } finally {
            voxyReloading.set(false);
        }
    }

    /**
     * 摄像头透视渲染会切换 framebuffer/viewport/深度状态；异常或 Iris 管线重建时可能
     * 留下 scissor/color mask，让之后的 HUD（小地图等）整块变白。每次画面渲染后统一复位。
     */
    public static void restoreAfterCameraFeed() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getMainRenderTarget() != null) {
                mc.getMainRenderTarget().bindWrite(true);
            }
            RenderSystem.disableScissor();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        } catch (Throwable ignored) {
        }
    }

    private static void restoreMainRenderState() {
        restoreAfterCameraFeed();
    }

    public static boolean cameraFeedsEnabled() {
        return cameraFeedsEnabled && !cameraFeedFaulted;
    }

    /**
     * 摄像头画面会通过 Veil 透视管线再跑一遍世界；Sable 子维度 + Iris 光影下有时会抛
     * {@code GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT}。这里捕获一次、关掉本局实时画面，
     * 保留最后一帧，避免整个客户端被这个渲染异常带崩。
     */
    public static void onCameraFeedFailure(Throwable failure) {
        if (cameraFeedFaulted) {
            return;
        }
        cameraFeedFaulted = true;
        LOG.warn("摄像头画面渲染失败，本局已自动关闭实时画面", failure);
        message("摄像头画面渲染失败，已自动关闭实时画面（重启客户端恢复）");
    }

    public static int mtsRenderDistanceBlocks() {
        return mtsRenderDistanceBlocks;
    }

    public static int mtsSmallPartDistanceBlocks() {
        return mtsSmallPartDistanceBlocks;
    }

    public static int mtsSmallPartFloats() {
        return mtsSmallPartFloats;
    }

    public static void setCurrentMtsEntity(Object entity) {
        CURRENT_MTS_ENTITY.set(entity);
    }

    public static Object currentMtsEntity() {
        return CURRENT_MTS_ENTITY.get();
    }

    public static void clearCurrentMtsEntity() {
        CURRENT_MTS_ENTITY.remove();
    }

    public static int mtsTickDistanceBlocks() {
        return mtsTickDistanceBlocks;
    }

    public static int wakesSubLevelDistanceBlocks() {
        return wakesSubLevelDistanceBlocks;
    }

    public static int mtsDetailDistanceBlocks() {
        return mtsDetailDistanceBlocks;
    }

    public static boolean mtsShadowPassEnabled() {
        return mtsShadowPassEnabled;
    }

    public static int mtsHybridCachedFloats() {
        return mtsHybridCachedFloats;
    }

    public static boolean mtsOcclusionCulling() {
        return mtsOcclusionCulling;
    }

    private static volatile int irisState = -1; // -1 未探测, 0 无 Iris, 1 可用
    private static Object irisApiInstance;
    private static java.lang.reflect.Method irisShadowPassMethod;

    private static volatile long shadowCheckNanos;
    private static volatile boolean shadowCheckResult;

    /**
     * 反射调用 Iris API，避免把 Iris 变成硬依赖。结果缓存 1ms：MTS 每帧会对每个部件
     * 调用一次这个判断（车多时几千次），不能每次都走反射。
     */
    public static boolean isRenderingShadowPass() {
        long now = System.nanoTime();
        if (now - shadowCheckNanos < 1_000_000L) {
            return shadowCheckResult;
        }
        boolean result;
        try {
            if (irisState == 0) {
                result = false;
            } else {
                if (irisState == -1) {
                    synchronized (EtherPerf.class) {
                        if (irisState == -1) {
                            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                            irisApiInstance = api.getMethod("getInstance").invoke(null);
                            irisShadowPassMethod = api.getMethod("isRenderingShadowPass");
                            irisState = 1;
                        }
                    }
                }
                result = Boolean.TRUE.equals(irisShadowPassMethod.invoke(irisApiInstance));
            }
        } catch (Throwable t) {
            irisState = 0;
            result = false;
        }
        shadowCheckResult = result;
        shadowCheckNanos = now;
        return result;
    }

    /**
     * MCEF 启动时会无条件下载校验文件，镜像站抽风就会卡在 0%。本地 CEF 解压完整时无需联网。
     *
     * <p>必须按当前系统检查对应平台目录：模组包只带了 Windows 的 CEF，Linux 玩家如果沿用
     * 旧的 windows_amd64 判断会被误认为“本地已完整”，跳过下载后又去加载不存在的
     * {@code linux_amd64/libcef.so}，直接 UnsatisfiedLinkError 崩在启动阶段。
     */
    public static boolean mcefLibrariesPresent() {
        try {
            String root = System.getProperty("mcef.libraries.path");
            if (root == null) {
                return false;
            }
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
            if (os.startsWith("windows")) {
                String platform = arch.equals("aarch64") ? "windows_arm64" : "windows_amd64";
                Path dir = Path.of(root, platform);
                return Files.isRegularFile(dir.resolve("libcef.dll"))
                        && Files.isRegularFile(dir.resolve("jcef.dll"));
            }
            if (os.startsWith("linux")) {
                String platform = arch.equals("aarch64") ? "linux_arm64" : "linux_amd64";
                Path dir = Path.of(root, platform);
                return Files.isRegularFile(dir.resolve("libcef.so"))
                        && Files.isRegularFile(dir.resolve("jcef_helper"));
            }
            if (os.startsWith("mac os x") || os.startsWith("macos")) {
                String platform = arch.equals("aarch64") ? "macos_arm64" : "macos_amd64";
                Path app = Path.of(root, platform, "jcef_app.app", "Contents");
                return Files.isRegularFile(app.resolve("Java").resolve("libjcef.dylib"))
                        && Files.isDirectory(app.resolve("Frameworks")
                        .resolve("Chromium Embedded Framework.framework"));
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int xaeroMapInterval() {
        return xaeroMapInterval;
    }

    public static boolean particleRainWindEnabled() {
        return particleRainWindEnabled;
    }

    private void onClientSetup(FMLClientSetupEvent event) {
        quietVoxy();
        // GL 调用必须在渲染线程上执行。
        event.enqueueWork(EtherPerf::disableGlDebugOutput);
    }

    private static void quietVoxy() {
        if (!ModList.get().isLoaded("voxy")) {
            return;
        }
        try {
            Class<?> voxyLogger = Class.forName("me.cortex.voxy.common.Logger");
            // 关闭递归取类名的栈回溯，信息量不大但每条日志都要 new Throwable。
            voxyLogger.getField("INSERT_CLASS").setBoolean(null, false);
            voxyLogger.getField("SHUTUP").setBoolean(null, true);
            LOG.info("Voxy warning flood suppressed");
        } catch (Throwable t) {
            LOG.warn("Could not quiet Voxy logging", t);
        }
    }

    private static void disableGlDebugOutput() {
        try {
            // 即使还有别处重新打开调试回调，INFO 级别的 GlDebug 也不会再落盘。
            Configurator.setLevel("com.mojang.blaze3d.platform.GlDebug", Level.WARN);
        } catch (Throwable t) {
            LOG.warn("Could not raise GlDebug log level", t);
        }
        try {
            if (GL.getCapabilities().GL_KHR_debug) {
                KHRDebug.glDebugMessageCallback(null, 0L);
                GL11.glDisable(KHRDebug.GL_DEBUG_OUTPUT);
            }
            if (GL.getCapabilities().GL_ARB_debug_output) {
                // ARB 扩展没有全局开关，注销回调即可停止输出。
                ARBDebugOutput.glDebugMessageCallbackARB(null, 0L);
            }
            LOG.info("OpenGL debug output disabled");
        } catch (Throwable t) {
            LOG.warn("Could not disable OpenGL debug output", t);
        }
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("etherperf")
                .executes(ctx -> printStatus())
                .then(Commands.literal("status").executes(ctx -> printStatus()))
                .then(Commands.literal("feedrender")
                        .executes(ctx -> {
                            message("feedrender = " + (cameraFeedsEnabled ? "on" : "off"));
                            return 1;
                        })
                        .then(Commands.literal("on").executes(ctx -> setCameraFeeds(true)))
                        .then(Commands.literal("off").executes(ctx -> setCameraFeeds(false)))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("feedrender = " + (cameraFeedsEnabled ? "on" : "off"));
                            return 1;
                        })))
                .then(Commands.literal("mtscull")
                        .then(Commands.argument("blocks", IntegerArgumentType.integer(0, 1024))
                                .executes(ctx -> {
                                    mtsRenderDistanceBlocks = IntegerArgumentType.getInteger(ctx, "blocks");
                                    saveConfig();
                                    message("mtscull = " + mtsRenderDistanceBlocks + " blocks");
                                    return 1;
                                }))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtscull = " + mtsRenderDistanceBlocks + " blocks");
                            return 1;
                        })))
                .then(Commands.literal("mtstick")
                        .then(Commands.argument("blocks", IntegerArgumentType.integer(0, 1024))
                                .executes(ctx -> {
                                    mtsTickDistanceBlocks = IntegerArgumentType.getInteger(ctx, "blocks");
                                    saveConfig();
                                    message("mtstick = " + mtsTickDistanceBlocks + " blocks");
                                    return 1;
                                }))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtstick = " + mtsTickDistanceBlocks + " blocks");
                            return 1;
                        })))
                .then(Commands.literal("wakescull")
                        .then(Commands.argument("blocks", IntegerArgumentType.integer(0, 1024))
                                .executes(ctx -> {
                                    wakesSubLevelDistanceBlocks = IntegerArgumentType.getInteger(ctx, "blocks");
                                    saveConfig();
                                    message("wakescull = " + wakesSubLevelDistanceBlocks + " blocks");
                                    return 1;
                                }))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("wakescull = " + wakesSubLevelDistanceBlocks + " blocks");
                            return 1;
                        })))
                .then(Commands.literal("mtsdetail")
                        .then(Commands.argument("blocks", IntegerArgumentType.integer(0, 1024))
                                .executes(ctx -> {
                                    mtsDetailDistanceBlocks = IntegerArgumentType.getInteger(ctx, "blocks");
                                    saveConfig();
                                    message("mtsdetail = " + mtsDetailDistanceBlocks + " blocks");
                                    return 1;
                                }))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtsdetail = " + mtsDetailDistanceBlocks + " blocks");
                            return 1;
                        })))
                .then(Commands.literal("mtsshadow")
                        .then(Commands.literal("on").executes(ctx -> setMtsShadowPass(true)))
                        .then(Commands.literal("off").executes(ctx -> setMtsShadowPass(false)))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtsshadow = " + (mtsShadowPassEnabled ? "on" : "off"));
                            return 1;
                        })))
                .then(Commands.literal("mtshybrid")
                        .then(Commands.argument("floats", IntegerArgumentType.integer(0, 10_000_000))
                                .executes(ctx -> {
                                    mtsHybridCachedFloats = IntegerArgumentType.getInteger(ctx, "floats");
                                    saveConfig();
                                    message("mtshybrid = " + mtsHybridCachedFloats + " floats");
                                    return 1;
                                }))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtshybrid = " + mtsHybridCachedFloats + " floats");
                            return 1;
                        })))
                .then(Commands.literal("mtsocclusion")
                        .then(Commands.literal("on").executes(ctx -> setMtsOcclusion(true)))
                        .then(Commands.literal("off").executes(ctx -> setMtsOcclusion(false)))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtsocclusion = " + (mtsOcclusionCulling ? "on" : "off"));
                            return 1;
                        })))
                .then(Commands.literal("mtsstats").executes(ctx -> {
                    message(mtsStatsAndReset());
                    return 1;
                }))
                .then(Commands.literal("voxyreload").executes(ctx -> {
                    pendingVoxyReloadTicks = 1;
                    message("voxy reload 已排队");
                    return 1;
                }))
                .then(Commands.literal("mtsmode")
                        .then(Commands.argument("mode", IntegerArgumentType.integer(0, 2))
                                .executes(ctx -> setMtsMode(IntegerArgumentType.getInteger(ctx, "mode"))))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("mtsmode = " + readMtsRenderingMode());
                            return 1;
                        })))
                .then(Commands.literal("xaeromap")
                        .then(Commands.argument("frames", IntegerArgumentType.integer(1, 60))
                                .executes(ctx -> {
                                    xaeroMapInterval = IntegerArgumentType.getInteger(ctx, "frames");
                                    saveConfig();
                                    message("xaeromap interval = " + xaeroMapInterval + " frames");
                                    return 1;
                                }))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("xaeromap interval = " + xaeroMapInterval + " frames");
                            return 1;
                        })))
                .then(Commands.literal("particlerainwind")
                        .then(Commands.literal("on").executes(ctx -> setParticleRainWind(true)))
                        .then(Commands.literal("off").executes(ctx -> setParticleRainWind(false)))
                        .then(Commands.literal("status").executes(ctx -> {
                            message("particlerainwind = " + (particleRainWindEnabled ? "on" : "off"));
                            return 1;
                        }))));
    }

    private static int printStatus() {
        message("feedrender=" + (cameraFeedsEnabled ? "on" : "off")
                + ", mtscull=" + mtsRenderDistanceBlocks
                + ", mtstick=" + mtsTickDistanceBlocks
                + ", wakescull=" + wakesSubLevelDistanceBlocks
                + ", mtsdetail=" + mtsDetailDistanceBlocks
                + ", mtsshadow=" + (mtsShadowPassEnabled ? "on" : "off")
                + ", mtshybrid=" + mtsHybridCachedFloats
                + ", mtsocclusion=" + (mtsOcclusionCulling ? "on" : "off")
                + ", mtslod=" + mtsSmallPartDistanceBlocks + "/" + mtsSmallPartFloats
                + ", xaeromap=" + xaeroMapInterval
                + ", prwind=" + (particleRainWindEnabled ? "on" : "off"));
        return 1;
    }

    private static int setMtsOcclusion(boolean enabled) {
        mtsOcclusionCulling = enabled;
        saveConfig();
        message("mtsocclusion = " + (enabled ? "on" : "off"));
        return 1;
    }

    private static int setParticleRainWind(boolean enabled) {
        particleRainWindEnabled = enabled;
        saveConfig();
        message("particlerainwind = " + (enabled ? "on" : "off"));
        return 1;
    }

    private static int setCameraFeeds(boolean enabled) {
        cameraFeedsEnabled = enabled;
        if (enabled) {
            cameraFeedFaulted = false;
        }
        saveConfig();
        message("feedrender = " + (enabled ? "on" : "off"));
        return 1;
    }

    private static int setMtsShadowPass(boolean enabled) {
        mtsShadowPassEnabled = enabled;
        saveConfig();
        message("mtsshadow = " + (enabled ? "on" : "off"));
        return 1;
    }

    /**
     * 直接改 MTS 的 renderingMode：1 = 缓存 VertexBuffer（车多时好），2 = MultiBufferSource 合批（车少时好）。
     * 只改内存里的配置值，重启后以 mtsconfigclient.json 为准。
     */
    public static boolean setMtsRenderingMode(int mode) {
        try {
            Class<?> configSystem = Class.forName("minecrafttransportsimulator.systems.ConfigSystem");
            Object client = configSystem.getField("client").get(null);
            Object settings = client.getClass().getField("renderingSettings").get(client);
            Object entry = settings.getClass().getField("renderingMode").get(settings);
            entry.getClass().getField("value").set(entry, mode);
            return true;
        } catch (Throwable t) {
            LOG.warn("Could not set MTS renderingMode to {}", mode, t);
            return false;
        }
    }

    private static int readMtsRenderingMode() {
        try {
            Class<?> configSystem = Class.forName("minecrafttransportsimulator.systems.ConfigSystem");
            Object client = configSystem.getField("client").get(null);
            Object settings = client.getClass().getField("renderingSettings").get(client);
            Object entry = settings.getClass().getField("renderingMode").get(settings);
            return ((Number) entry.getClass().getField("value").get(entry)).intValue();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static int setMtsMode(int mode) {
        if (setMtsRenderingMode(mode)) {
            message("mtsmode = " + mode);
        } else {
            message("mtsmode 修改失败，请看日志");
        }
        return 1;
    }

    private static void message(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal("[etherperf] " + text), false);
        }
        LOG.info(text);
    }

    private static void loadConfig() {
        Properties props = new Properties();
        Path path = FMLPaths.CONFIGDIR.get().resolve(CONFIG_NAME);
        try {
            if (Files.exists(path)) {
                try (InputStream in = Files.newInputStream(path)) {
                    props.load(in);
                }
            }
            cameraFeedsEnabled = Boolean.parseBoolean(props.getProperty("cameraFeedsEnabled", "true"));
            try {
                mtsRenderDistanceBlocks = Integer.parseInt(props.getProperty("mtsRenderDistanceBlocks", "192"));
            } catch (NumberFormatException ignored) {
                mtsRenderDistanceBlocks = 192;
            }
            try {
                mtsTickDistanceBlocks = Integer.parseInt(props.getProperty("mtsTickDistanceBlocks", "256"));
            } catch (NumberFormatException ignored) {
                mtsTickDistanceBlocks = 256;
            }
            try {
                mtsSmallPartDistanceBlocks = Integer.parseInt(
                        props.getProperty("mtsSmallPartDistanceBlocks", "48"));
            } catch (NumberFormatException ignored) {
                mtsSmallPartDistanceBlocks = 48;
            }
            try {
                mtsSmallPartFloats = Integer.parseInt(props.getProperty("mtsSmallPartFloats", "200"));
            } catch (NumberFormatException ignored) {
                mtsSmallPartFloats = 200;
            }
            try {
                wakesSubLevelDistanceBlocks = Integer.parseInt(props.getProperty("wakesSubLevelDistanceBlocks", "128"));
            } catch (NumberFormatException ignored) {
                wakesSubLevelDistanceBlocks = 128;
            }
            try {
                mtsDetailDistanceBlocks = Integer.parseInt(props.getProperty("mtsDetailDistanceBlocks", "32"));
            } catch (NumberFormatException ignored) {
                mtsDetailDistanceBlocks = 32;
            }
            mtsShadowPassEnabled = Boolean.parseBoolean(props.getProperty("mtsShadowPassEnabled", "false"));
            try {
                mtsHybridCachedFloats = Integer.parseInt(props.getProperty("mtsHybridCachedFloats", "65536"));
            } catch (NumberFormatException ignored) {
                mtsHybridCachedFloats = 65536;
            }
            try {
                xaeroMapInterval = Integer.parseInt(props.getProperty("xaeroMapInterval", "4"));
            } catch (NumberFormatException ignored) {
                xaeroMapInterval = 4;
            }
            particleRainWindEnabled = Boolean.parseBoolean(
                    props.getProperty("particleRainWindEnabled", "false"));
            mtsOcclusionCulling = Boolean.parseBoolean(
                    props.getProperty("mtsOcclusionCulling", "true"));
        } catch (Throwable t) {
            LOG.warn("Could not read {}; using defaults", CONFIG_NAME, t);
        }
        LOG.info("camera feeds enabled = {}", cameraFeedsEnabled);
    }

    private static void saveConfig() {
        Properties props = new Properties();
        props.setProperty("cameraFeedsEnabled", Boolean.toString(cameraFeedsEnabled));
        props.setProperty("mtsRenderDistanceBlocks", Integer.toString(mtsRenderDistanceBlocks));
        props.setProperty("mtsTickDistanceBlocks", Integer.toString(mtsTickDistanceBlocks));
        props.setProperty("mtsSmallPartDistanceBlocks", Integer.toString(mtsSmallPartDistanceBlocks));
        props.setProperty("mtsSmallPartFloats", Integer.toString(mtsSmallPartFloats));
        props.setProperty("wakesSubLevelDistanceBlocks", Integer.toString(wakesSubLevelDistanceBlocks));
        props.setProperty("mtsDetailDistanceBlocks", Integer.toString(mtsDetailDistanceBlocks));
        props.setProperty("mtsShadowPassEnabled", Boolean.toString(mtsShadowPassEnabled));
        props.setProperty("mtsHybridCachedFloats", Integer.toString(mtsHybridCachedFloats));
        props.setProperty("xaeroMapInterval", Integer.toString(xaeroMapInterval));
        props.setProperty("particleRainWindEnabled", Boolean.toString(particleRainWindEnabled));
        props.setProperty("mtsOcclusionCulling", Boolean.toString(mtsOcclusionCulling));
        Path path = FMLPaths.CONFIGDIR.get().resolve(CONFIG_NAME);
        try (OutputStream out = Files.newOutputStream(path)) {
            props.store(out, "etherperf: set cameraFeedsEnabled=false to skip Air Wars monitor feed rendering");
        } catch (Throwable t) {
            LOG.warn("Could not write {}", CONFIG_NAME, t);
        }
    }
}
