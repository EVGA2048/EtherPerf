# EtherPerf

ES2 客户端性能修补合集。针对 Arclight 1.21.1 整合包里实际出现的卡顿点做的定向裁剪，
不是通用 FPS 模组；所有功能都可以在 `config/etherperf.properties` 或游戏内命令里单独关掉。

## 功能

| 功能 | 说明 |
|---|---|
| `feedrender` | Air Wars 摄像头监视器整帧重绘占用大量渲染线程时间，默认关闭（保留最后一帧） |
| `mtscull` | MTS 车辆渲染距离 / 背后裁剪（MTS 的 `clientTrackingRange` 是 512 区块） |
| `mtstick` | 远处 MTS 实体的完整物理 tick 裁剪 |
| `mtsdetail` | 远超距离的 MTS 仪表盘和 3D 文字不再绘制 |
| `mtshybrid` | MTS `renderingMode=2` 下，超大网格改走缓存 VBO，避免每帧重建 |
| `mtsshadow` | 默认跳过 Iris shadow pass 里的 MTS 车辆（实测占机场约 28% 帧时间） |
| `wakescull` | Wakes × Sable 子维度水面扫描距离裁剪 |
| `xaeromap` | Xaero 世界地图渲染线程更新节流（默认每 4 帧） |
| `mtsmode` | 运行时切换 MTS `renderingMode`（1=缓存，2=合批） |
| `mtsstats` | 输出上一段间隙内最大 MTS 网格 float 数，用于校准 `mtshybrid` |
| MCEF | 本地 CEF 库完整时跳过启动时的 checksum 联网，避免卡 `Downloading Checksum 0%` |
| GL 调试 | 关闭 OpenGL debug 回调与 Voxy 日志刷屏 |
| 下车速度 | MTS 下车时清零继承速度，避免高速载具把玩家肘飞 |
| 摄像头容错 | 摄像头画面渲染抛异常时自动关闭本局实时画面，避免客户端崩溃 |
| Sable 区块卸载 | 忽略已移除子维度 plot 的 ForgetLevelChunk，避免重生时被踢出 |
| 创造标签页 | 阻止 Flight Control 把标签页插到 Redstone Blocks 前，保持原版分页 |
| MCEF 多平台 | 按当前系统检查 CEF 平台目录，Linux 首次启动会自动下载对应库 |

## 命令

```
/etherperf
/etherperf status
/etherperf feedrender on|off|status
/etherperf mtscull <blocks>
/etherperf mtstick <blocks>
/etherperf mtsdetail <blocks>
/etherperf mtshybrid <floats>
/etherperf mtsshadow on|off|status
/etherperf mtsmode <0|1|2>
/etherperf mtsstats
/etherperf wakescull <blocks>
/etherperf xaeromap <frames>
```

## 构建

需要 Java 21。`libs/` 下的 MTS / Sable / Sable Companion jar 是 `compileOnly` 依赖，
不随仓库分发，需要自行放入（版本见 `build.gradle`）。

```bash
./gradlew build
```

产物在 `build/libs/etherperf-*.jar`，客户端 `mods/` 即可。

## 兼容性

- 客户端模组，服务端不需要安装
- MTS / Wakes / Sable / Xaero / Iris / MCEF 均为可选：对应类不存在时 mixin 不会生效
- Iris shadow pass 检测通过反射调用 Iris API，不把 Iris 变成硬依赖
