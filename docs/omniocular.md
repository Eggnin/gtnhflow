# 内置 OmniOcular 预计产出

把准星放在运行中的 GT 设备上。若当前回包给出了这批将产出的物品或流体，WAILA 在已有内容后列出名称、件数或 mB。停机、移开准星、目标替换、切换世界或证据过期时停止展示。显示的数量不能拿来扣库存或认定已收货。

## 安装和兼容

- Flow 内置 GT 预计产出功能，位于 [platform-perception](../modules/platform-perception/README.md)。启用或停用自动合成插件都不影响它。需要整合包的 WAILA，无需为此另装 OmniOcular 或复制 XML。
- 已安装独立版 `OmniOcular` 或 `OmniOcularUnofficial` 时，显示交给独立版，Flow 仍解析已经收到的回包。本机 GTNH 2.9.2 实例有独立版 v1.7.2，未改动实例。
- 只移植了 GT 机器预计产出提示。没有移植独立模组身份、脚本引擎、任意 XML 脚本执行、服务端发包、实体提示和其他模组脚本。需要社区彩色脚本或服务器要求安装同版本独立模组时，仍按该服务器的要求安装。Flow 不代替独立模组的联网握手。

## 读取依据

参考 [CCYF78 的 GTNH 脚本库](https://github.com/CCYF78/GTNH_OmniOcular) 的字段用法，核对本机 GT5U 5.09.54.277 与 WAILA 1.19.36 的字节码。脚本库中的 JS 和 XML 未打入 Flow。单人和多人都只使用已收到的回包。服务器不提供相应字段时，客户端无法推断该批将产生的物品。

| 来源 | 物品 | 流体 |
| --- | --- | --- |
| GT 单方块原生回包 | `outputRecipeItemsN` | `outputRecipeFluid` |
| GT 多方块原生回包 | `outputItemLength`、`outputItemStackN`、`outputItemCountN` | `outputFluidLength`、`outputFluidNameN`、`outputFluidCountN` |
| 附加保存字段 | `mOutputItemN` 和可选长度 | `mOutputFluid` 或 `mOutputFluidsN` 和可选长度 |

多方块用独立的整型数量字段，避免大堆数量在字节字段中回绕。每种输出只选一个来源。读取物品编号、元数据、数量、流体注册名和是否含标签，名称由本机注册表解析。含标签的物品可能只显示基础名，分开列出，不按同名合并。只复制指定字段，不读取背包列表、聊天、自定义名称或完整物品标签。

WAILA 客户端方块提示适配自 [OmniOcular-Unofficial 1.7.2 的 TileEntityHandler](https://github.com/luomolhx/OmniOcular-Unofficial/blob/4eb95ee248bad90341874513d0b528fe3e2b7ded/src/main/java/me/exz/omniocular/waila/TileEntityHandler.java)。[许可](../modules/platform-perception/src/main/resources/META-INF/gtnhflow/omniocular/LICENSE.txt)与[改动说明](../modules/platform-perception/src/main/resources/META-INF/gtnhflow/omniocular/NOTICE.txt)随开发包一起发布。

## 实机复核清单

1. 在获准使用的测试实例中，分别看两台相邻且同型号的运行设备，再看停机设备。核对产物、数量、流体单位与切换后的提示。独立版存在时检查没有两份提示。
2. 手动打开普通电力单机，分别观察物品输入格、输出格、背包格的操作。退出世界后查看本地 `logs/gtnhflow/world-sessions/<本轮>/observation.md`。新增的布局统计与原版开窗统计分开。
3. 若需复核槽号与消息先后，按同一轮次查 `timeline.jsonl` 的 `WINDOW_LAYOUT_OBSERVED`、`WINDOW_CLICK_OBSERVED`、`SLOT_UPDATE_OBSERVED` 和 `TRANSACTION_OBSERVED`。未核实窗口或布局变更时查 `WINDOW_LAYOUT_UNAVAILABLE`。这些观察不会接管玩家窗口，不会解除 G06 对未验证传输的拒绝。
