# 数据采集平台 V1.2 — Phase2 前端体验方案

> 输出人：前端体验工程师 颜可心 ｜ 阶段：Phase 2 专项设计
> 依据：《数据采集平台需求规格说明书 V1.2》、Phase1 总体架构方案（梁承宇）、Phase1 场景定义与 MVP 范围（许可研）
> 范围声明：本文只做前端体验与工程落地设计（信息架构 / 页面 / 交互 / 组件 / 状态 / 接口对接 / 权限呈现 / 性能 / 无障碍），不重复总体架构、不写用户故事、不写后端实现与表结构。不确定处以【待确认】标注，不编造。
> 技术硬约束（沿用 Phase1 决策，不推翻）：Vue3 + Vite + Element Plus + Pinia；配置双视图用 Monaco Editor；Monaco 按需加载、独立 chunk；2-3 人全栈小队。

---

## 1. 一句话前端定位与设计原则

**定位**：以 `demand_id` 为主线、把"需求—任务—结果—审批"串成一条可视可溯链路的**企业内采集控制台**——一屏看清状态、一步到位配置、全程合规可感；让 8 类角色各就各位（Right Role, Right View, Right Data），把后端的"松耦合"翻译成前端的"强关联导航"。

**设计原则（按优先级）**：

1. **角色优先（Role-First）**：菜单、按钮、数据三处权限呈现由同一份权限模型驱动，登录即"看到自己该看的"，不做全员同款工作台。
2. **主线可视（Traceability by Design）**：任何页面都能看到 `demand_id`，并能一键跳转到上游需求、下游任务与结果、旁支审批与审计；trace_id / batch_no / exec_type 在详情中可查。
3. **状态诚实（Honest States）**：正常 / 空 / 加载 / 错误 / 无权限五态全覆盖，长任务（调试 / 导出 / AI）必须给进度与中断重试，绝不"转圈到底"。
4. **默认合规（Compliant by Default）**：脱敏展示、导出审批提示、授权门禁提示前置到用户操作路径中，而非藏在设置里。
5. **小队可维护（Lean Frontend）**：优先 Element Plus 原生能力 + 少量自建业务组件，避免过度抽象与重型依赖；Monaco / DAG 等重资产严格按需加载。
6. **双视图单源（Single Source of Truth）**：接口配置的 `config_json` 是唯一数据源，表单与配置文本只是它的两种投影，任何时刻以它为准（对应 PRD 4.12.3 / 硬指标 ≤200ms）。

---

## 2. 信息架构：菜单 / 导航结构与站点地图

### 2.1 导航框架

采用「顶部栏 + 左侧模块菜单 + 内容区」的经典控制台布局（Element Plus `el-container`）：

- **顶部栏**：产品标识、全局搜索（按 demand_id / job_id / source_id 精确跳转）、待办铃铛（待我审批 / 告警待认领角标）、帮助与文档入口、用户头像下拉（个人中心 / 切换角色视图【若允许用户多角色，待确认】/ 退出）。
- **左侧菜单**：按"工作台 → 业务主线 → 治理与合规 → 系统"分组，支持折叠；菜单项由权限模型动态生成（见第 8 章），无权限项不渲染。
- **内容区**：面包屑 + 页面标题 + 操作区 + 主内容；详情页右上角固定"关联对象"快捷跳转区（需求 / 任务 / 结果 / 审批 / 审计）。

### 2.2 一级模块与路由分组

| 分组 | 一级模块 | 路由前缀 | 覆盖 FR | 主要角色 | 迭代 |
|------|---------|---------|--------|---------|------|
| 工作台 | 我的工作台 / 我的待办 | `/dashboard` | FR-04/11 | 全部 | 迭代一 |
| 业务主线 | 采集需求 | `/demand` | FR-01 | 需求提交者 / 审核人 | 迭代一 |
| 业务主线 | 数据源管理 | `/source` | FR-07 | 系统管理员 | 迭代一 |
| 业务主线 | 任务调度 | `/job` | FR-03 | 采集执行者 | 迭代一 |
| 业务主线 | 采集结果 | `/result` | FR-02 | 数据查看者 / 采集执行者 | 迭代一 |
| 业务主线 | 审批中心 | `/approval` | FR-11 | 审核人 / 合规管理员 | 迭代一 |
| 增强采集 | 自动化采集 | `/automation` | FR-12 | 脚本开发者 | 迭代四 |
| 治理 | 质量与治理 | `/governance` | FR-09 | 数据治理员 | 迭代二 |
| 运维 | 监控告警 | `/monitor` | FR-10 | 采集执行者 / 管理员 | 迭代二 |
| 合规 | 合规与安全 | `/compliance` | FR-08 | 数据合规管理员 | 迭代一（最小集） |
| 系统 | 权限管理 | `/system` | FR-04 | 系统管理员 | 迭代一 |
| 系统 | AI 智能体 | `/agent` | FR-05 | 需求提交者 / 采集执行者 | 迭代三 |

> 迭代节奏对齐 Phase1：迭代一 MVP 只上线"工作台 + 需求 + 数据源 + 任务 + 结果 + 审批 + 合规最小集 + 权限管理"；质量治理、监控告警、AI、自动化采集按迭代二/三/四逐批使能。前端通过功能开关（feature flag，见第 8 章）控制菜单显隐，代码可提前落地但默认关闭。

### 2.3 按角色的菜单可见性矩阵

图例：● 完整（读写/管理）｜○ 只读/受限｜— 不可见

| 一级模块 | 系统管理员 | 需求提交者 | 需求审核人 | 采集执行者 | 数据治理员 | 数据合规管理员 | 数据查看者 | 脚本开发者 |
|---------|:---:|:---:|:---:|:---:|:---:|:---:|:---:|:---:|
| 工作台 | ● | ● | ● | ● | ● | ● | ● | ● |
| 采集需求 | ● | ●（本人登记） | ●（审核） | ○ | ○ | ○ | ○（已生效） | ○（本人） |
| 数据源管理 | ● | ○（查看） | ○ | ○ | ○ | ○ | — | ○（查看） |
| 任务调度 | ● | — | — | ● | ○ | ○ | — | ○（本人脚本关联） |
| 采集结果 | ● | ○（本人结果） | ○ | ●（含导出） | ○ | ○ | ●（授权范围） | ○（本人配置关联） |
| 审批中心 | ● | ○（我的申请） | ●（待我审批） | ○ | — | ●（合规审批） | ○ | ○（提交记录） |
| 自动化采集 | ● | — | — | ○ | — | — | — | ● |
| 质量与治理 | ● | — | — | ○ | ● | ○ | — | ○ |
| 监控告警 | ● | — | — | ● | ○ | ○ | — | ○（调试状态） |
| 合规与安全 | ● | — | — | — | ○ | ● | — | — |
| 权限管理 | ● | — | — | — | — | — | — | — |
| AI 智能体 | ● | ●（智能解析） | — | ●（脚本确认） | — | — | — | — |

> 该矩阵是权限模型的前端投影，与 PRD 4.4.3 角色权限矩阵一致；最终以【待确认】实际岗位与角色映射为准（见第 13 章）。

### 2.4 站点地图（层级清单）

```
/dashboard                              工作台（按角色定制卡片）
  /dashboard/todo                       我的待办（审核/审批/告警）
/demand                                 需求中心
  /demand/list                          需求列表（我的需求/全部需求 Tab）
  /demand/create                        需求登记（step 表单）
  /demand/:id                           需求详情（概览/字段清单/关联任务/结果/版本/流转记录）
  /demand/:id/edit                      需求编辑（触发新版本）
  /demand/audit                         需求审核列表
  /demand/audit/:id                     审核详情（含授权依据/合规校验结果）
/source                                 数据源管理
  /source/list                          数据源列表（健康态标签）
  /source/create                        数据源注册（含连通性测试）
  /source/:id                           数据源详情（配置/授权登记/频率约束/凭据轮换）
/job                                    任务调度
  /job/list                             任务列表（状态筛选）
  /job/create                           任务配置（关联 demand_id / Cron / 重试 / 并发 / DAG）
  /job/:id                              任务详情（配置 + 执行历史）
  /job/:id/exec/:traceId                执行详情（日志 / trace_id / 结果跳板）
  /job/monitor                          执行监控（状态看板 + 日志检索）
/result                                 采集结果
  /result/query                         结果查询与导出（表格 + 筛选 + 导出申请）
  /result/mapping                       字段映射配置（字段映射编辑器）
  /result/schema                        结果表管理
/approval                               审批中心
  /approval/todo                        待我审批
  /approval/records                     审批记录
  /approval/flow                        流程配置（管理员）
/automation                             自动化采集（迭代四）
  /automation/script                    脚本列表（我的脚本）
  /automation/script/:id/edit           脚本编辑器（Monaco）
  /automation/api-config                接口配置列表
  /automation/api-config/:id/edit       接口双视图配置器（Monaco + 表单）
  /automation/:id/debug                 调试记录与结果预览
/governance                             质量与治理（迭代二）
  /governance/quality-rule              质量规则
  /governance/board                     质量治理看板
  /governance/metadata                  元数据资产
  /governance/lineage                   血缘视图
/monitor                                监控告警（迭代二）
  /monitor/board                        运行看板
  /monitor/alert-rule                   告警规则
  /monitor/alert-record                 告警记录（认领/关闭）
  /monitor/logs                         日志中心
/compliance                             合规与安全（迭代一最小集）
  /compliance/classify                  分类分级
  /compliance/desensitize               脱敏规则
  /compliance/audit                     审计日志
/system                                 系统管理
  /system/user                          用户管理
  /system/role                          角色与权限
  /system/config                        全局配置 / feature flag
/agent                                  AI 智能体（迭代三）
  /agent/parse                          需求智能解析（流式）
  /agent/trace                          执行轨迹与回放
```

---

## 3. 页面清单与关键页面设计

### 3.1 页面清单（页面地图）

| 页面 | 路由 | 职责 | 访问权限（角色） | 核心元素 | 来源 |
|------|------|------|----------------|---------|------|
| 工作台 | `/dashboard` | 角色化概览与待办入口 | 全部 | 指标卡、待办列表、快捷入口、告警角标 | US-08-04 等 |
| 需求列表 | `/demand/list` | 检索与跟踪需求状态 | 提交者/审核人/执行者/查看者/管理员 | 组合筛选、状态标签、demand_id 列、行操作 | US-01-01/02 |
| 需求登记 | `/demand/create` | 分步表单登记需求 + 授权依据 | 需求提交者/管理员 | 分步表单、字段清单录入、授权登记、硬门禁提示 | US-01-01/03 |
| 需求详情 | `/demand/:id` | 需求全貌与关联对象跳转 | 相关角色（数据范围过滤） | 概览/字段/任务/结果/版本/流转 Tab、关联跳板 | US-01-02 |
| 需求审核 | `/demand/audit/:id` | 审核通过/驳回 + 授权与合规依据 | 需求审核人/管理员 | 授权依据卡、合规校验结果、审核意见、通过/驳回 | US-02-01/02 |
| 数据源列表 | `/source/list` | 数据源检索与健康态 | 管理员/各角色只读 | 类型/健康标签、标签筛选、连通性状态 | US-08-02 |
| 数据源注册/详情 | `/source/create`、`/source/:id` | 注册、连通性测试、授权登记、凭据轮换 | 系统管理员 | 连接表单、测试按钮、授权登记、频率约束 | US-08-02 |
| 任务配置 | `/job/create` | Cron/重试/并发/回调/DAG 配置 | 采集执行者/管理员 | Cron 配置器、参数表单、DAG 编排器、预览 | US-03-01/04 |
| 任务详情/执行监控 | `/job/:id`、`/job/monitor` | 状态监控、日志、失败重试 | 采集执行者/管理员 | 状态看板、执行历史表、日志抽屉、重试按钮 | US-03-02 |
| 执行详情 | `/job/:id/exec/:traceId` | 单次执行全链路与排障 | 采集执行者/管理员 | trace 时间线、日志、条数/耗时、结果跳板 | US-03-02/03 |
| 结果查询与导出 | `/result/query` | 按条件查询结果 + 导出申请 | 查看者/执行者/提交者/管理员 | 高级筛选、虚拟表格、脱敏单元格、导出按钮 | US-06-01 |
| 字段映射配置 | `/result/mapping` | 配置字段映射与校验规则 | 数据治理员/管理员 | 字段映射编辑器、JSONPath 提示、版本回滚 | US-04-01 |
| 审批中心 | `/approval/todo`、`/approval/records` | 审批待办与留痕 | 审核人/合规管理员/管理员 | 待办列表、审批卡、流程时间线、意见 | US-02/05-03、FR-11 |
| 脚本编辑器 | `/automation/script/:id/edit` | 编写/校验/调试/提交脚本 | 脚本开发者/管理员 | Monaco、依赖声明、参数化、调试预览、提交审批 | US-07-01/03/04 |
| 接口双视图配置器 | `/automation/api-config/:id/edit` | 表单/配置文本双向同步配置 | 脚本开发者/管理员 | 表单视图 + Monaco 配置视图 + 同步状态条 | US-07-02 |
| 质量治理看板 | `/governance/board` | 质量评分/趋势/异常 | 数据治理员/管理员 | 评分卡、趋势图、异常批次表 | US-04-02 |
| 监控看板 | `/monitor/board` | 成功率/耗时/健康度/告警 | 采集执行者/管理员/合规管理员 | 指标卡、趋势图、拓扑、告警列表 | US-08-04 |
| 权限角色 | `/system/role` | 角色与功能/数据权限维护 | 系统管理员 | 角色列表、权限树、数据范围配置 | US-08-01 |
| 审计日志 | `/compliance/audit` | 全链路操作留痕查询 | 合规管理员/管理员 | 组合筛选、日志表、对象下钻 | US-05-02 |
| 智能解析 | `/agent/parse` | 需求智能解析（流式）与人工确认 | 提交者/执行者/管理员 | 流式输出、要素清单、确认/采纳、重生成 | FR-05（迭代三） |

### 3.2 关键页面设计（布局骨架 + 核心交互 + 五态覆盖）

> 五态定义：**正常**=有数据可操作；**空**=无数据/首次进入；**加载**=请求进行中；**错误**=请求失败/校验失败；**无权限**=越权或数据范围外。所有页面统一状态组件（见第 5 章 `StateView`），以下逐页标注。

#### 3.2.1 需求登记页 `/demand/create`

```
┌──────────────────────────────────────────────────────────┐
│ 面包屑  采集需求 / 需求登记                 [保存草稿][提交审核] │
├──────────────────────────────────────────────────────────┤
│ Step 1 基本信息 ─ Step 2 数据源与授权 ─ Step 3 字段清单 ─ Step 4 确认│
├──────────────────────────────────────────────────────────┤
│ ① 基本信息：需求名称* / 优先级 / 责任人* / 业务口径说明          │
│ ② 数据源：source_id 下拉(带健康态) / source_type / 连接参数预览   │
│    ★ 授权登记：授权方式* / 授权依据*（硬门禁，未填禁提交）        │
│ ③ 字段清单：FieldListEditor 行内编辑 + 口径说明                 │
│ ④ 确认：信息汇总 + 合规提示 + 提交                              │
└──────────────────────────────────────────────────────────┘
```
- **核心交互**：分步表单，逐步校验；选数据源时实时展示健康态与授权依据，未授权数据源置灰并提示"请先登记授权依据"；提交审核触发硬门禁——授权字段缺失则阻断并定位到 Step 2；提交成功跳详情页并展示 demand_id 与"去创建任务"引导。
- **状态覆盖**：
  - 正常：表单可填，数据源下拉有数据。
  - 空：首次进入全空表单；字段清单空态提供"从模板导入 / 手动添加"。
  - 加载：数据源下拉加载中显示骨架；提交中按钮 loading + 防重复（request_id）。
  - 错误：字段校验错误就地红字；授权缺失顶部 alert；提交失败（40001/40901）保留表单内容并 toast 定位。
  - 无权限：非提交者/管理员路由守卫拦截，渲染 403 态。

#### 3.2.2 需求审核页 `/demand/audit/:id`

- **布局**：左侧"需求快照 + 字段清单（只读）"，右侧"授权依据卡 + 合规校验结果卡（绿/黄/红）+ 审核操作区（意见框 + 通过 / 驳回）"；底部"流转记录时间线"。
- **核心交互**：仅 `status=待审核` 可操作；缺授权依据时"通过"按钮禁用并给出原因（对齐 US-02-02 硬门禁）；驳回必填意见；操作需二次确认（防误操作）并写 audit_log。
- **状态覆盖**：正常=待审核可操作；空=无待审核需求（审核列表空态）；加载=详情骨架；错误=加载失败重试条、审核提交失败保留意见；无权限=非审核人 403。

#### 3.2.3 任务配置页 `/job/create`

```
┌──────────────────────────────────────────────────────────┐
│ 任务配置  关联需求* (demand_id 搜索选择)      [预览下次执行][保存] │
├──────────────────────────┬───────────────────────────────┤
│ 调度配置                  │ 依赖编排（DAG，Should）             │
│  · CronConfigurator       │  · DagEditor：拖拽节点 + 连线        │
│  · 下次 5 次执行预览       │  · 前置任务 depends_on 选择          │
│ 执行参数                  │ 回调与约束                          │
│  · 超时 / 重试次数 / 间隔  │  · notify_url / 并发上限 / 执行窗口   │
└──────────────────────────┴───────────────────────────────┘
```
- **核心交互**：先选已生效需求（未生效需求不可选，防止未审批先建任务）；Cron 配置器可视化 + 表达式双输入并实时预览未来 5 次执行时间；若需求 `exec_type=custom_script/api_config`，校验"已审批"门禁；保存写 request_id 幂等。
- **状态覆盖**：正常=可配；空=无可选需求时空态引导"先去登记需求"；加载=Cron 预览请求中；错误=Cron 非法表达式即时报错、保存失败保留全部配置；无权限=非执行者 403。

#### 3.2.4 执行监控页 `/job/monitor`

- **布局**：顶部状态统计卡（运行中/成功/失败/超时 + 今日成功率）；中部执行历史表（可按 job/demand/状态/时间筛选，行展开看日志摘要）；右侧/抽屉"日志详情 + trace 时间线"。
- **核心交互**：状态实时刷新（轮询 5-10s 或 WebSocket【待确认，见第 9 章】）；失败行提供"手动重试"按钮（二次确认 + request_id）；点击 trace_id 进入执行详情；长日志虚拟滚动 + 关键词高亮 + 下载。
- **状态覆盖**：正常=有执行记录；空=尚未执行，空态说明；加载=列表骨架 + 统计卡骨架；错误=刷新失败保留上次数据 + 重试提示；无权限=只读角色隐藏重试/操作按钮。

#### 3.2.5 结果查询与导出页 `/result/query`

- **布局**：左侧筛选面板（demand_id / 时间范围 / 状态 / 自定义字段条件）；右侧结果表格（列可配置、脱敏单元格、行详情抽屉）；顶部"导出"按钮（触发审批流程）。
- **核心交互**：服务端分页（page/page_size）保证 ≤2s P95；中等结果集启用虚拟滚动；导出走"申请 → 审批 → 生成 → 下载"异步流程（见第 9 章）；敏感字段由 `DesensitizedCell` 按后端下发的脱敏策略展示。
- **状态覆盖**：正常=有结果；空=无匹配结果，提示调整条件；加载=表格骨架 + 分页 loading；错误=查询失败（40001/40301）可重试、导出失败给出原因；无权限=数据范围外结果不可见、无导出按钮或导出被审批拦截。

#### 3.2.6 接口双视图配置器 `/automation/api-config/:id/edit`（迭代四，重点）

```
┌──────────────────────────────────────────────────────────────┐
│ 接口配置器  [表单视图 | 配置视图]  同步状态：● 已同步 / ⚠ 非法配置   │
├───────────────────────────────┬──────────────────────────────┤
│ 表单视图（FormRenderer）        │ 配置视图（Monaco: YAML/JSON）     │
│  请求方法 / URL 模板            │  request:                        │
│  Headers / 鉴权(credential_ref)│    method: GET                   │
│  分页 / 响应解析 / 超时重试      │    url_template: "{watermark}"  │
│  rate_limit / min_interval     │    ...                           │
├───────────────────────────────┴──────────────────────────────┤
│ 底部操作条：[校验] [调试(100条/60s)] [保存] [提交审批]             │
└──────────────────────────────────────────────────────────────┘
```
- **核心交互**：两视图并排或 Tab 切换，共享单一 `config_json`（存于本地 store）；表单改动 → 增量 patch → 重序列化到配置视图；配置文本改动 → 防抖（≤150ms）本地 parse + 校验 → 合法则回填表单、非法则 Monaco marker 高亮错误位置且**保留表单原状**并提示；同步状态条实时反馈"已同步 / 非法配置 / 同步中"。详见第 4.4 节。
- **状态覆盖**：正常=两视图一致可编辑；空=新建配置，表单空 + 配置视图给最小模板；加载=已有配置加载中骨架、Monaco 懒加载 loading；错误=非法配置高亮 + 定位、调试失败展示 error_msg、保存失败（40001/40901）保留内容；无权限=非脚本开发者/非本人配置 403。

#### 3.2.7 脚本编辑器 `/automation/script/:id/edit`（迭代四）

- **布局**：左侧 Monaco 编辑器（Python/JS 语法高亮）；右侧"依赖声明（requirements.txt/package.json）+ 入参声明（watermark/batch_no）+ 版本与哈希信息"；底部"语法校验 / 调试 / 保存 / 提交审批"。
- **核心交互**：Monaco 按语言懒加载（见第 9 章）；语法校验本地 + 后端双校；调试 60s 限时，进度/倒计时 + 结果预览抽屉（不入库）；保存计算 content_hash 与版本；未审批脚本不可创建正式任务。
- **状态覆盖**：正常=可编辑调试；空=新脚本给模板；加载=Monaco chunk 加载态 + 脚本加载骨架；错误=语法错误 marker、调试失败/超时展示错误与日志、非白名单拦截提示；无权限=非本人脚本只读或 403。

> 其余页面（数据源、字段映射、审批、质量看板、监控看板、权限角色、审计等）遵循统一五态规范：`StateView` 组件依据 `{loading, error, empty, forbidden}` 四标志渲染，业务页面只需提供正常态内容 + 空态文案 + 重试回调。

---

## 4. 关键交互流程

### 4.1 需求提交 → 审核（主链路起点）

```mermaid
sequenceDiagram
    participant U as 需求提交者
    participant F as 前端
    participant B as 后端/网关
    participant A as 需求审核人
    U->>F: 填写需求(Step1-4)+授权依据
    F->>F: 前端逐步校验(必填/格式)
    F->>F: 硬门禁校验:授权依据是否齐全
    alt 授权缺失
        F-->>U: 阻断提交,定位Step2并提示登记授权
    else 授权齐全
        F->>B: POST /api/v1/demand (request_id=UUID)
        B-->>F: {code:0,data:{demand_id,status:待审核}}
        F-->>U: 跳转详情页,展示demand_id+去建任务引导
        B-->>A: 待办铃铛角标+1
        A->>F: 打开审核页(授权依据+合规结果)
        alt 通过
            A->>F: 填意见→通过(二次确认)
            F->>B: 审核通过接口
            B-->>F: status=已生效
        else 驳回
            A->>F: 填驳回意见(必填)
            F->>B: 审核驳回接口
            B-->>U: status=已驳回,可修改重提(新版本)
        end
    end
```
**要点**：授权硬门禁前端先拦截（体验）+ 后端权威校验（安全）；写操作带 `request_id` 防重复提交；状态流转由后端返回驱动，前端不自行推断状态。

### 4.2 任务配置 → 监控

```
[采集执行者]
 ① 任务配置页选择"已生效"需求(未生效不可选)
 ② 配 Cron(可视化+表达式+预览5次)/超时/重试/并发/回调/(DAG依赖)
 ③ 保存(关联 demand_id) → 任务列表出现,状态=启用
 ④ 到点调度触发 → 执行监控页状态轮询刷新
 ⑤ 失败 → 行内"重试"(二次确认+request_id) → 超限进死信,告警角标
 ⑥ 点 trace_id → 执行详情(时间线+日志+结果跳板)
 ⑦ 结果入库 → 从执行详情一键跳"结果查询"并带 demand_id/batch_no 筛选
```
**要点**：监控态不靠前端猜——以 `/api/v1/job/{id}/status` 返回为准；轮询频率可配（默认 5-10s），页面隐藏时暂停轮询省资源。

### 4.3 自动化采集：脚本编写 → 调试 → 提交审批（迭代四）

```mermaid
sequenceDiagram
    participant D as 脚本开发者
    participant F as 前端
    participant B as 后端
    participant S as 沙箱
    participant A as 审核人/合规
    D->>F: Monaco编写脚本+依赖+入参
    F->>B: 语法校验(本地即时+后端权威)
    D->>F: 点击调试(100条/60s)
    F->>B: POST custom-script/{id}/debug
    B->>S: 禁外网沙箱试运行(倒计时)
    S-->>B: result_preview(仅预览不入库)
    B-->>F: 预览结果+耗时+exec_status
    F-->>D: 结果预览抽屉(可继续修改重试)
    alt 调试通过
        D->>F: 提交审批(二次确认)
        F->>B: POST automation/{id}/submit
        B-->>A: 待办+1(补全轻量需求/校验授权)
        A->>F: 审批通过(高危二次确认)
        B-->>F: status=已生效 → 可被采集执行者建定时任务
    end
```
**要点**：调试是长任务——前端提供倒计时 + 进度条 + 可中断（取消按钮）；结果"仅预览不入库"在 UI 明确标注，避免误解；未审批脚本前端强制不可建正式任务。

### 4.4 接口表单 / 配置视图双视图同步（核心难点）

**设计主轴**：`config_json`（Pinia 内 `apiConfigStore.config`）为唯一数据源，表单视图与 Monaco 视图都是它的**投影**，禁止各自持有独立状态。

```
          ┌───────────────────────────────────────────┐
          │        config_json（唯一数据源，Pinia）       │
          └───────┬───────────────────────┬───────────┘
                  │ 投影                   │ 投影
          formSchema 渲染           序列化为YAML/JSON文本
                  │                       │
            [表单视图]                 [Monaco 配置视图]
                  │ 表单改动               │ 文本改动
             patch 增量更新          debounce≤150ms + parse
                  └────────┬──────────────┘
                           ▼
                 写回 config_json → 反向刷新另一视图
```

**同步规则**：
1. **表单 → 配置**：表单控件 `change` → 对 `config_json` 做路径级 patch → 重新序列化 → 更新 Monaco model（用 `executeEdits` 增量更新，避免全量 setValue 造成光标跳动）。
2. **配置 → 表单**：Monaco `onDidChangeModelContent` → 防抖 150ms → 本地 `parse`（js-yaml / JSON.parse）→ 成功则校验结构（`form_schema_version` 兼容）→ 写回 `config_json` → 表单响应式回填；失败则不写回，仅设置 Monaco marker 高亮错误行 + 顶部"非法配置"提示 + **表单保持原值**。
3. **≤200ms 达成**：本地即时转换（不依赖网络）保证同步延迟；后端 `/api/v1/api-config/parse` 仅在"校验"和"保存"时做权威转换与定位，不作为实时同步路径。
4. **循环更新防护**：`syncing` 标志位 + 幂等 patch（值未变则不触发反向更新）。
5. **凭据安全**：`request.auth.credential_ref` 只填引用，前端不展示/不存明文密钥（对齐 PRD 4.12.3）。

**要点**：非法配置"高亮 + 保留表单"是本流程验收硬点（F-06 / AU-04），必须有自动化一致性测试覆盖。

---

## 5. 组件体系

### 5.1 分层（基于 Element Plus）

```
页面层 (views)          → 组合业务组件 + 基础组件，承载路由与权限
  └─ 业务组件 (components/business) → 跨页面复用，封装领域逻辑
       └─ 基础组件 (components/base) → 对 Element Plus 的轻封装 + 状态组件
            └─ Element Plus 原生组件
```

**命名规范**：基础组件 `Sd*`、业务组件 `Biz*`、布局 `Layout*`；统一自动导入（unplugin-vue-components），减少手动 import。

### 5.2 基础组件（对 Element Plus 的轻封装）

| 组件 | 职责 | 关键 Props |
|------|------|-----------|
| `SdStateView` | 统一五态渲染（loading/error/empty/forbidden） | `loading, error, empty, forbidden, emptyText, onRetry` |
| `SdPageHeader` | 面包屑 + 标题 + 操作区插槽 | `title, breadcrumb, actions` |
| `SdDescription` | 只读键值详情（基于 el-descriptions） | `items, column, size` |
| `SdStatusTag` | 状态标签（需求/任务/执行/脚本/健康统一映射） | `type, status, statusMap` |
| `SdFilterBar` | 可折叠组合筛选 + 重置/查询 | `fields, model, onSearch, onReset` |
| `SdConfirmButton` | 危险/关键操作的二次确认包装 | `title, message, onConfirm, danger` |
| `SdEllipsis` | 长文本展开收起（口径说明/错误详情） | `text, maxLines` |

### 5.3 自建业务组件（需重点投入）

| 业务组件 | 层级 | 职责 | 关键 Props / Emits | 复用场景 |
|---------|------|------|-------------------|---------|
| `BizDemandStepForm` | 组织 | 需求登记分步表单 + 授权硬门禁 | `modelValue, step, onSubmit` | 需求登记/编辑 |
| `BizFieldListEditor` | 分子 | 字段清单行内编辑（字段/类型/口径/必填） | `modelValue(FieldDef[]), @update:modelValue` | 需求登记、字段映射 |
| `BizFieldMappingEditor` | 组织 | 字段映射规则表（result_field/source_field/transform/validate/默认值/口径） | `modelValue(MappingRule[]), sourceSchema, @update` | 字段映射配置、接口响应映射 |
| `BizCronConfigurator` | 组织 | Cron 可视化配置 + 表达式双输入 + 未来 N 次预览 | `modelValue(cron), @update, previewCount=5` | 任务配置 |
| `BizDagEditor` | 组织 | 任务依赖拖拽编排（depends_on） | `nodes, edges, @update:edges` | 任务配置（Should，迭代一后置） |
| `BizDualViewConfigurator` | 组织 | 接口配置双视图（表单 ⇄ Monaco），单源同步 | `modelValue(config_json), schemaVersion, @update, @validate` | 接口双视图配置器 |
| `BizMonacoEditor` | 分子 | Monaco 懒加载封装（语言按需、worker 独立、主题统一） | `modelValue, language, theme, options, markers` | 脚本编辑器、配置视图 |
| `BizScriptDebugPanel` | 组织 | 调试面板（倒计时/进度/中断/结果预览/日志） | `bizId, bizType, @debug, @cancel` | 脚本/接口配置调试 |
| `BizResultTable` | 组织 | 结果表格（虚拟滚动/列配置/分页/脱敏/行详情） | `data, columns, total, page, pageSize, @change, @export` | 结果查询、结果预览 |
| `BizDesensitizedCell` | 原子 | 脱敏展示单元（按后端策略显示明文/掩码） | `value, sensitiveType, masked, maskRule` | 所有含敏感字段的表格/详情 |
| `BizTraceTimeline` | 分子 | trace_id 全链路时间线（调度→执行→入库→推送） | `traceId, events[]` | 执行详情、智能体轨迹 |
| `BizApprovalPanel` | 组织 | 审批卡（意见/通过/驳回/流程时间线） | `bizId, bizType, nodes, @approve, @reject` | 需求审核、审批中心 |
| `BizAuditTable` | 组织 | 审计日志表 + 对象下钻 | `filters, @drilldown` | 审计日志、详情内嵌 |
| `BizAsyncExport` | 分子 | 异步导出交互（申请→审批→进度→下载） | `demandId, scope, @apply` | 结果导出 |
| `BizStreamOutput` | 分子 | 流式文本渲染（AI 解析/生成，含中断重试/长内容折叠） | `chunks, status, @stop, @retry` | AI 智能体（迭代三） |

> 说明：`BizDagEditor` 依赖图可视化库（建议 `@vue-flow/core` + `dagre` 布局）【待确认是否引入，见第 13 章】；`BizDualViewConfigurator` / `BizMonacoEditor` 是迭代四核心资产，投入优先级最高。

---

## 6. 状态管理（Pinia）

### 6.1 Store 划分

| Store | 职责 | 关键 State | 关键 Actions |
|-------|------|-----------|-------------|
| `useUserStore` | 登录态、用户信息、角色、权限集、数据范围 | `token, userInfo, roles, permissions, dataScope, featureFlags` | `login, logout, fetchProfile, hasPerm(), canSeeMenu()` |
| `usePermissionStore` | 菜单树、按钮权限、路由动态生成 | `menuTree, btnPerms, routes` | `buildRoutes(), filterByRole()` |
| `useDemandStore` | 需求列表/详情/草稿、筛选条件 | `list, current, draft, query` | `fetchList, fetchDetail, saveDraft, submit, audit` |
| `useSourceStore` | 数据源列表/详情/健康态 | `list, current` | `fetchList, testConnection, save` |
| `useJobStore` | 任务列表/详情/执行记录/监控态 | `list, current, execLogs, stats` | `fetchList, create, retry, pollStatus` |
| `useResultStore` | 结果查询条件/分页/列配置/选中项 | `query, rows, total, columns, selected` | `queryResult, exportResult` |
| `useApprovalStore` | 待办/审批记录/审批动作 | `todos, records, current` | `fetchTodos, approve, reject` |
| `useAutomationStore` | 脚本/接口配置、`config_json`、调试预览、版本 | `scripts, configs, currentConfig, debugPreview, syncing` | `saveScript, saveConfig, patchConfig, parseConfig, debug, submit` |
| `useGovernanceStore` | 质量规则/评分/元数据/血缘（迭代二） | `rules, scores, lineage` | `fetchRules, fetchBoard` |
| `useMonitorStore` | 看板指标/告警规则/告警记录（迭代二） | `stats, alerts, rules` | `fetchBoard, claimAlert, closeAlert` |
| `useAppStore` | 全局 UI（主题、侧栏折叠、全局 loading、toast 队列） | `sidebarCollapsed, globalLoading, theme` | `toggleSidebar, setGlobalLoading` |

### 6.2 服务端状态缓存策略

- **不引入额外缓存库**：用 Pinia + 组件内 `staleTime` 时间戳实现轻量缓存，避免给 2-3 人小队增加 TanStack Query 等新概念（【待确认】若团队熟悉可引入，见第 13 章）。
- **缓存分级**：
  - 强一致（需求状态、审批、监控态）：短 TTL（5-10s）或不缓存，操作后以服务端返回更新。
  - 可缓存（数据源列表、字段映射、质量规则、字典/枚举）：TTL 1-5 分钟，变更 Action 后失效对应 key。
  - 静态字典（状态码映射、错误码文案、角色枚举）： seeds 常量 + 构建期注入。
- **失效机制**：`invalidate(store, keys)` 统一封装；写操作成功后失效相关读缓存；跨 Tab 用 `storage` 事件同步登录态/权限变更。
- **防重复提交**：写 Action 内置 `request_id`（UUID）+ pending 标志，避免连点产生重复业务（对齐幂等约定）。

---

## 7. 接口对接

### 7.1 统一请求封装（`src/utils/request.ts`）

```ts
// 关键结构（示意，非完整业务代码）
interface ApiResponse<T> {
  code: number          // 0=成功；其余见错误码表
  message: string
  data: T
}

// Axios 实例：baseURL=/api/v1, timeout 按接口分级
// 请求拦截：注入 Authorization: Bearer <JWT>；写接口注入 X-Request-Id(UUID)
// 响应拦截：先解三段结构
//   code===0        → 返回 data
//   code===40101    → 清登录态,跳登录页
//   code===40301    → 触发无权限态
//   code===42901    → 指数退避重试(最多2次,仅幂等/读接口)
//   code===50301/5xx→ 可重试,指数退避1s/2s/4s
//   code===40901    → 提示"重复请求",按幂等处理
//   其余 4xx         → 不重试,toast message
```

**要点**：
- 三段结构 `{code, message, data}` 在拦截器统一拆包，业务层只拿 `data`，错误走统一 toast/状态组件。
- **幂等 `request_id`**：所有写接口（需求提交、任务触发、脚本/配置保存、提交审批、重试）在请求层自动生成 UUID 并放 body/header；连点复用同一 id。
- **分页**：列表统一 `page / page_size`，封装 `usePagedList(fetcher)` composable 管理页码、总数、loading。
- **错误码**：沿用 PRD 6.4（0/40001/40101/40301/40401/40901/42901/50001/50301），前端维护 `ERROR_MESSAGE` 字典做兜底文案，后端 message 优先。

### 7.2 鉴权处理（token 与签名的边界）

- **站内前端**：账号密码登录或 SSO 回调后由后端签发 JWT，前端存内存 + `httpOnly Cookie`（优先）或 `localStorage`【待确认，依安全策略定】；Axios 拦截器注入 `Authorization: Bearer`。
- **开放 API 签名（HMAC-SHA256）是后端/SDK 职责，不落到前端浏览器**：`app_secret` 绝不下发前端。若需"文档门户在线调试"功能（FR-06，迭代二），由后端提供**签名代理接口**或临时签名下发，前端只填 `app_key` 与业务参数。
- **`credential_ref` 原则**：数据源凭据、脚本/接口鉴权凭据前端只提交引用 ID，不展示、不回显明文（对齐 PRD 4.7/4.12）。

### 7.3 加载 / 错误 / 重试态

- 列表/详情：`SdStateView` 统一处理骨架屏、错误重试按钮、空态引导、403 态。
- 写操作：按钮 loading + 防重复；失败保留表单并 toast + 就地错误定位。
- 长任务（调试/导出/AI）：独立进度组件（见第 9 章），支持中断与重试。

---

## 8. 前端权限

### 8.1 三级权限落地

1. **菜单级**：登录后拉取 `useUserStore.permissions` + `featureFlags` → `usePermissionStore.buildRoutes()` 动态生成路由表（`router.addRoute`），无权限菜单不渲染；直接输 URL 由路由守卫按权限拦截到 403。
2. **按钮级**：封装 `v-perm="'demand:audit'"` 指令与`<SdPermitted perm="...">` 组件，无权限时移除/隐藏按钮（如"重试""导出""审核通过"）；与菜单同源。
3. **数据范围（脱敏展示）**：
   - 列表查询由后端按数据范围过滤，前端不自行拼接越权数据；
   - 结果/详情中的敏感字段用 `BizDesensitizedCell`，是否明文由**后端下发字段策略**（`sensitiveType`、`masked`、`maskRule`），前端只做展示层遮罩；
   - 高等级数据（机密）在前端隐藏列或显示"***"，无申请入口时引导走权限申请审批。

### 8.2 前端权限与后端权限的边界（重要）

- **后端为准**：所有越权判定以服务端为准（Spring Security + 注解门禁 + 数据行级过滤），前端权限仅做"展示控制 + 体验优化"，**绝不作为安全边界**。
- **前端职责**：隐藏无权菜单/按钮、脱敏展示、拦截明显越权路由、给出合规提示（导出审批等）。
- **红线**：前端不存储 Role→权限的硬编码"安全逻辑"作为授权依据；角色权限矩阵只用于生成 UI，`v-perm` 被绕过也不会导致数据泄露（后端必拦）。
- **多角色【待确认】**：同一用户是否会同时具备多角色、是否需要"切换角色视图"，依组织实际岗位映射确定（见第 13 章）。
- **feature flag**：迭代节奏（尤其迭代四自动化采集）用 `featureFlags` 控制菜单与路由显隐，代码可提前合入但按迭代开启。

---

## 9. 前端工程方案

### 9.1 技术选型与理由（含被否决方案）

| 领域 | 主选 | 理由 | 被否决 / 说明 |
|------|------|------|--------------|
| 框架 | Vue3（Composition API + `<script setup>`） | 硬约束；响应式与组合式适合表单/表格密集场景 | React（硬约束排除） |
| 构建 | Vite | 硬约束；HMR 快、原生 ESM、chunk 控制灵活 | Webpack（开发体验与配置成本劣势） |
| UI 库 | Element Plus | 硬约束；企业后台组件齐全（表单/表格/弹窗/树） | Ant Design Vue（硬约束排除） |
| 状态 | Pinia | 硬约束；类型友好、模块边界清晰 | Vuex（已不推荐）、不加缓存库（见 6.2） |
| 路由 | vue-router 4 + 动态路由 | 支持按权限/feature flag 生成菜单 | — |
| 编辑器 | Monaco Editor | 硬约束；双视图与脚本编辑必需 | CodeMirror（生态/约束已定 Monaco） |
| HTTP | Axios + 统一拦截器 | 三段解包/错误码/幂等/鉴权集中处理 | fetch 原生（拦截与取消成本高） |
| 图表 | ECharts（按需引入） | 看板/趋势/拓扑常用 | 【待确认】若已有企业图表规范则对齐 |
| DAG 图 | `@vue-flow/core` + `dagre`（Should） | 拖拽连线成熟、Vue3 支持好 | 自研 SVG 编排（成本高，2-3 人慎选） |
| YAML 解析 | `yaml`（js-yaml） | 双视图本地 parse 轻量 | 仅服务端 parse（无法满足 ≤200ms 实时同步） |
| 类型 | TypeScript | 接口契约/Props/状态强约束，减少联调错误 | 纯 JS（大表单易错） |
| 代码规范 | ESLint + Prettier + husky | 小队协作一致性 | — |

> 被否决方案统一原则：**不引入超出 2-3 人小队维护能力的库**；能用 Element Plus / 轻封装解决的，不引第三方重型组件。

### 9.2 目录结构

```
src/
├─ api/                     # 按模块拆分的接口封装 demand.ts/source.ts/job.ts/... + types.ts
├─ assets/                  # 静态资源、主题变量
├─ components/
│  ├─ base/                 # Sd* 基础组件
│  ├─ business/             # Biz* 业务组件
│  └─ layout/               # Layout* 布局
├─ composables/             # usePagedList / usePolling / useRequest / useDualViewSync
├─ directives/              # v-perm
├─ router/                  # 静态路由 + 动态路由生成 + 守卫
├─ stores/                  # Pinia stores（见 6.1）
├─ styles/                  # 设计令牌、Element Plus 主题覆盖、全局样式
├─ types/                   # 领域类型定义（Demand/Job/Config/ApiResponse...）
├─ utils/                   # request.ts / error.ts / id.ts / format.ts
├─ views/                   # 页面（按第 2.4 路由分组）
└─ main.ts
```
**边界纪律**：`views` 只组合组件、不放复杂领域逻辑；跨页面复用下沉到 `components/business`；所有接口经 `api/` 封装，禁止在组件内直接调 Axios。

### 9.3 异步与流式处理（长任务统一策略）

| 场景 | 处理方式 | 前端要点 |
|------|---------|---------|
| 任务监控状态 | 轮询 `/job/{id}/status`（5-10s，页面隐藏暂停）或 WebSocket【待确认，见 13 章】 | 保留上次数据、失败退避、离开页面停轮询 |
| 脚本/接口调试（≤60s） | 提交后轮询调试状态 + 倒计时进度条 | 可中断（取消请求）、结果预览抽屉、超时提示 |
| 百万级异步导出 | 申请审批 → 提交导出任务 → 轮询任务状态 → 拿 MinIO 下载链接 | 进度条、失败重试、链接有效期提示 |
| AI 需求解析/生成（迭代三） | SSE 流式输出 | `BizStreamOutput` 逐块渲染 + 停止按钮 + 中断重试 + 长内容折叠；格式严格沿用 OpenAPI/契约 |
| 双视图同步 | 本地防抖 + 增量更新（见 4.4） | 不依赖网络，≤200ms，循环更新防护 |

> 智能体类界面（迭代三）必须覆盖：流式渲染、生成中状态、用户中断、中断后重试、引用/来源溯源（若后端提供）、长内容折叠与搜索。这些能力封装进 `BizStreamOutput`，避免各页面重复实现。

---

## 10. 设计令牌与规范

> 企业平台常规亮色主题（浅色背景、深色文字）；**不受当前 IDE 主题影响**。暗色主题非本期必需【待确认，见 13 章】。令牌以 CSS 变量定义，Element Plus 通过 SCSS 变量覆盖对齐。

- **色彩**：主色（品牌蓝，如 `#1D4ED8`）、成功 `#16A34A`、警告 `#D97706`、危险 `#DC2626`、信息 `#2563EB`；中性灰阶 50-900；背景 `#F5F7FA`、卡片 `#FFFFFF`、正文 `#1F2937`、次要文字 `#6B7280`。
- **字号**：12/13/14（正文）/16（标题 h4）/18/20（模块标题）；行高 1.5；等宽字体用于 Monaco/ID/表达式。
- **间距**：4 的倍数（4/8/12/16/24/32）；卡片内边距 16-24；页面外边距 24。
- **圆角**：控件 4px、卡片 8px、弹窗 8-12px。
- **断点**：`<768` 移动（仅告警查看，非完整操作）、`768-1280` 平板/窄屏（侧栏折叠）、`≥1280` 桌面主场景；企业级后台以桌面优先。
- **状态色映射**：需求/任务/执行/脚本/健康状态统一到语义色（绿=成功/正常、红=失败/异常、橙=警告/待办、灰=停用/归档），由 `SdStatusTag` 统一渲染。
- **国际化基线**：本期中文为主；文案集中到 `src/locales` 字典，避免硬编码，为后续 i18n 预留（不要求本期多语言）。
- **无障碍基线**：见第 12 章。

---

## 11. 性能与大表格

### 11.1 性能指标表

| 指标 | 目标 | 优化手段 |
|------|------|---------|
| 需求登记响应 | P95 ≤ 1s | 前端分步校验、request_id 防重、按钮 loading |
| 结果查询响应 | P95 ≤ 2s | 服务端分页、按需列、避免深分页 count 滥用 |
| 数据源连通性测试 | ≤ 3s | 前端超时与定位提示、失败可重试 |
| 双视图同步延迟 | ≤ 200ms | 本地防抖 150ms + 增量更新，不走网络（见 4.4） |
| 脚本调试响应 | ≤ 60s | 进度/倒计时/中断，结果预览 |
| 百万级导出 | 异步可下载 | 申请→审批→异步生成→下载链接+进度 |
| 首屏加载（LCP） | ≤ 2.5s（建议目标【待确认】） | 路由懒加载、Monaco 独立 chunk、依赖按需、gzip/brotli |
| 交互响应（INP） | ≤ 200ms（建议目标【待确认】） | 大表格虚拟滚动、防抖、避免主线程长任务 |
| 布局稳定（CLS） | ≤ 0.1（建议目标【待确认】） | 骨架屏占位、图片/表格固定尺寸 |

### 11.2 大表格策略

- **在线查询**：服务端分页（page/page_size）为默认，禁止一次拉全量；列可配置、默认显示核心列。
- **虚拟滚动**：`BizResultTable` 对中等规模结果集启用虚拟滚动（`el-table-v2` 或虚拟滚动指令），只渲染可视区行；调试结果预览（100 条）可直接前端渲染。
- **百万级**：靠异步导出（MinIO 生成文件），前端负责"申请→审批→进度→下载"交互，不在浏览器承载百万行。
- **长日志**：虚拟滚动 + 关键词高亮 + 下载原始日志。

### 11.3 异步导出交互

```
[导出] → 若需审批 → 弹出"导出申请"(范围/用途) → 提交审批
      → 审批通过 → 后台生成文件 → 前端轮询进度(百分比/状态)
      → 完成 → 展示下载链接(含有效期) → 可复制/重新生成
```
全程写入 audit_log（前端记录操作触发，后端权威留痕）。

### 11.4 Monaco 体积优化（硬约束）

1. **路由级懒加载**：`BizMonacoEditor` 用 `defineAsyncComponent`，仅在 `/automation/*` 路由加载；Monaco 单独打 chunk（`manualChunks`），不进首屏。
2. **语言按需**：只引入 `python` / `javascript` / `yaml` / `json` 的 basic-language 与对应 worker，不引全量 `monaco-editor` 语言包。
3. **Worker 独立**：通过 `?worker` 引入 `editor.worker`、`json.worker`、`yaml.worker`，配置 `self.MonacoEnvironment.getWorker`，避免打包体积与主进程阻塞。
4. **主题统一**：自定义主题复用设计令牌，避免加载多余主题包。
5. **传输优化**：生产关 sourcemap，开启 gzip/brotli；字体/图标按需。
6. **编辑器复用**：双视图用同一 model，`executeEdits` 增量更新，避免频繁重建实例。

### 11.5 埋点清单（前端行为埋点，写入 audit_log / 监控）

| 事件 | 触发点 | 关键字段 |
|------|-------|---------|
| 需求提交 / 审核通过 / 驳回 | 需求表单、审核页 | demand_id、user_id、action、opinion |
| 任务创建 / 手动重试 | 任务配置、监控页 | job_id、demand_id、trace_id |
| 结果查询 / 导出申请 | 结果页 | demand_id、筛选条件摘要、范围、用途 |
| 脱敏命中展示 | `BizDesensitizedCell` | field、sensitiveType（不记明文） |
| 脚本保存 / 调试 / 提交审批 | 自动化采集 | script_id、exec_type、debug 结果 |
| 配置视图切换 / 非法配置 | 双视图配置器 | config_id、sync 方向、错误码（不记密钥） |
| 权限不足拦截 | 路由守卫 / v-perm | 目标路由/权限码、user_id |
| 关键页面性能 | 路由切换 | LCP/INP/接口耗时打点 |

> 埋点不得记录明文敏感数据与凭据；具体落库方案由后端/架构确定（对齐 Phase1 第 6 节埋点要求）。

---

## 12. 无障碍与兼容性

- **浏览器**：支持主流现代浏览器（Chrome / Edge / Firefox / Safari 最近两个大版本），不支持 IE；不依赖特定插件（对齐 PRD 7.5）。
- **a11y 基线**：
  - 语义化标签 + `aria-label`，表单控件绑定 `label`；
  - 键盘可达：Tab 顺序合理、弹窗可 Esc 关闭、下拉/表格支持键盘操作；
  - 对比度达 WCAG AA（正文与背景 ≥4.5:1）；
  - 状态不仅靠颜色传达（状态标签带文字），服务色弱用户；
  - 错误提示与 `aria-live` 关联，屏幕阅读器可感知；
  - 焦点管理与 mobile 告警查看的基本可访问性。
- **响应式**：桌面优先；窄屏侧栏折叠；移动端仅提供告警/任务状态查看能力（对应 PRD 11.2 移动端运维，本期不做完整移动操作）。

---

## 13. 联调计划、风险与【待确认】清单

### 13.1 联调计划与依赖

- **Mock 先行**：接口未就绪时用 MSW / Vite 插件 mock `{code,message,data}` 三段结构与错误码，覆盖五态；双视图同步、Cron 预览等纯前端逻辑可先自测。
- **联调顺序**（对齐迭代节奏）：迭代一 需求/数据源/权限/审批 → 任务/执行监控 → 结果/导出；迭代二 质量/监控/开放API文档；迭代三 AI 流式；迭代四 脚本/双视图/调试。
- **前后端契约**：以 OpenAPI 文档为唯一契约，字段命名/枚举/错误码/分页/幂等 header 对齐；联调前双方确认 `ApiResponse` 类型与 `config_json` schema（含 `form_schema_version`）。
- **双视图专项**：与后端确认 `/api/v1/api-config/parse` 的入参/错误定位格式，前端本地 parse 与后端权威 parse 结果需一致性测试（F-06/AU-04）。

### 13.2 风险

| 风险 | 影响 | 前端应对 |
|------|------|---------|
| 双视图同步不一致 / 光标跳动 | 配置错误、体验差 | config_json 单源 + 增量 executeEdits + 循环防护 + 一致性测试 |
| Monaco 体积过大拖慢首屏 | LCP 超标 | 懒加载 + 独立 chunk + 语言/worker 按需 |
| 8 角色权限矩阵与实际岗位不符 | 菜单/按钮错配 | 权限模型后端驱动 + feature flag，前端不硬编码安全逻辑 |
| 百万级结果前端承载 | 卡顿/崩溃 | 服务端分页 + 虚拟滚动 + 异步导出，前端不拉全量 |
| 敏感字段前端泄露 | 合规风险 | 后端下发脱敏策略，前端只展示遮罩，禁止明文回显 |
| AI 流式接口不稳定（迭代三） | 渲染异常 | 流式组件做容错/降级/中断重试，契约锁定 |
| 迭代四排期紧 | 双视图/编辑器质量风险 | 组件提前抽象，feature flag 灰度，先核心后模板 |

### 13.3 【待确认】清单（需 team-lead / 业务方 / 架构师 / 数据工程师回复）

1. **【待确认·设计系统资源】** 是否已有企业设计系统 / UI 规范 / 品牌色与图标库？若有则前端对齐令牌，避免另起炉灶。
2. **【待确认·暗色主题】** 是否需要暗色主题？（当前按企业平台常规仅做亮色；本期非必需，若需要则设计令牌需预留双主题。）
3. **【待确认·JWT 存储】** 采用 httpOnly Cookie 还是 localStorage？取决于 SSO/安全策略，影响 XSS 防护方案。
4. **【待确认·多角色】** 同一用户是否可同时具备多角色、是否需要"切换角色视图"？影响权限模型与工作台形态。
5. **【待确认·监控推送】** 执行监控用轮询还是 WebSocket？若已有消息通道可复用则改推送，影响 `usePolling` 设计。
6. **【待确认·图表库】** 是否已有企业图表规范/组件库？决定 ECharts 还是对齐既有。
7. **【待确认·DAG 依赖库】** 是否允许引入 `@vue-flow/core` + `dagre`？DAG 为 Should 项，需确认是否本期投入。
8. **【待确认·状态缓存库】** 是否引入 TanStack Query 等服务端状态库？默认用 Pinia 轻量缓存，若团队熟悉可引入。
9. **【待确认·轻量需求补全责任】** FR-12 轻量需求"补全信息"由脚本开发者还是审核人负责？（承接 Phase1 待确认，影响审批页表单设计。）
10. **【待确认·config_json schema 版本】** `form_schema_version` 的取值与兼容策略需与后端/数据工程师确认，影响双视图表单渲染与向后兼容。
11. **【待确认·性能目标基线】** LCP/INP/CLS 本项目是否纳入验收？若纳入需明确设备/网络基准与目标值。
12. **【待确认·i18n】** 是否有多语言诉求？本期按中文预留字典结构，不实现多语言。

---

*本方案为前端体验与工程落地设计，供 Phase3 详细设计与 Phase4 汇编使用；数据模型以数据工程师产出为准，接口契约以架构师 OpenAPI 为准，二者若有出入以联调确认为准。*
