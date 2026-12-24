/**
 * 迭代四：对话式 AI 工具注册表（OpenAI function calling schema）。
 * risk=high 的工具必须经用户在界面二次确认后由 /api/agent/tool-execute 执行；
 * 普通工具由对话编排器在单轮内直接调用并回填结果。
 */
export const HIGH_RISK_TOOLS = new Set([
  'create_demand',
  'create_source',
  'bind_demand_source',
  'update_technical_mappings',
  'create_job',
  'run_job',
]);

export const TOOL_META = {
  get_demand_overview: { label: '查看需求概览', risk: 'normal' },
  list_demands: { label: '查询需求列表', risk: 'normal' },
  create_demand: { label: '创建采集需求', risk: 'high' },
  get_source_schema: { label: '读取数据源样例字段', risk: 'normal' },
  list_sources: { label: '查询数据源列表', risk: 'normal' },
  create_source: { label: '创建数据源', risk: 'high' },
  test_source: { label: '测试数据源连通性', risk: 'normal' },
  bind_demand_source: { label: '关联需求与数据源', risk: 'high' },
  update_technical_mappings: { label: '补全技术映射', risk: 'high' },
  create_job: { label: '创建采集任务', risk: 'high' },
  run_job: { label: '触发任务执行', risk: 'high' },
  list_jobs: { label: '查询任务列表', risk: 'normal' },
  list_job_executions: { label: '查询任务执行记录', risk: 'normal' },
  results_summary: { label: '查看结果与执行摘要', risk: 'normal' },
  list_pending_approvals: { label: '查询待办审批', risk: 'normal' },
  quality_overview: { label: '查看质量概览', risk: 'normal' },
  alert_overview: { label: '查看告警概览', risk: 'normal' },
  audit_summary: { label: '查看审计摘要', risk: 'normal' },
  search_knowledge: { label: '检索平台知识', risk: 'normal' },
};

const fn = (name, description, parameters) => ({
  type: 'function',
  function: { name, description, parameters },
});

export const TOOLS = [
  fn('get_demand_overview',
    '读取需求完整概览：需求名称/状态/版本、字段映射（含是否完整、缺失技术映射的字段）、数据源摘要（凭据已脱敏）、关联任务、结果表、最近执行与质量。任何涉及具体需求的对话应先调用本工具。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '需求ID（如 DM 开头）' },
      },
      required: ['demandId'],
    }),

  fn('list_demands',
    '按状态/关键词/是否本人创建查询需求列表（最多 30 条），返回需求ID、名称、状态、数据源、映射完整度、任务数等。',
    {
      type: 'object',
      properties: {
        status: { type: 'string', description: '状态过滤：待审核/已驳回/开发中/采集中/已完成/已归档' },
        keyword: { type: 'string', description: '按需求名称或ID模糊搜索' },
        mine: { type: 'boolean', description: 'true 表示只看本人创建的需求' },
        limit: { type: 'integer', description: '返回条数，默认 10，最大 30' },
      },
    }),

  fn('create_demand',
    '【高危·需用户确认】需求提交者创建采集需求（初始状态「待审核」、归属当前用户，不直接关联数据源；审核通过后由采集执行者关联）。调用前必须先向用户确认需求名称、说明、字段清单、优先级、授权依据、允许用途、共享范围与是否涉及数据出境；授权依据（authBasis）是合规硬门禁，必须由用户明确提供，禁止编造或填占位符。字段清单最多 150 个；多结果表时每个字段必须填 tableKey（同一张表字段填相同 tableKey），单表留空。dataType 建议用 字符串/整型/浮点/日期/布尔（整数/小数自动归一）。对话中不支持上传附件。',
    {
      type: 'object',
      properties: {
        demandName: { type: 'string', description: '需求名称（≤100 字符）' },
        description: { type: 'string', description: '需求说明纯文本（采集目的、使用方、更新频率、字段口径等，≤10000 字符）' },
        resultTableName: { type: 'string', description: '采集结果表名描述（选填，≤128 字符）' },
        authBasis: { type: 'string', description: '授权依据（合规硬门禁，必填，≤64 字符；必须由用户明确提供，如：合同/协议/内部审批单编号、自有系统）' },
        priority: { type: 'integer', minimum: 1, maximum: 5, description: '优先级 1-5，默认 3' },
        usageLimit: {
          type: 'array',
          items: { type: 'string', enum: ['内部分析', '报表统计', '模型训练', '对外服务', '二次交易'] },
          description: '允许用途（选填，空数组表示不限制）',
        },
        shareScope: { type: 'string', enum: ['仅本人', '部门内', '跨部门', '对外共享'], description: '共享范围上限，默认 部门内' },
        crossBorder: { type: 'boolean', description: '是否涉及数据出境，默认 false' },
        fields: {
          type: 'array',
          minItems: 1,
          maxItems: 150,
          description: '字段清单，最多 150 个',
          items: {
            type: 'object',
            properties: {
              tableKey: { type: 'string', description: '所属结果表名（单表留空；多结果表必填，仅字母/数字/下划线且≤40）' },
              resultField: { type: 'string', description: '目标字段（必填，≤64 字符）' },
              sourceField: { type: 'string', description: '源字段（选填，可由执行者补全）' },
              dataType: { type: 'string', enum: ['字符串', '整型', '浮点', '日期', '布尔', '整数', '小数'], description: '数据类型，默认 字符串' },
              transformRule: { type: 'string', description: '转换规则（选填）' },
              validateRule: { type: 'string', description: '校验规则（选填）' },
              defaultValue: { type: 'string', description: '默认值（选填）' },
              isRequired: { type: 'boolean', description: '是否必填，默认 false' },
              bizMeaning: { type: 'string', description: '业务含义（选填）' },
            },
            required: ['resultField'],
          },
        },
      },
      required: ['demandName', 'authBasis', 'fields'],
    }),

  fn('get_source_schema',
    '读取数据源信息（连接配置凭据脱敏）并拉取样例字段：DB/FILE/API 类型可推断字段名与数据类型，样例值强制脱敏。用于设计字段映射。',
    {
      type: 'object',
      properties: {
        sourceId: { type: 'string', description: '数据源ID（DS 开头）' },
      },
      required: ['sourceId'],
    }),

  fn('list_sources',
    '查询数据源列表摘要（不含凭据），支持关键词与类型过滤。',
    {
      type: 'object',
      properties: {
        keyword: { type: 'string', description: '按数据源名称模糊搜索' },
        sourceType: { type: 'string', description: '类型：DB/API/FILE/SERVICE' },
        limit: { type: 'integer', description: '返回条数，默认 10，最大 30' },
      },
    }),

  fn('create_source',
    '【高危·需用户确认】创建数据源并归属当前用户。connConfig 按类型传入：DB 常用 url/username/password/sql；API 常用 url 或 baseUrl+listPath；FILE 常用 path/delimiter/encoding/hasHeader；SERVICE 常用 baseUrl/endpoint/resultTable 或 resultTables/incrementalColumn。不要在对话中向用户索要明文密码，凭据由用户在本工具参数或界面录入。',
    {
      type: 'object',
      properties: {
        sourceName: { type: 'string', description: '数据源名称' },
        sourceType: { type: 'string', enum: ['DB', 'API', 'FILE', 'SERVICE'], description: '数据源类型' },
        connConfig: { type: 'object', description: '连接配置对象（按数据源类型填写）', additionalProperties: true },
        rateLimit: { type: 'integer', description: '每秒请求数，默认 5' },
        minInterval: { type: 'integer', description: '最小访问间隔（秒），默认 3' },
        status: { type: 'string', description: '启用/停用，默认 启用' },
      },
      required: ['sourceName', 'sourceType', 'connConfig'],
    }),

  fn('test_source',
    '测试数据源连通性并记录探活结果（仅本人创建的数据源或管理员可测试）。',
    {
      type: 'object',
      properties: {
        sourceId: { type: 'string', description: '数据源ID' },
      },
      required: ['sourceId'],
    }),

  fn('bind_demand_source',
    '【高危·需用户确认】将「开发中」且未绑定数据源的需求关联到指定数据源，关联后需求状态进入「采集中」。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '需求ID' },
        sourceId: { type: 'string', description: '数据源ID' },
      },
      required: ['demandId', 'sourceId'],
    }),

  fn('update_technical_mappings',
    '【高危·需用户确认】补全/更新需求字段的技术映射。只需提交需要修改的字段（系统会与现有映射合并后全量提交）；每个字段必须至少有 sourceField 或 defaultValue 之一；dataType 取值仅限 字符串/整型/浮点/日期/布尔；结果表已有数据时不允许调整 tableKey。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '需求ID' },
        mappings: {
          type: 'array',
          description: '要补全或修改的字段映射列表',
          items: {
            type: 'object',
            properties: {
              resultField: { type: 'string', description: '目标字段（必须已存在于需求的字段清单）' },
              sourceField: { type: 'string', description: '源字段名' },
              defaultValue: { type: 'string', description: '默认值（源字段为空时使用）' },
              dataType: { type: 'string', description: '字符串/整型/浮点/日期/布尔' },
              tableKey: { type: 'string', description: '所属结果表键（单表留空）' },
              transformRule: { type: 'string', description: '转换规则（选填）' },
              validateRule: { type: 'string', description: '校验规则（选填）' },
              required: { type: 'boolean', description: '是否必填' },
              bizMeaning: { type: 'string', description: '业务含义（选填）' },
            },
            required: ['resultField'],
          },
        },
      },
      required: ['demandId', 'mappings'],
    }),

  fn('create_job',
    '【高危·需用户确认】为已关联数据源且技术映射完整的需求创建采集任务（创建后需求进入「已完成」）。Cron 为 Quartz 6/7 位表达式；新建任务默认停用，手动触发不受停用影响。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '需求ID' },
        jobName: { type: 'string', description: '任务名称' },
        cronExpr: { type: 'string', description: 'Quartz Cron 表达式，如 0 0/5 * * * ?' },
        dependsOn: { type: 'array', items: { type: 'string' }, description: '前置任务ID列表（选填）' },
        concurrency: { type: 'integer', description: '并发数，默认 1' },
        retryTimes: { type: 'integer', description: '重试次数，默认 3' },
        retryInterval: { type: 'integer', description: '重试间隔（秒），默认 60' },
        timeout: { type: 'integer', description: '超时（秒），默认 300' },
        execTypeDefault: { type: 'string', description: '执行类型，默认 manual' },
        jobStatus: { type: 'string', description: '启用/停用，默认 停用' },
      },
      required: ['demandId', 'jobName', 'cronExpr'],
    }),

  fn('run_job',
    '【高危·需用户确认】手动触发任务执行（异步投递，不等待执行完成；需本人创建的任务或管理员）。',
    {
      type: 'object',
      properties: {
        jobId: { type: 'string', description: '任务ID（JB 开头）' },
      },
      required: ['jobId'],
    }),

  fn('list_jobs',
    '查询采集任务列表，支持按需求ID/状态/关键词过滤。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '按需求ID过滤' },
        status: { type: 'string', description: '任务状态：启用/停用' },
        keyword: { type: 'string', description: '按任务名称或ID模糊搜索' },
        limit: { type: 'integer', description: '返回条数，默认 10，最大 50' },
      },
    }),

  fn('list_job_executions',
    '查询任务执行日志（job_exec_log），返回批次、traceId、开始/结束时间、耗时、行数、执行状态与错误信息。',
    {
      type: 'object',
      properties: {
        jobId: { type: 'string', description: '任务ID' },
        demandId: { type: 'string', description: '需求ID' },
        limit: { type: 'integer', description: '返回条数，默认 10，最大 50' },
      },
    }),

  fn('results_summary',
    '查看采集结果摘要：结果表元数据（行数/最近批次/最近采集时间）、最近执行记录、最近批次质量结果。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '需求ID（选填）' },
        jobId: { type: 'string', description: '任务ID（选填）' },
        limit: { type: 'integer', description: '结果表返回条数，默认 10' },
      },
    }),

  fn('list_pending_approvals',
    '查询审批中心待办：DEMAND（待审核需求）、SCRIPT（待审批脚本草案）、MAPPING（待审批映射草案）的数量与列表摘要。',
    {
      type: 'object',
      properties: {
        bizType: { type: 'string', description: 'DEMAND/SCRIPT/MAPPING/ALL，默认 ALL' },
        limit: { type: 'integer', description: '每类返回条数，默认 10' },
      },
    }),

  fn('quality_overview',
    '查看批次质量概览与最近批次明细（通过率、平均质量分、失败批次数、总行数/通过/失败）。',
    {
      type: 'object',
      properties: {
        demandId: { type: 'string', description: '需求ID（选填）' },
        jobId: { type: 'string', description: '任务ID（选填）' },
        limit: { type: 'integer', description: '最近批次数，默认 10，最大 50' },
      },
    }),

  fn('alert_overview',
    '查看监控告警概览：最近告警列表（含处理状态与等级）及按处理状态/等级的统计。',
    {
      type: 'object',
      properties: {
        handleStatus: { type: 'string', description: '处理状态过滤，如 待处理/处理中/已关闭' },
        level: { type: 'string', description: '告警等级过滤，如 P0/P1/P2' },
        limit: { type: 'integer', description: '返回条数，默认 10，最大 50' },
      },
    }),

  fn('audit_summary',
    '查看审计日志摘要：按时间范围的最近审计记录及按模块/动作统计。',
    {
      type: 'object',
      properties: {
        module: { type: 'string', description: '模块过滤，如 demand/source/job/approval/agent' },
        days: { type: 'integer', description: '统计最近天数，默认 7，最大 90' },
        limit: { type: 'integer', description: '返回条数，默认 20，最大 100' },
      },
    }),

  fn('search_knowledge',
    '检索平台内置知识库：业务流程、角色权限、数据源配置、技术映射规则、任务调度、结果与质量、告警、审批、审计、Webhook 结果订阅（回调地址/签名/投递重试）、开放 API（凭据/签名/端点/在线调试）、企业 SSO 接入（OIDC/IdP/回调/角色映射）、AI 助手能力等。',
    {
      type: 'object',
      properties: {
        query: { type: 'string', description: '要查询的问题或关键词' },
        topK: { type: 'integer', description: '返回条数，默认 3，最大 5' },
      },
      required: ['query'],
    }),
];
