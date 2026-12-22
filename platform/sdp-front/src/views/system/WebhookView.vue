<template>
  <div class="page">
    <SdPageHeader title="Webhook 推送" subtitle="结果事件订阅 · HMAC 签名投递 · 指数退避重试与人工补偿">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <el-tabs v-model="tab" class="wh-tabs">
      <el-tab-pane label="订阅管理" name="subs">
        <div class="page-card">
          <div class="toolbar">
            <span class="muted">采集成功落库后推送 result.ready 事件，请求头 X-SDP-Signature = hex(HMAC_SHA256(secret, timestamp + "." + payload))</span>
            <div class="spacer" />
            <el-button type="primary" :icon="Plus" @click="openSubDialog()">新建订阅</el-button>
          </div>
          <el-table :data="subscriptions" stripe size="small" empty-text="暂无 Webhook 订阅">
            <el-table-column prop="subId" label="sub_id" width="180">
              <template #default="{ row }"><span class="mono">{{ row.subId }}</span></template>
            </el-table-column>
            <el-table-column prop="name" label="订阅名称" min-width="140" show-overflow-tooltip />
            <el-table-column prop="url" label="回调地址" min-width="230" show-overflow-tooltip>
              <template #default="{ row }"><span class="mono">{{ row.url }}</span></template>
            </el-table-column>
            <el-table-column label="订阅事件" width="150">
              <template #default="{ row }">
                <el-tag v-for="e in parseEvents(row.events)" :key="e" size="small" type="info" class="ev-tag">{{ e }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="归属人" width="110" show-overflow-tooltip>
              <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
            </el-table-column>
            <el-table-column prop="lastSuccessTime" label="最近成功投递" width="165" />
            <el-table-column prop="createTime" label="创建时间" width="165" />
            <el-table-column label="操作" width="300" fixed="right">
              <template #default="{ row }">
                <template v-if="canOperate(row)">
                  <el-button link type="primary" :loading="testing === row.subId" @click="testSub(row)">测试</el-button>
                  <el-button link type="primary" @click="openSubDialog(row)">编辑</el-button>
                  <el-button link type="primary" @click="resetSecret(row)">重置密钥</el-button>
                  <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggleSub(row)">
                    {{ row.status === '启用' ? '停用' : '启用' }}
                  </el-button>
                  <el-button link type="danger" @click="removeSub(row)">删除</el-button>
                </template>
                <span v-else class="muted">仅本人/管理员可维护</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="投递记录" name="deliveries">
        <div class="page-card">
          <div class="toolbar">
            <el-select v-model="deliveryQuery.subId" placeholder="全部订阅" clearable filterable style="width: 190px" @change="searchDeliveries">
              <el-option v-for="s in subscriptions" :key="s.subId" :label="s.name" :value="s.subId" />
            </el-select>
            <el-select v-model="deliveryQuery.eventType" placeholder="全部事件" clearable style="width: 150px" @change="searchDeliveries">
              <el-option label="result.ready" value="result.ready" />
              <el-option label="webhook.test" value="webhook.test" />
            </el-select>
            <el-select v-model="deliveryQuery.status" placeholder="全部状态" clearable style="width: 130px" @change="searchDeliveries">
              <el-option v-for="s in DELIVERY_STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" :icon="Search" @click="searchDeliveries">查询</el-button>
            <div class="spacer" />
            <span class="muted">共 {{ deliveryTotal }} 条投递记录</span>
          </div>
          <el-table :data="deliveries" stripe size="small" empty-text="暂无投递记录">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="expand-box">
                  <div class="expand-line">
                    <span class="muted">投递 ID：</span><span class="mono">{{ row.deliveryId }}</span>
                    <span class="muted" style="margin-left: 16px">下次重试：</span>{{ row.nextRetryTime || '-' }}
                    <span class="muted" style="margin-left: 16px">成功时间：</span>{{ row.deliveredTime || '-' }}
                  </div>
                  <div v-if="row.lastError" class="expand-line">
                    <span class="muted">错误信息：</span><span class="err-text">{{ row.lastError }}</span>
                  </div>
                  <div class="code-label">Payload</div>
                  <pre class="json">{{ pretty(row.payload) }}</pre>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="投递 ID" width="190">
              <template #default="{ row }"><span class="mono">{{ row.deliveryId }}</span></template>
            </el-table-column>
            <el-table-column label="订阅" min-width="150" show-overflow-tooltip>
              <template #default="{ row }">{{ row.subscriptionName || row.subId }}</template>
            </el-table-column>
            <el-table-column label="事件" width="130">
              <template #default="{ row }"><el-tag size="small" type="info">{{ row.eventType }}</el-tag></template>
            </el-table-column>
            <el-table-column label="状态" width="105">
              <template #default="{ row }">
                <el-tag size="small" :type="deliveryTag(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="尝试次数" width="85">
              <template #default="{ row }">{{ row.attemptCount ?? 0 }} / {{ row.maxAttempts ?? 5 }}</template>
            </el-table-column>
            <el-table-column prop="responseCode" label="响应码" width="75" />
            <el-table-column prop="lastError" label="最近错误" min-width="160" show-overflow-tooltip />
            <el-table-column prop="nextRetryTime" label="下次重试" width="160" />
            <el-table-column prop="createTime" label="创建时间" width="160" />
            <el-table-column label="操作" width="85" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status !== '成功'"
                  link
                  type="primary"
                  :loading="retrying === row.deliveryId"
                  @click="retryDelivery(row)"
                >
                  重试
                </el-button>
                <span v-else class="muted">已送达</span>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="deliveryQuery.page"
              v-model:page-size="deliveryQuery.pageSize"
              :total="deliveryTotal"
              layout="total, prev, pager, next"
              @change="loadDeliveries"
            />
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="使用说明" name="help">
        <div class="help-wrap">
          <div class="page-card">
            <div class="help-title">Webhook 订阅使用指南</div>
            <p class="help-p">
              采集任务成功落库后，平台会向所有已启用且订阅了 <span class="mono">result.ready</span> 的订阅地址发送
              HTTP POST 事件，通知下游系统结果已就绪。载荷仅包含结果摘要，不包含采集明细；需要明细数据请通过「开放 API」的
              <span class="mono">GET /open-api/v1/results</span> 拉取。
            </p>
            <div class="help-section">快速开始</div>
            <ol class="help-steps">
              <li><b>准备接收端点：</b>接收方提供一个可从 sdp-back 服务访问的 HTTP 接口（需从后端容器/主机网络可达），接收 POST JSON 并返回 HTTP 2xx；回调地址必须以 http:// 或 https:// 开头且不超过 512 字符。</li>
              <li><b>新建订阅：</b>在「订阅管理」点击「新建订阅」，填写订阅名称、回调地址、订阅事件（result.ready）、状态；「自定义密钥」可留空由系统自动生成（whsec_ 开头），也可填入接收方已有密钥。</li>
              <li><b>保存密钥：</b>保存后弹窗展示签名密钥，<b>仅展示一次</b>；立即复制并配置到接收端用于验签（也可在列表中通过「重置密钥」重新生成，旧密钥会立即失效）。</li>
              <li><b>连通性测试：</b>在订阅列表点击「测试」，平台会向回调地址发送一条 webhook.test 事件（仅尝试一次、不影响正式投递），页面提示成功或失败原因。</li>
              <li><b>查看与补偿：</b>在「投递记录」中展开行可查看 Payload、响应码与错误信息；未成功的记录可点击「重试」立即重新投递。</li>
            </ol>
          </div>

          <div class="page-card">
            <div class="help-section">请求格式</div>
            <p class="help-p">请求方式 <span class="mono">POST</span>，Content-Type 为 <span class="mono">application/json;charset=UTF-8</span>，User-Agent 为 <span class="mono">SDP-Webhook/1.0</span>。</p>
            <div class="code-label">请求头</div>
            <el-table :data="HELP_HEADERS" size="small" stripe>
              <el-table-column label="Header" width="200">
                <template #default="{ row }"><span class="mono">{{ row.name }}</span></template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="320" />
            </el-table>
            <div class="code-grid">
              <div>
                <div class="code-label">签名公式</div>
                <pre class="json">hex(HMAC_SHA256(secret, X-SDP-Timestamp + "." + 原始请求体))</pre>
              </div>
              <div>
                <div class="code-label">说明</div>
                <pre class="json">secret：订阅签名密钥（whsec_ 开头）
X-SDP-Timestamp：毫秒时间戳请求头的值
原始请求体：HTTP Body 原文，勿重新格式化或重新序列化</pre>
              </div>
            </div>
            <div class="help-section">事件载荷（result.ready）</div>
            <pre class="json">{{ HELP_PAYLOAD }}</pre>
            <div class="code-label">字段说明</div>
            <el-table :data="HELP_FIELDS" size="small" stripe>
              <el-table-column label="字段" width="320">
                <template #default="{ row }"><span class="mono">{{ row.field }}</span></template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="240" />
            </el-table>
            <p class="help-p" style="margin-top: 10px">
              测试事件 <span class="mono">webhook.test</span> 的载荷为：
              <span class="mono">{ "event": "webhook.test", "deliveryId": "wd_...", "timestamp": "...", "message": "这是一条 Webhook 测试事件" }</span>
            </p>
          </div>

          <div class="page-card">
            <div class="help-section">接收端验签示例</div>
            <p class="help-p">建议接收端校验签名后再处理业务，并用 <span class="mono">X-SDP-Delivery</span> 做幂等去重（平台重试时复用同一投递 ID），处理成功返回 HTTP 2xx。</p>
            <el-tabs v-model="helpSample">
              <el-tab-pane v-for="(code, lang) in HELP_SAMPLES" :key="lang" :label="lang" :name="lang">
                <el-button size="small" class="copy-btn" @click="copy(code)">复制</el-button>
                <pre class="json">{{ code }}</pre>
              </el-tab-pane>
            </el-tabs>
          </div>

          <div class="page-card">
            <div class="help-section">投递与重试规则</div>
            <el-table :data="HELP_RETRY_RULES" size="small" stripe>
              <el-table-column label="项目" width="160">
                <template #default="{ row }">{{ row.item }}</template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="360" />
            </el-table>
            <div class="help-section">投递状态说明</div>
            <el-table :data="HELP_STATUSES" size="small" stripe>
              <el-table-column label="状态" width="130">
                <template #default="{ row }">
                  <el-tag size="small" :type="deliveryTag(row.status)">{{ row.status }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="360" />
            </el-table>
          </div>

          <div class="page-card">
            <div class="help-section">常见问题</div>
            <ul class="help-faq">
              <li><b>回调地址从哪里获取？</b>由接收方（下游系统）自行提供并开发接收接口，平台不会生成回调地址。注意地址需要能从 sdp-back 容器出网访问。</li>
              <li><b>测试成功但正式采集后没有收到推送？</b>检查订阅状态是否为「启用」、订阅事件是否包含 result.ready、采集任务是否执行成功并落库。</li>
              <li><b>投递一直失败或显示待人工处理？</b>展开投递记录查看响应码与最近错误：HTTP 401 多为接收端仍在用旧密钥验签；连接超时/拒绝请检查网络可达性、端口与 TLS 证书；非 2xx 请按接收端返回内容排查。</li>
              <li><b>密钥丢失怎么办？</b>在订阅列表点击「重置密钥」获取新密钥（仅展示一次），并同步更新接收端配置，旧密钥立即失效。</li>
              <li><b>为什么不同订阅收到的签名不同？</b>每个订阅拥有独立签名密钥，需分别配置到各接收端。</li>
              <li><b>投递记录还能看到明细数据吗？</b>不能，载荷只有结果摘要；明细请使用开放 API GET /open-api/v1/results（需 demandId 参数）。</li>
            </ul>
            <div class="help-section">权限说明</div>
            <p class="help-p">需要 <span class="mono">webhook:manage</span> 权限（管理员、采集执行者默认拥有）。管理员可查看和管理全部订阅与投递记录；其他用户仅能维护本人创建的订阅并查看其投递记录。</p>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="subDialog" :title="subForm.subId ? '编辑订阅' : '新建订阅'" width="580px">
      <el-form :model="subForm" label-width="90px">
        <el-form-item label="订阅名称" required>
          <el-input v-model="subForm.name" maxlength="100" placeholder="如：数据中台结果同步" />
        </el-form-item>
        <el-form-item label="回调地址" required>
          <el-input v-model="subForm.url" placeholder="https://example.com/webhook/sdp" class="mono" />
        </el-form-item>
        <el-form-item label="订阅事件">
          <el-select v-model="subForm.events" multiple style="width: 100%">
            <el-option label="result.ready（采集成功落库）" value="result.ready" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!subForm.subId" label="自定义密钥">
          <el-input v-model="subForm.secretPlain" placeholder="可选；留空自动生成" class="mono" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="subForm.status">
            <el-radio value="启用">启用</el-radio>
            <el-radio value="停用">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="subDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingSub" @click="saveSub">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="secretDialog" title="Webhook 签名密钥（仅展示一次）" width="580px">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="请立即复制并配置到接收端，用于校验 X-SDP-Signature"
        class="mb"
      />
      <div class="secret-row">
        <span class="mono secret-text">{{ secretValue }}</span>
        <el-button size="small" @click="copy(secretValue)">复制</el-button>
      </div>
      <template #footer>
        <el-button type="primary" @click="secretDialog = false">我已保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import { http, type PageResult } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const DELIVERY_STATUSES = ['待投递', '成功', '失败', '待人工处理']

const helpSample = ref('Node.js')
const HELP_HEADERS = [
  { name: 'X-SDP-Event', desc: '事件类型：result.ready（业务事件）或 webhook.test（连通性测试）' },
  { name: 'X-SDP-Delivery', desc: '投递 ID，重试时保持不变，接收端可用于幂等去重' },
  { name: 'X-SDP-Timestamp', desc: '毫秒级 Unix 时间戳，参与签名计算' },
  { name: 'X-SDP-Signature', desc: '签名值：hex(HMAC_SHA256(secret, timestamp + "." + payload))' }
]
const HELP_FIELDS = [
  { field: 'event', desc: '事件类型，固定为 result.ready' },
  { field: 'deliveryId', desc: '投递 ID（wd_ 前缀），幂等去重键' },
  { field: 'timestamp', desc: '事件生成时间' },
  { field: 'demandId / demandName', desc: '采集需求 ID / 名称' },
  { field: 'jobId / jobName', desc: '采集任务 ID / 名称' },
  { field: 'batchNo / traceId', desc: '采集批次号 / 链路追踪 ID' },
  { field: 'rowCount / validCount', desc: '总行数 / 有效行数' },
  { field: 'duplicateCount / invalidCount', desc: '重复行数 / 无效行数' },
  { field: 'qualityScore / qualityPassed', desc: '质量评分 / 是否达标' },
  { field: 'collectTime', desc: '采集完成时间' }
]
const HELP_RETRY_RULES = [
  { item: '成功判定', desc: '接收端返回 HTTP 2xx 记为「成功」，并更新订阅的最近成功投递时间；非 2xx、网络异常或超时记为失败。' },
  { item: '失败自动重试', desc: '按指数退避自动重试：30s × 2^(n-1)，封顶 10 分钟；由定时任务轮询到期记录，默认每 10 秒扫描一次。' },
  { item: '最大尝试次数', desc: '默认最多 5 次（环境变量 SDP_WEBHOOK_MAX_ATTEMPTS 可调）；单次请求超时默认 5 秒（SDP_WEBHOOK_TIMEOUT_SECONDS 可调）。' },
  { item: '超限转人工', desc: '达到最大次数后转为「待人工处理」并触发 P2 告警（规则 ar_webhook_fail）。可在投递记录点击「重试」人工补偿，重试会清零尝试次数并立即投递。' },
  { item: '订阅状态影响', desc: '仅「启用」的订阅会接收新事件；订阅停用或删除后，其未完成的投递会转为「待人工处理」。' }
]
const HELP_STATUSES = [
  { status: '待投递', desc: '已生成投递记录，等待首次投递或下一轮轮询投递。' },
  { status: '成功', desc: '接收端返回 2xx，投递完成。' },
  { status: '失败', desc: '本次投递失败，已按退避策略安排下次重试时间。' },
  { status: '待人工处理', desc: '达到最大重试次数，或订阅已停用/删除；需人工排查后手动重试。' }
]
const HELP_PAYLOAD = `{
  "event": "result.ready",
  "deliveryId": "wd_8f3c2a1b",
  "timestamp": "2026-12-22T10:00:00",
  "demandId": "dm_1001",
  "demandName": "门店销售采集",
  "jobId": "jb_2001",
  "jobName": "每日销售同步",
  "batchNo": "bt_3001",
  "traceId": "tr_4001",
  "rowCount": 1200,
  "validCount": 1180,
  "duplicateCount": 10,
  "invalidCount": 10,
  "qualityScore": 98.33,
  "qualityPassed": true,
  "collectTime": "2026-12-22T09:59:58"
}`
const HELP_SAMPLES: Record<string, string> = {
  'Node.js': `const crypto = require('crypto')

// rawBody：原始请求体字符串，secret：创建/重置订阅时保存的密钥
const ts = req.headers['x-sdp-timestamp']
const sig = req.headers['x-sdp-signature']
const expected = crypto.createHmac('sha256', secret)
  .update(ts + '.' + rawBody)
  .digest('hex')

if (!sig || sig.length !== expected.length ||
    !crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(expected))) {
  return res.status(401).end()
}

// 通过后按 X-SDP-Delivery 去重，再处理 event 并返回 2xx
res.json({ ok: true })`,
  Java: `// Spring MVC 示例
String ts = request.getHeader("X-SDP-Timestamp");
String sig = request.getHeader("X-SDP-Signature");
String rawBody = readRawBody(request); // 原始请求体，勿重新序列化

Mac mac = Mac.getInstance("HmacSHA256");
mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
String expected = HexFormat.of().formatHex(
    mac.doFinal((ts + "." + rawBody).getBytes(StandardCharsets.UTF_8)));

if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
        sig.getBytes(StandardCharsets.UTF_8))) {
  response.setStatus(401);
  return;
}
// 通过后按 X-SDP-Delivery 去重，再处理 event 并返回 2xx
response.setStatus(200);`,
  Python: `import hashlib, hmac

ts = request.headers.get("X-SDP-Timestamp", "")
sig = request.headers.get("X-SDP-Signature", "")
raw_body = request.get_data(as_text=True)  # 原始请求体，勿重新序列化

expected = hmac.new(secret.encode(), (ts + "." + raw_body).encode(), hashlib.sha256).hexdigest()
if not hmac.compare_digest(expected, sig):
    return "", 401

# 通过后按 X-SDP-Delivery 去重，再处理 event 并返回 2xx
return {"ok": True}, 200`
}

const user = useUserStore()
const tab = ref('subs')
const loading = ref(false)
const subscriptions = ref<any[]>([])
const deliveries = ref<any[]>([])
const deliveryTotal = ref(0)
const deliveryQuery = reactive({ page: 1, pageSize: 10, subId: '', eventType: '', status: '' })
const testing = ref('')
const retrying = ref('')

const subDialog = ref(false)
const savingSub = ref(false)
const subForm = reactive({
  subId: '',
  name: '',
  url: '',
  events: ['result.ready'] as string[],
  secretPlain: '',
  status: '启用'
})

const secretDialog = ref(false)
const secretValue = ref('')

function parseEvents(raw?: string): string[] {
  if (!raw) return ['result.ready']
  try {
    const v = JSON.parse(raw)
    if (Array.isArray(v)) return v.map(String)
  } catch {
    // 兼容逗号分隔
  }
  return raw.split(/[,;]/).map((s) => s.trim()).filter(Boolean)
}

function deliveryTag(status: string) {
  if (status === '成功') return 'success'
  if (status === '待人工处理') return 'warning'
  if (status === '失败') return 'danger'
  return 'info'
}

function pretty(v: any) {
  if (v === undefined || v === null) return ''
  if (typeof v === 'string') {
    try {
      return JSON.stringify(JSON.parse(v), null, 2)
    } catch {
      return v
    }
  }
  try {
    return JSON.stringify(v, null, 2)
  } catch {
    return String(v)
  }
}

async function copy(text?: string) {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制到剪贴板')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

function canOperate(row: any) {
  return user.isAdmin || user.isOwner(row.ownerId)
}

async function loadSubscriptions() {
  try {
    subscriptions.value = await http.get('/webhooks/subscriptions')
  } catch {
    subscriptions.value = []
  }
}

async function loadDeliveries() {
  try {
    const data = await http.get<PageResult<any>>('/webhooks/deliveries', {
      page: deliveryQuery.page,
      pageSize: deliveryQuery.pageSize,
      subId: deliveryQuery.subId || undefined,
      eventType: deliveryQuery.eventType || undefined,
      status: deliveryQuery.status || undefined
    })
    deliveries.value = data.list
    deliveryTotal.value = data.total
  } catch {
    deliveries.value = []
    deliveryTotal.value = 0
  }
}

function searchDeliveries() {
  deliveryQuery.page = 1
  loadDeliveries()
}

function reloadAll() {
  loading.value = true
  Promise.all([loadSubscriptions(), loadDeliveries()]).finally(() => {
    loading.value = false
  })
}

function openSubDialog(row?: any) {
  if (row) {
    subForm.subId = row.subId
    subForm.name = row.name
    subForm.url = row.url
    subForm.events = parseEvents(row.events)
    subForm.secretPlain = ''
    subForm.status = row.status || '启用'
  } else {
    subForm.subId = ''
    subForm.name = ''
    subForm.url = ''
    subForm.events = ['result.ready']
    subForm.secretPlain = ''
    subForm.status = '启用'
  }
  subDialog.value = true
}

async function saveSub() {
  if (!subForm.name.trim()) {
    ElMessage.warning('请输入订阅名称')
    return
  }
  if (!subForm.url.trim()) {
    ElMessage.warning('请输入回调地址')
    return
  }
  const events = JSON.stringify(subForm.events.length ? subForm.events : ['result.ready'])
  savingSub.value = true
  try {
    if (subForm.subId) {
      await http.put(`/webhooks/subscriptions/${subForm.subId}`, {
        name: subForm.name.trim(),
        url: subForm.url.trim(),
        events,
        status: subForm.status
      })
      ElMessage.success('订阅已更新')
      subDialog.value = false
      await loadSubscriptions()
    } else {
      const res = await http.post<any>('/webhooks/subscriptions', {
        name: subForm.name.trim(),
        url: subForm.url.trim(),
        events,
        status: subForm.status,
        secretPlain: subForm.secretPlain.trim() || undefined
      })
      subDialog.value = false
      await loadSubscriptions()
      if (res?.secretPlain) {
        secretValue.value = res.secretPlain
        secretDialog.value = true
      } else {
        ElMessage.success('订阅已创建')
      }
    }
  } finally {
    savingSub.value = false
  }
}

async function testSub(row: any) {
  testing.value = row.subId
  try {
    const res = await http.post<any>(`/webhooks/subscriptions/${row.subId}/test`)
    if (res?.ok) {
      ElMessage.success(`测试投递成功（HTTP ${res.responseCode ?? '-'}）`)
    } else {
      ElMessage.warning(`测试投递未成功：${res?.error || res?.status || '接收端未响应'}`)
    }
    loadDeliveries()
  } finally {
    testing.value = ''
  }
}

async function resetSecret(row: any) {
  await ElMessageBox.confirm(`确认重置订阅「${row.name}」的签名密钥？旧密钥将立即失效。`, '重置密钥', {
    type: 'warning'
  })
  const res = await http.post<any>(`/webhooks/subscriptions/${row.subId}/reset-secret`)
  secretValue.value = res?.secretPlain || ''
  secretDialog.value = true
  loadSubscriptions()
}

async function toggleSub(row: any) {
  const enabled = row.status !== '启用'
  await http.post(`/webhooks/subscriptions/${row.subId}/toggle`, null, { enabled })
  ElMessage.success(enabled ? '订阅已启用' : '订阅已停用')
  loadSubscriptions()
}

async function removeSub(row: any) {
  await ElMessageBox.confirm(`确认删除订阅「${row.name}」及其投递记录？`, '删除确认', { type: 'warning' })
  await http.delete(`/webhooks/subscriptions/${row.subId}`)
  ElMessage.success('订阅已删除')
  loadSubscriptions()
  loadDeliveries()
}

async function retryDelivery(row: any) {
  retrying.value = row.deliveryId
  try {
    await http.post(`/webhooks/deliveries/${row.deliveryId}/retry`)
    ElMessage.success('已触发人工重试')
    loadDeliveries()
    loadSubscriptions()
  } finally {
    retrying.value = ''
  }
}

onMounted(reloadAll)
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.ev-tag {
  margin: 0 4px 2px 0;
}
.expand-box {
  padding: 4px 8px 8px;
}
.expand-line {
  font-size: 12px;
  margin-bottom: 6px;
}
.err-text {
  color: var(--sdp-danger);
}
.code-label {
  font-size: 12px;
  color: var(--sdp-muted);
  margin: 6px 0 4px;
}
.secret-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px dashed rgba(37, 99, 235, 0.35);
  border-radius: var(--sdp-radius-sm);
  background: rgba(37, 99, 235, 0.04);
}
.secret-text {
  flex: 1;
  word-break: break-all;
  font-size: 13px;
}
.mb {
  margin-bottom: 12px;
}
.wh-tabs {
  margin-top: -6px;
}
.help-wrap {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.help-title {
  font-size: 16px;
  font-weight: 600;
  margin-bottom: 8px;
}
.help-section {
  font-size: 14px;
  font-weight: 600;
  margin: 16px 0 8px;
}
.help-section:first-child {
  margin-top: 0;
}
.help-p {
  margin: 0 0 10px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--sdp-text-sub);
}
.help-steps,
.help-faq {
  margin: 0 0 4px;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.8;
  color: var(--sdp-text-sub);
}
.help-faq {
  list-style: none;
  padding-left: 0;
}
.help-steps li,
.help-faq li {
  margin-bottom: 4px;
}
.help-steps b,
.help-faq b {
  color: var(--sdp-text);
}
.code-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 12px;
}
.copy-btn {
  float: right;
  margin-bottom: 6px;
}
</style>
