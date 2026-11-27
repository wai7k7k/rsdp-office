## 2026-11-26 项目清单六列与放大布局修正

- 清单模板每行包含商品、需求、复用、净采购、单价和小计六项，Grid 列定义由五列补齐为六列，避免小计被自动排入下一行商品区域。
- 商品单元格增加 `min-width:0` 和长名称/variantId 断行约束，数量及金额列禁止换行；保留 `720px` 表格最小宽度和容器横向滚动作为窄屏兜底。
- 引导流按中央容器宽度调整页头、标题操作区、方案摘要和底部按钮，不再只依赖整页媒体查询。

验证：`pnpm build` 通过；本机 Edge 执行 `pnpm e2e:meeting-wizard` 通过。新增 1100px 窄视口六列同行、单元格顺序、金额换行和文本断行断言，并人工核查普通及窄视口截图。

## 2026-11-26 未落图向导的空间变化恢复

- 原因：旧向导只保存过布局候选或选择，`applied_canvas_revision` 仍为空，画布上没有本次向导家具；恢复时却把空间指纹变化统一判为 `INVALID`，出现“当前空间需要重新核对”的死路。
- 修复：创建/恢复向导时，若空间指纹变化且尚未落图，保留答案和需求，删除未应用的旧布局候选与选品草稿，清空旧布局选择，并以当前空间指纹和画布版本继续；不写画布、不删除其他家具。已落图向导仍返回 `SPACE_CHANGED`，不自动重绑。
- 并发保护：重绑更新同时校验向导 `revision` 和 `applied_canvas_revision IS NULL`，冲突时返回 409，事务回滚。

验证：`mvn -f backend/pom.xml "-Dtest=OfficeMeetingWizardServiceTest" test` 通过，11 项、0 失败；覆盖未落图草稿恢复、答案/需求保留、旧候选清理以及已落图方案仍阻断。与布局服务测试合并执行共 29 项，其中两个既有布局命名断言失败（`guidedLayoutNamesUseActualTableRotation`、`guidedRoundLayoutNameDoesNotClaimHorizontal`），本次未修改对应命名代码，未标记该组合测试通过。未执行真实 PostgreSQL 与运行中服务回归。
## 2026-11-26 浏览器放大与侧栏滚动修正

- 决策卡改用 CSS 容器查询，按中央画布实际宽度切换选项和需求核对布局；窄中央区域将参考图与表单改为上下单栏，不再因整页媒体查询未触发而挤成逐字竖排。
- 自动布局右侧设置统一为单一纵向滚动区，入口卡、功能模块、组合方案和生成按钮均可达；单模块与组合面板通过 `externalScroll` 复用外部滚动，产品选型和款式推荐保持原内部滚动。
- 布局侧栏宽度改为 320～360px 自适应，为放大后的中央内容让出空间。

验证：`pnpm build` 通过；使用本机 Edge 执行 `pnpm e2e:meeting-wizard` 通过，新增 1100px 窄视口断言及截图，覆盖决策卡单栏和自动布局滚动。`e2e:layout-planning`、`e2e:auto-layout` 在既有本地草稿 `state()` 读取 null 处中断，未标记通过；该读取不属于本次布局断言。

# WIZARD-001 会议空间向导与项目清单闭环

## 2026-11-26 图文映射修正

状态：已在 `fix/meeting-wizard-image-mapping` 接入用户确认的 V1.3 PDF 图文映射，未新增沙发接待、培训组合桌等决策树选项。

- `scripts/meeting-wizard/v1.3/asset-map.json` 保存 285 张已确认图卡及源 PDF SHA-256，是图文语义基准。
- `build_meeting_wizard_presentations.py` 改为按“来源页 + 选项标题 + 参考编号/布局示意”唯一查找图片，再根据已确认的 `sourceImageName` 提取 PDF 原始嵌入图并以 WebP Q95 输出；不再使用 `pypdf` 的图片枚举序号，也不再把小区域页面截图放大，兼顾对应正确性和原图清晰度。
- 当前决策树 121 处 `imageKey` 引用唯一对应 74 张图片；原 `p027-2/3/4` 等错位关系已替换为 `p027-card02-b01`、`p027-card03-c01`、`p027-card04-m01` 等确认资产。
- `scripts/validate_meeting_wizard_assets.py` 会校验所有引用、确认状态、图片文件和旧资产残留，防止重新生成时再次错序。
- 前端 E2E 增加小型会议室使用方式图片 URL 断言，并实际检查所有向导图片加载完成。

验证结果：

| 验证 | 结果 |
|---|---|
| 资产映射校验 | 121 处引用匹配 74 张用户确认图片，通过；输出尺寸与 `sourcePixelSize` 原图尺寸一致 |
| `MeetingWizardRuleServiceTest` | 11 项通过，包含微型/中型使用方式正确图片断言 |
| 完整 Java 回归 | 409 项，0 失败、1 错误、10 跳过；错误为既有 `RenderProductReferencesTest` 效果图商品图片缺失，与本次修改无关 |
| 前端生产构建 | `pnpm build` 通过；保留现有 Node 版本、重复导入和大包警告 |
| 会议向导 E2E | 使用本机 Edge 执行 `pnpm e2e:meeting-wizard`，通过；截图人工核对小型使用方式四张图正确 |
| 差异检查 | `git diff --check` 通过 |

未执行：真实数据库、真实 RSDP 目录和生产业务验收；本次不改业务规则或后端接口。

状态：标准会议空间已完成“决策卡 → 需求核对 → 布局候选 → 分组选品 → 清单预览 → 最终确认”前后端闭环。Java 405 项测试通过（10 项外部条件测试跳过），前端生产构建、会议向导 E2E 和既有工作流 E2E 通过。真实 PostgreSQL 迁移、真实 RSDP 商品目录及生产业务验收尚未执行。

更新日期：2026-11-25  
分支：`feature/meeting-wizard-phase1`（改动仍在工作区，不代表已提交或部署）

## 一、目标与边界

本任务保留原有自由设计，新增规则化向导。最新实施口径为：

```text
识别会议空间 → 判定面积档 → 图文决策卡 → 需求核对
→ 生成最多 3 套真实可行布局 → 向导内选择布局
→ 按家具组分批选择真实商品 → 项目清单预览
→ 最后确认一次 → 同一事务写正式画布与 office_cart
```

- 布局候选、布局选择、翻商品批次和选品均只读写向导草稿，不修改正式画布。
- 用户中途退出后可恢复答案、布局与选品；正式画布保持原样。
- 最终确认才绑定商品、写画布、重建本空间购物车行并把向导置为 `COMPLETED`。
- 不把 V1.3 图块编号当 SKU，不擅自缩减人数、通道或硬条件。
- 项目清单不等于报价确认，不绕过现有报价权限。
- 培训多工况、沙发接待、大型及以上分支不在本期范围。

## 二、规则来源与分支

来源：`会议空间决策卡_V1.3_横向决策树.xlsx` 的「横向决策树」「分档索引」「跨卡规则」。

版本化资源位于 `backend/src/main/resources/office/meeting-wizard/v1.3/`：

- `decision-tree.json`：节点、选项、分支与效果；
- `quantity-rules.json`：角色和数量规则；
- `layout-templates.json`：主桌、座椅、旁听家具的毫米预留图块；
- `card-presentations.json`：问题、说明、来源页与图片追溯。

当前只包含原表实际存在的 10 条分支：微型圆桌/视频/高桌，小型圆桌/正式/视频/高桌，中型正式/视频/高桌。V1.3 分档索引没有中型圆桌，本任务未擅自新增。

## 三、后端模块与调用链路

```mermaid
flowchart LR
    C[OfficeMeetingWizardController] --> S[OfficeMeetingWizardService]
    C --> G[OfficeMeetingWizardGuidedService]
    S --> R[MeetingWizardRuleService]
    S --> P[MeetingWizardLayoutPlanner]
    G --> R
    G --> P
    G --> M[OfficeFurnitureRelevance + OfficeProductMatching]
    P --> V[OfficeLayoutValidationPolicy]
    S --> DB[(office_meeting_wizard)]
    G --> L[(office_meeting_wizard_layout)]
    G --> D[(office_meeting_wizard_selection)]
    G -->|仅 confirm| CV[(office_canvas + office_cart)]
```

- `MeetingWizardRuleService`：服务端决定下一节点；修改旧答案时清理不兼容下游答案；计算人数、复用、采购范围和净新增。
- `MeetingWizardSpaceSupport`：按真实多边形面积分档，计算空间指纹和 SHA-256。
- `MeetingWizardLayoutPlanner`：按需求生成桌椅与旁听预留，尝试 0/90/180/270° 及不同落位点；优先输出不同方向，再补不同区域，不用相邻毫米位移凑候选。
- `OfficeMeetingWizardGuidedService`：候选草稿、真实商品过滤、游标分页、选品、整案校验和最终原子提交。
- 所有写操作使用既有楼层 advisory transaction lock；向导更新均使用 `wizard_id + revision` 条件更新，冲突返回 409。

## 四、接口

基础路径：`/api/v1/office/floors/{floorId}/spaces/{zoneId}/meeting-wizard`

| 方法与路径 | 行为 | 写正式画布 |
|---|---|---|
| `POST /` | 校验权限、复核状态和真实空间；创建或恢复向导 | 否 |
| `GET /` | 返回当前/历史卡片、答案、需求、指纹、可用动作和问题 | 否 |
| `PUT /answers/{nodeId}` | 校验 revision 与节点可达性，服务端计算下一节点 | 否 |
| `PUT /review` | 保存核对输入并计算角色需求、复用和净新增 | 否 |
| `POST /layout/candidates` | 仅按空间与几何约束生成、校验并保存最多 3 套候选，不读取商品库 | 否 |
| `GET /layout/candidates` | 恢复候选集合 | 否 |
| `PUT /layout/selection` | 选择布局；换布局时保留硬约束指纹仍兼容的选品 | 否 |
| `GET /groups` | 从选中布局、需求和选品草稿计算分组进度 | 否 |
| `POST /groups/{groupId}/candidates` | 每批最多 6 款，返回游标、过滤统计和排除原因 | 否 |
| `PUT /groups/{groupId}/selection` | 回读真实变体并重新校验，保存或替换该组草稿 | 否 |
| `DELETE /groups/{groupId}/selection` | 清除该组选择，保留为待确认必需项 | 否 |
| `POST /validation` | 回读商品并校验空间、需求、数量、预算和交期，生成清单预览 | 否 |
| `POST /confirm` | 锁内重验后一次写画布、购物车并完成向导 | 是 |

旧 `/layout/legacy` 与 `/groups/legacy` 直写路由已下线；当前前端主链路不再执行“生成后立即返回画布”。进入向导、生成和重新生成候选只读取当前 `canvasRevision + schemeToken`，不会调用正式画布 `PUT`。

二次进入向导并修改需求时，只要本空间存在向导生成的家具，需求核对页就直接提供“替换向导布局并重新生成”，不再要求全部家具属于同一个向导 ID。`REPLACE_WIZARD_LAYOUT` 在候选规划和最终确认中只移除本空间的向导家具，手工家具及其他空间保留；旧布局在新一轮最终确认前不会丢失。替换本空间全部家具仍使用独立的 `REPLACE_ZONE` 明确操作。

## 五、候选与商品规则

### 布局候选

- 所有候选必须通过真实空间、布置区、障碍、通道和重叠校验。
- 每次最多展示 3 套；只有一套合理方案时只展示一套。
- 候选记录包含家具对象、主桌预留尺寸、席位/旁听席、复用与净采购摘要、空间特征和商品可配状态。
- 布局候选只由空间、障碍、通道、重叠和需求数量决定，不读取商品库。商品库为空或没有适配商品时仍保留布局草稿；选品阶段返回空候选与排除原因，必需组未选品时最终确认继续阻断。
- `layoutInputFingerprint` 绑定规则、空间、答案与需求；`layoutFingerprint` 只绑定家具 ID、角色和几何，不绑定后续 SKU。

### 商品候选与分页

- 先检查真实宽深，再检查家具角色/品类，最后检查商品是否适合预留图块；当前不以尺寸相符替代品类正确。
- 预留位置、宽深和旋转不因选品而变化；不静默移动其他家具。
- 排序为适配得分、产品 ID、变体 ID；游标绑定约束指纹、目录指纹和偏移量。
- 更换布局、修改需求或目录变化会使旧游标失效；最后一批返回上一批后，仍可通过已缓存批次再次向下一批翻页。
- 已完成向导如果修改或清除选品，会重新进入 `SELECTING`、清空完成时间并退休旧方案确认，不允许草稿与正式清单分叉。
- 过期空间或需求不能恢复旧候选；读取候选也会重新核对空间和输入指纹。
- `excludedByReason` 分别统计 `DIMENSION_MISSING`、`ROLE_MISMATCH`、`FOOTPRINT_NOT_FIT`、`HARD_BUDGET_EXCEEDED` 和布局约束缺失。
- 没有候选时返回具体原因和回退方向，不自动放宽硬条件凑足 6 款。

### 预算与交期

- 硬预算参与候选和选择校验；最终确认以最新商品、全部已选组和服务端数量重新计算。
- 软预算超额只产生 `WARNING`，允许用户决定是否继续。
- 硬预算下存在待报价商品时不能确认，因为无法证明未超预算。
- 无硬预算时，缺价行保留为“待报价”，不会按 0 元计算。
- 当前商品 DTO 没有可靠交期和安装周期；填写最迟交付日期后返回 `DELIVERY_DATA_MISSING` 并阻断确认，不伪造满足交期。

## 六、数据与最终事务

新增表：

- `office_meeting_wizard`：答案、规范化需求、规则版本、空间/布局指纹、revision、选中的布局和完成状态；
- `office_meeting_wizard_layout`：候选家具对象、摘要、输入/布局指纹和排序；
- `office_meeting_wizard_selection`：每组真实变体草稿、展示快照和约束指纹。

两份迁移 `20261125_meeting_wizard.sql`、`20261125_meeting_wizard_guided.sql` 已在 `SchemaInitializer` 注册；同等幂等 DDL 也已包含在 `db/schema.sql`。`floor_id + zone_id` 唯一，楼层删除级联清理。

`POST /confirm` 在事务内依次完成：

1. 权限检查与楼层锁；
2. 校验向导 revision、空间、规则、选中布局和必需组；
3. 回读最新商品变体并重新执行尺寸、预算和交期校验；
4. 在最新画布上按明确保存的 `ERROR/REPLACE_ZONE` 策略合并布局；
5. 复用 `OfficeLayoutValidationPolicy` 对合并结果做最终落位校验；
6. 写画布、为 `PURCHASE` 模块建立确定性购物车行，复用/排除模块不制造采购行；只删除被替换家具明确关联的旧购物车行，保留独立手工行；
7. 商品绑定使用确认时回读并复核通过的当前变体快照，不写选品时的旧价格或旧尺寸；
8. 标记 `COMPLETED` 并返回清单与最新画布。

旁听条桌的 `requiredCount` 仍表示桌位人数，但候选数量、金额和购物车按实际桌模块数计算；例如 4 个桌位生成并采购 2 张双人条桌。复用/不采购模块可以保留在正式方案中，但必须由服务端匹配已完成向导、已应用画布修订及持久化布局中的同一模块，不能通过普通画布请求伪造 `allocation` 绕过商品校验。

任一步失败整体回滚。已完成的相同画布重复确认直接返回当前结果，不重复添加家具。

## 七、前端组成

- `MeetingWizardEntryCard.vue`：创建/恢复、阶段进度、继续选品和查看清单；
- `MeetingWizardPanel.vue`：图文决策、历史回退、409 恢复、需求核对和已有家具替换确认；
- `MeetingWizardGuidedFlow.vue`：布局卡片、分组分批选品、暂不确定、清单预览和最终确认；
- `MeetingWizardLayoutPreview.vue`：只读 SVG，显示真实空间轮廓、启用的布置区、障碍和家具预留。

向导通过 `#meeting-wizard-workspace` 覆盖中央画布，不挤压侧栏。引导流组件使用 Nuxt 实际注册名 `OfficeCanvasMeetingWizardGuidedFlow` / `OfficeCanvasMeetingWizardLayoutPreview`，并显式恢复覆盖层 `pointer-events:auto`。

本轮修复了三处实际阻断：候选响应不再按旧画布结果读取；补齐子目录组件注册前缀；补齐引导流指针事件。E2E mock 同时修正汇总变量错误，并增加异步响应等待，避免把旧批次误判为新批次。

## 八、验证记录（本轮实际执行）

| 验证 | 环境/命令 | 结果 |
|---|---|---|
| Java 编译与专项 | Temurin JDK 21；5 个 MeetingWizard 测试类及方案购物车校验 | 44 项通过，0 失败、0 错误 |
| 完整 Java 回归 | `mvn -f backend/pom.xml test` | 405 项通过，0 失败、0 错误、10 跳过 |
| 前端生产构建 | 独立 Linux 临时副本，`pnpm build` | 通过；未修改项目现有 Windows `node_modules` |
| 会议向导 E2E | Chromium，`pnpm e2e:meeting-wizard` | 通过；覆盖候选/重新生成不写画布、向导阶段画布 PUT 为 0、两批往返、暂不确定阻断、最终确认、7 个家具、二次修改需求一键替换及空间失效 |
| 既有工作流 E2E | Chromium，`pnpm e2e:workflows` | 通过；导航、筛选、分页、只读详情、重试和响应式无回归 |
| 截图人工核查 | `frontend/.tmp/meeting-wizard/` | 已查看布局卡、待确认清单和最终画布；一桌六椅与数量一致 |

10 项跳过为需要外部数据库等条件的测试。未设置 `RSDP_TEST_POSTGRES_URL`，因此不声称完成真实 PostgreSQL 迁移验证。E2E 商品和画布服务使用 mock，不等同于真实 RSDP 业务验收。

## 九、剩余限制与下一步

1. 在隔离 PostgreSQL 中执行重复迁移、JSONB 读写、revision 冲突和事务回滚验证。
2. 使用真实 RSDP 目录做端到端试点，核对商品角色、尺寸、价格和目录可见性。
3. 桌脚、拉椅、结构标签、交期和安装周期等字段未齐备前，继续按“待核/阻断”处理，不生成虚假适配理由。
4. 楼层级通用整案确认与多个活动向导的联合校验尚未实施；其他通用选品/购物车入口与向导约束的统一委托仍需单独设计和评审。
5. 中型圆桌需产品确认资料差异后再扩展；培训多工况及 W11/W12 不在本期。
