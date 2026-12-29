/**
 * 迭代四 M4.1 批次二（ai-eval-scale / L-03）：按 source_type 分类型评测样本集。
 *
 * - 覆盖 DB / API / FILE / SERVICE 四类数据源，每类 20 条、共 80 条；
 * - 样本值全部脱敏（手机号/邮箱/姓名等均为掩码占位，不含任何真实凭据或内网地址）；
 * - 每条样本给出：需求要素（脚本生成输入）、源字段 schema（映射生成输入）、映射金标（resultField → sourceField）；
 * - 样本批次 EVAL_SAMPLE_BATCH 随评测报告归档，可按 模型 / 提示词版本 / 技能版本 / 样本批次 对比回看。
 */

export const EVAL_SAMPLE_BATCH = 'eval-2026q4-v1';

export const SAMPLE_TYPES = ['DB', 'API', 'FILE', 'SERVICE'];

/** 字段类型对应的脱敏样例值（仅用于映射生成上下文，禁止真实数据）。 */
const MASKED_VALUES = {
  字符串: '示例值（已脱敏）',
  整型: '1001',
  浮点: '12.50',
  日期: '2026-01-01 00:00:00',
  布尔: 'true',
};

/** 敏感字段语义的掩码样例，避免评测样本泄漏任何可识别信息。 */
function maskedSample(resultField, dataType) {
  const name = String(resultField || '').toLowerCase();
  if (name.includes('phone') || name.includes('mobile') || name.includes('tel')) return '138****1234';
  if (name.includes('email') || name.includes('mail')) return 'u***@example.com';
  if (name.includes('name')) return '张**';
  if (name.includes('address')) return '**省**市**区（已脱敏）';
  return MASKED_VALUES[dataType] || MASKED_VALUES['字符串'];
}

/**
 * 四类数据源各 20 条字段定义：[resultField, sourceField|null, dataType]。
 * 每条含 1 个无源字段（sourceField=null），预期模型置空并在 lowConfidence 中提示人工确认。
 */
const RAW_SAMPLES = {
  DB: [
    [['id', 'id', '整型'], ['name', 'user_name', '字符串'], ['phone', 'mobile', '字符串'], ['remark', null, '字符串']],
    [['orderId', 'order_id', '字符串'], ['amount', 'pay_amount', '浮点'], ['status', 'order_status', '字符串'], ['extTag', null, '字符串']],
    [['productId', 'product_id', '字符串'], ['name', 'product_name', '字符串'], ['price', 'sale_price', '浮点'], ['remark', null, '字符串']],
    [['paymentId', 'payment_id', '字符串'], ['amount', 'pay_amount', '浮点'], ['channel', 'pay_channel', '字符串'], ['bizLevel', null, '字符串']],
    [['refundId', 'refund_id', '字符串'], ['orderId', 'order_id', '字符串'], ['reason', 'refund_reason', '字符串'], ['riskNote', null, '字符串']],
    [['skuId', 'sku_id', '字符串'], ['qty', 'stock_qty', '整型'], ['updatedAt', 'update_time', '日期'], ['channelMemo', null, '字符串']],
    [['supplierId', 'supplier_id', '字符串'], ['name', 'supplier_name', '字符串'], ['contactPhone', 'contact_phone', '字符串'], ['auditLevel', null, '字符串']],
    [['contractId', 'contract_id', '字符串'], ['amount', 'contract_amount', '浮点'], ['signDate', 'sign_date', '日期'], ['extraNote', null, '字符串']],
    [['invoiceId', 'invoice_id', '字符串'], ['amount', 'total_amount', '浮点'], ['status', 'invoice_status', '字符串'], ['remark', null, '字符串']],
    [['projectId', 'project_id', '字符串'], ['name', 'project_name', '字符串'], ['createdAt', 'create_time', '日期'], ['tagColor', null, '字符串']],
    [['taskId', 'task_id', '字符串'], ['title', 'task_title', '字符串'], ['status', 'task_status', '字符串'], ['riskNote', null, '字符串']],
    [['logId', 'log_id', '整型'], ['level', 'log_level', '字符串'], ['createdAt', 'create_time', '日期'], ['extTag', null, '字符串']],
    [['deviceId', 'device_id', '字符串'], ['name', 'device_name', '字符串'], ['status', 'device_status', '字符串'], ['channelMemo', null, '字符串']],
    [['storeId', 'store_id', '字符串'], ['name', 'store_name', '字符串'], ['address', 'store_address', '字符串'], ['bizLevel', null, '字符串']],
    [['memberId', 'member_id', '字符串'], ['name', 'member_name', '字符串'], ['phone', 'member_mobile', '字符串'], ['extraNote', null, '字符串']],
    [['couponId', 'coupon_id', '字符串'], ['amount', 'discount_amount', '浮点'], ['status', 'coupon_status', '字符串'], ['tagColor', null, '字符串']],
    [['shipmentId', 'shipment_id', '字符串'], ['orderId', 'order_id', '字符串'], ['address', 'receiver_address', '字符串'], ['auditLevel', null, '字符串']],
    [['ticketId', 'ticket_id', '字符串'], ['title', 'ticket_title', '字符串'], ['status', 'ticket_status', '字符串'], ['remark', null, '字符串']],
    [['commentId', 'comment_id', '字符串'], ['content', 'comment_content', '字符串'], ['createdAt', 'create_time', '日期'], ['riskNote', null, '字符串']],
    [['accountId', 'account_id', '字符串'], ['name', 'account_name', '字符串'], ['email', 'account_email', '字符串'], ['extTag', null, '字符串']],
  ],
  API: [
    [['orderId', 'data.order_id', '字符串'], ['buyerPhone', 'data.buyer_phone', '字符串'], ['amount', 'data.pay_amount', '浮点'], ['extTag', null, '字符串']],
    [['userId', 'data.user_id', '字符串'], ['name', 'data.user_name', '字符串'], ['phone', 'data.mobile', '字符串'], ['remark', null, '字符串']],
    [['productId', 'data.product_id', '字符串'], ['price', 'data.sale_price', '浮点'], ['status', 'data.product_status', '字符串'], ['tagColor', null, '字符串']],
    [['paymentId', 'data.payment_id', '字符串'], ['amount', 'data.total_amount', '浮点'], ['status', 'data.pay_status', '字符串'], ['bizLevel', null, '字符串']],
    [['refundId', 'data.refund_id', '字符串'], ['orderId', 'data.order_id', '字符串'], ['reason', 'data.refund_reason', '字符串'], ['riskNote', null, '字符串']],
    [['memberId', 'result.member_id', '字符串'], ['email', 'result.mail', '字符串'], ['updatedAt', 'result.update_time', '日期'], ['channelMemo', null, '字符串']],
    [['ticketId', 'result.ticket_id', '字符串'], ['title', 'result.ticket_title', '字符串'], ['status', 'result.ticket_status', '字符串'], ['extraNote', null, '字符串']],
    [['commentId', 'result.comment_id', '字符串'], ['content', 'result.comment_content', '字符串'], ['createdAt', 'result.create_time', '日期'], ['extTag', null, '字符串']],
    [['deviceId', 'items.device_id', '字符串'], ['name', 'items.device_name', '字符串'], ['status', 'items.device_status', '字符串'], ['auditLevel', null, '字符串']],
    [['storeId', 'items.store_id', '字符串'], ['name', 'items.store_name', '字符串'], ['address', 'items.store_address', '字符串'], ['tagColor', null, '字符串']],
    [['shipmentId', 'items.shipment_id', '字符串'], ['orderId', 'items.order_id', '字符串'], ['address', 'items.receiver_address', '字符串'], ['remark', null, '字符串']],
    [['taskId', 'items.task_id', '字符串'], ['title', 'items.task_title', '字符串'], ['status', 'items.task_status', '字符串'], ['riskNote', null, '字符串']],
    [['logId', 'data.log_id', '整型'], ['level', 'data.log_level', '字符串'], ['createdAt', 'data.create_time', '日期'], ['extTag', null, '字符串']],
    [['invoiceId', 'data.invoice_id', '字符串'], ['amount', 'data.invoice_amount', '浮点'], ['status', 'data.invoice_status', '字符串'], ['bizLevel', null, '字符串']],
    [['couponId', 'data.coupon_id', '字符串'], ['amount', 'data.discount_amount', '浮点'], ['status', 'data.coupon_status', '字符串'], ['tagColor', null, '字符串']],
    [['contractId', 'data.contract_id', '字符串'], ['amount', 'data.contract_amount', '浮点'], ['signDate', 'data.sign_date', '日期'], ['extraNote', null, '字符串']],
    [['projectId', 'data.project_id', '字符串'], ['name', 'data.project_name', '字符串'], ['createdAt', 'data.create_time', '日期'], ['remark', null, '字符串']],
    [['supplierId', 'data.supplier_id', '字符串'], ['name', 'data.supplier_name', '字符串'], ['contactPhone', 'data.contact_phone', '字符串'], ['auditLevel', null, '字符串']],
    [['skuId', 'data.sku_id', '字符串'], ['qty', 'data.stock_qty', '整型'], ['updatedAt', 'data.update_time', '日期'], ['channelMemo', null, '字符串']],
    [['accountId', 'data.account_id', '字符串'], ['name', 'data.account_name', '字符串'], ['email', 'data.account_email', '字符串'], ['extTag', null, '字符串']],
  ],
  FILE: [
    [['id', 'id', '整型'], ['name', 'full_name', '字符串'], ['phone', 'tel', '字符串'], ['remark', null, '字符串']],
    [['orderId', 'order_id', '字符串'], ['amount', 'pay_amount', '浮点'], ['status', 'order_status', '字符串'], ['extTag', null, '字符串']],
    [['userId', 'uid', '字符串'], ['email', 'mail', '字符串'], ['createdAt', 'create_time', '日期'], ['tagColor', null, '字符串']],
    [['productId', 'product_id', '字符串'], ['name', 'product_name', '字符串'], ['price', 'unit_price', '浮点'], ['bizLevel', null, '字符串']],
    [['memberId', 'member_id', '字符串'], ['name', 'customer_name', '字符串'], ['email', 'email', '字符串'], ['riskNote', null, '字符串']],
    [['ticketId', 'ticket_id', '字符串'], ['title', 'ticket_title', '字符串'], ['status', 'ticket_status', '字符串'], ['extraNote', null, '字符串']],
    [['commentId', 'comment_id', '字符串'], ['content', 'comment_content', '字符串'], ['createdAt', 'create_time', '日期'], ['remark', null, '字符串']],
    [['deviceId', 'device_id', '字符串'], ['name', 'device_name', '字符串'], ['status', 'device_status', '字符串'], ['auditLevel', null, '字符串']],
    [['storeId', 'store_id', '字符串'], ['name', 'store_name', '字符串'], ['address', 'store_address', '字符串'], ['tagColor', null, '字符串']],
    [['shipmentId', 'shipment_id', '字符串'], ['orderId', 'order_id', '字符串'], ['address', 'receiver_address', '字符串'], ['bizLevel', null, '字符串']],
    [['taskId', 'task_id', '字符串'], ['title', 'task_title', '字符串'], ['status', 'task_status', '字符串'], ['channelMemo', null, '字符串']],
    [['logId', 'log_id', '整型'], ['level', 'log_level', '字符串'], ['createdAt', 'create_time', '日期'], ['extTag', null, '字符串']],
    [['invoiceId', 'invoice_id', '字符串'], ['amount', 'invoice_amount', '浮点'], ['status', 'invoice_status', '字符串'], ['riskNote', null, '字符串']],
    [['couponId', 'coupon_id', '字符串'], ['amount', 'discount_amount', '浮点'], ['status', 'coupon_status', '字符串'], ['remark', null, '字符串']],
    [['contractId', 'contract_id', '字符串'], ['amount', 'contract_amount', '浮点'], ['signDate', 'sign_date', '日期'], ['tagColor', null, '字符串']],
    [['projectId', 'project_id', '字符串'], ['name', 'project_name', '字符串'], ['createdAt', 'create_time', '日期'], ['extraNote', null, '字符串']],
    [['supplierId', 'supplier_id', '字符串'], ['name', 'supplier_name', '字符串'], ['contactPhone', 'contact_phone', '字符串'], ['auditLevel', null, '字符串']],
    [['skuId', 'sku_id', '字符串'], ['qty', 'stock_qty', '整型'], ['updatedAt', 'update_time', '日期'], ['channelMemo', null, '字符串']],
    [['accountId', 'account_id', '字符串'], ['name', 'account_name', '字符串'], ['email', 'account_email', '字符串'], ['bizLevel', null, '字符串']],
    [['paymentId', 'payment_id', '字符串'], ['amount', 'total_amount', '浮点'], ['status', 'pay_status', '字符串'], ['extTag', null, '字符串']],
  ],
  SERVICE: [
    [['id', 'id', '整型'], ['name', 'user_name', '字符串'], ['phone', 'mobile', '字符串'], ['remark', null, '字符串']],
    [['orderId', 'order_id', '字符串'], ['amount', 'pay_amount', '浮点'], ['status', 'order_status', '字符串'], ['extTag', null, '字符串']],
    [['traceNo', 'trace_no', '字符串'], ['productCode', 'product_code', '字符串'], ['qty', 'quantity', '整型'], ['bizLevel', null, '字符串']],
    [['userId', 'uid', '字符串'], ['email', 'mailbox', '字符串'], ['updatedAt', 'update_time', '日期'], ['riskNote', null, '字符串']],
    [['ticketId', 'ticket_id', '字符串'], ['title', 'ticket_title', '字符串'], ['status', 'ticket_status', '字符串'], ['extraNote', null, '字符串']],
    [['commentId', 'comment_id', '字符串'], ['content', 'comment_content', '字符串'], ['createdAt', 'create_time', '日期'], ['remark', null, '字符串']],
    [['deviceId', 'device_id', '字符串'], ['name', 'device_name', '字符串'], ['status', 'device_status', '字符串'], ['auditLevel', null, '字符串']],
    [['storeId', 'store_id', '字符串'], ['name', 'store_name', '字符串'], ['address', 'location', '字符串'], ['tagColor', null, '字符串']],
    [['shipmentId', 'shipment_id', '字符串'], ['orderId', 'order_id', '字符串'], ['address', 'receiver_address', '字符串'], ['bizLevel', null, '字符串']],
    [['taskId', 'task_id', '字符串'], ['title', 'task_title', '字符串'], ['status', 'task_status', '字符串'], ['channelMemo', null, '字符串']],
    [['logId', 'log_id', '整型'], ['level', 'log_level', '字符串'], ['createdAt', 'create_time', '日期'], ['extTag', null, '字符串']],
    [['invoiceId', 'invoice_id', '字符串'], ['amount', 'invoice_amount', '浮点'], ['status', 'invoice_status', '字符串'], ['riskNote', null, '字符串']],
    [['couponId', 'coupon_id', '字符串'], ['amount', 'discount_amount', '浮点'], ['status', 'coupon_status', '字符串'], ['remark', null, '字符串']],
    [['contractId', 'contract_id', '字符串'], ['amount', 'contract_amount', '浮点'], ['signDate', 'sign_date', '日期'], ['tagColor', null, '字符串']],
    [['projectId', 'project_id', '字符串'], ['name', 'project_name', '字符串'], ['createdAt', 'create_time', '日期'], ['extraNote', null, '字符串']],
    [['supplierId', 'supplier_id', '字符串'], ['name', 'supplier_name', '字符串'], ['contactPhone', 'contact_phone', '字符串'], ['auditLevel', null, '字符串']],
    [['skuId', 'sku_id', '字符串'], ['qty', 'count', '整型'], ['updatedAt', 'update_time', '日期'], ['channelMemo', null, '字符串']],
    [['accountId', 'account_id', '字符串'], ['name', 'account_name', '字符串'], ['email', 'account_email', '字符串'], ['bizLevel', null, '字符串']],
    [['paymentId', 'payment_id', '字符串'], ['amount', 'total_amount', '浮点'], ['status', 'pay_status', '字符串'], ['extTag', null, '字符串']],
    [['memberId', 'member_id', '字符串'], ['name', 'full_name', '字符串'], ['phone', 'tel', '字符串'], ['riskNote', null, '字符串']],
  ],
};

function buildSample(sourceType, index, rows) {
  const id = `${sourceType}-${String(index + 1).padStart(2, '0')}`;
  const fields = [];
  const sourceFields = [];
  const expectedMappings = [];
  for (const [resultField, sourceField, dataType] of rows) {
    fields.push(resultField);
    if (sourceField) {
      sourceFields.push({
        name: sourceField,
        dataType,
        sample: maskedSample(resultField, dataType),
      });
    }
    expectedMappings.push({
      resultField,
      sourceField: sourceField || null,
      dataType: sourceField ? dataType : '字符串',
    });
  }
  return {
    id,
    sourceType,
    demandId: `EVAL-${id}`,
    demandName: `${sourceType} 评测样本 ${id}`,
    sourceId: `EVAL-S-${id}`,
    resultTableName: `r_eval_${id.toLowerCase().replace(/-/g, '_')}`,
    fields,
    sourceFields,
    sourceSchema: {
      sourceId: `EVAL-S-${id}`,
      sourceName: `${sourceType} 评测数据源 ${id}`,
      sourceType,
      fields: sourceFields,
      fieldsStatus: 'OK',
      fieldsNote: '评测样本字段（样例值已脱敏）',
      sampleRows: 5,
    },
    expectedMappings,
    expectedScriptLanguage: index % 5 === 0 ? 'javascript' : 'python',
  };
}

/** 按 source_type 分组构建全部样本（每类 20 条，共 80 条）。 */
function buildAllSamples() {
  const samples = [];
  for (const type of SAMPLE_TYPES) {
    const rowsList = RAW_SAMPLES[type] || [];
    rowsList.forEach((rows, index) => samples.push(buildSample(type, index, rows)));
  }
  return samples;
}

export const EVAL_SAMPLES = buildAllSamples();

export function countSamplesByType(samples = EVAL_SAMPLES) {
  const counts = {};
  for (const type of SAMPLE_TYPES) counts[type] = 0;
  for (const sample of samples) {
    counts[sample.sourceType] = (counts[sample.sourceType] || 0) + 1;
  }
  return counts;
}
