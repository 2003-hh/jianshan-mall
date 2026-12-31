<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { adminRefund } from './adminApi.js'
import { refundLabel, localTime, refundStatuses, refundTypes, reasonNames } from './refundUi.js'

const emit = defineEmits(['access-error'])
const status = ref('')
const page = ref(1)
const records = ref(null)
const selected = ref('')
const consultation = ref(null)
const consulting = ref(false)
const consultationError = ref('')
let consultationRevision = 0
function closeConsultation() {
  consultationRevision++
  consulting.value = false
  consultation.value = null
  consultationError.value = ''
}
watch(selected, closeConsultation, { flush: 'sync' })
onBeforeUnmount(closeConsultation)
async function showConsultation() {
  if (consulting.value) return
  const revision = ++consultationRevision
  consulting.value = true
  consultationError.value = ''
  try {
    const data = await adminRefund('/' + encodeURIComponent(selected.value) + '/support-messages')
    if (revision === consultationRevision) consultation.value = data.items
  } catch (failure) {
    if (revision !== consultationRevision) return
    if (failure.status === 401) handle(failure)
    consultationError.value = failure.status === 403 ? '当前账号无权查看关联咨询。' : '暂时无法读取咨询记录，请重试。'
  } finally {
    if (revision === consultationRevision) consulting.value = false
  }
}
const detail = ref(null)
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const note = ref('')
const lastPage = computed(() => Math.max(1, Math.ceil((records.value?.total || 0) / 10)))
const statuses = Object.keys(refundStatuses)
const decision = ref('')
const quickReason = ref('')
const returnAddress = ref('')
const returnName = ref('')
const returnPhone = ref('')
const inventory = ref('')
const decisions = {
  APPROVE: '同意申请', REQUEST_INFO: '请买家补充信息', REJECT: '驳回申请', CONFIRM_RETURN: '确认退回并退款',
}
const actions = computed(() => {
  if (!detail.value) return []
  const review = detail.value.reviewActions ?? []
  return [...review.filter(key => key in decisions), ...(detail.value.actions?.includes('CONFIRM_RETURN') ? ['CONFIRM_RETURN'] : [])]
})
const quickReasons = computed(() => {
  if (decision.value === 'REQUEST_INFO') return [
    ['NEED_DETAILS', '请补充商品问题及发生情况'],
    ['NEED_DETAILS', '请核对并提供实际收到的商品规格'],
    ...(detail.value?.type === 'REFUND_ONLY' ? [] : [['NEED_DELIVERY_INFO', '请补充或核对退件运单号']]),
    [null, '其他'],
  ]
  if (decision.value !== 'REJECT') return []
  if (detail.value?.status === 'WAITING_INTERCEPT') return [
    ['NO_RETURN_CONFIRMED', '尚未核实拦截或拒收包裹已退回'], [null, '其他'],
  ]
  if (['WAITING_RETURN', 'RETURN_IN_TRANSIT'].includes(detail.value?.status)) return [
    ['RETURN_MISMATCH', '核验信息与申请不符'], ['RETURN_MISMATCH', '退件非本单商品'],
    ['RETURN_MISMATCH', '退件存在缺件'], [null, '其他'],
  ]
  return [['NOT_ELIGIBLE', '核验信息与申请条件不符'], [null, '其他']]
})
const needsNote = computed(() => ['REJECT', 'REQUEST_INFO'].includes(decision.value))
const needsInventory = computed(() => decision.value === 'CONFIRM_RETURN')
const needsAddress = computed(() => decision.value === 'APPROVE' && detail.value?.type === 'RETURN_REFUND')
const decisionLabel = key => key === 'APPROVE'
  ? ({ RETURN_REFUND: '同意退货', INTERCEPT_REFUND: '同意拦截退回', REFUND_ONLY: '同意退款' }[detail.value?.type] || decisions[key])
  : key === 'CONFIRM_RETURN' && detail.value?.type === 'RETURN_REFUND' ? '验收退件并退款' : decisions[key]
watch(decision, () => { quickReason.value = ''; returnAddress.value = ''; returnName.value = ''; returnPhone.value = ''; inventory.value = '' })
let requestId = 0
let timer

function handle(failure) {
  if (failure.status === 401 || (failure.status === 403 && failure.code !== 'INVALID_CSRF_TOKEN')) {
    emit('access-error', failure)
  } else {
    error.value = failure.code === 'INVALID_CSRF_TOKEN' ? '安全令牌已刷新，请重试。' : failure.message || '暂时无法读取售后数据。'
  }
}

async function load(silent = false) {
  const id = ++requestId
  if (!silent) { loading.value = true; error.value = '' }
  try {
    if (selected.value) {
      const data = await adminRefund('/' + encodeURIComponent(selected.value))
      if (id === requestId) detail.value = data
    } else {
      const query = new URLSearchParams({ page: page.value, size: 10 })
      if (status.value) query.set('status', status.value)
      const data = await adminRefund('?' + query)
      if (id !== requestId) return
      records.value = data
      if (page.value > lastPage.value) { page.value = lastPage.value; return await load() }
    }
  } catch (failure) { if (id === requestId && !silent) handle(failure) }
  finally { if (id === requestId) loading.value = false }
}

function sync() {
  if (location.hash !== '#refunds' && !location.hash.startsWith('#refunds/')) return
  try { selected.value = location.hash.startsWith('#refunds/') ? decodeURIComponent(location.hash.slice(9)) : '' }
  catch { selected.value = '' }
  detail.value = null
  note.value = ''
  decision.value = ''
  notice.value = ''
  void load()
}
onMounted(() => {
  window.addEventListener('hashchange', sync)
  sync()
  timer = setInterval(() => {
    if (!document.hidden && !busy.value && detail.value?.status === 'REFUNDING') void load(true)
  }, 5000)
})
onBeforeUnmount(() => { requestId++; window.removeEventListener('hashchange', sync); clearInterval(timer) })

function turn(target) { page.value = target; void load() }

async function review() {
  const action = decision.value
  const explanation = note.value.trim()
  if (!actions.value.includes(action) || busy.value) return
  if (needsNote.value && !explanation) { error.value = '请填写具体说明。'; return }
  if (needsAddress.value && ![returnName.value, returnPhone.value, returnAddress.value].every(value => value.trim())) { error.value = '请填写退货地址。'; return }
  if (needsInventory.value && !inventory.value) { error.value = '请选择库存处置方式。'; return }
  if ((action === 'CONFIRM_RETURN' || (action === 'APPROVE' && detail.value.type === 'REFUND_ONLY')) &&
      !window.confirm('确认提交？符合退款条件时，系统随后向原支付渠道申请退款。')) return
  const [reasonCode, shortcut] = quickReasons.value.find(([, label]) => label === quickReason.value) ?? []
  const text = [reasonCode ? shortcut : '', explanation].filter(Boolean).join('：')
  if (text.length > 255) { error.value = '审核说明含快捷原因不得超过 255 字。'; return }
  const address = needsAddress.value ? { name: returnName.value.trim(), phone: returnPhone.value.trim(), address: returnAddress.value.trim() } : undefined
  // 审核申请和验收退件是两个动作：前者决定下一步，后者提交收货结果及库存处置。
  const ok = action === 'CONFIRM_RETURN'
    ? await write('/confirm-return', { restock: inventory.value === 'RESTOCK', note: text || undefined }, '退回已核实，请查看渠道确认进度。')
    : await write('/review', { decision: action, note: text || undefined, returnAddress: address, reasonCode: reasonCode || undefined }, '审核已提交，请查看最新进度。')
  if (ok) { note.value = ''; decision.value = '' }
}

async function write(suffix, body, message) {
  if (busy.value || !selected.value) return
  const id = selected.value
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await adminRefund('/' + encodeURIComponent(id) + suffix, 'POST', body)
    if (selected.value === id) { notice.value = message; await load(true); return true }
  } catch (failure) {
    if (selected.value !== id) return
    if ([404,409].includes(failure.status)) await load(true)
    handle(failure)
  } finally { busy.value = false }
}
</script>

<template>
  <div class="workspace">
    <div class="page-head"><div><h1>{{ selected ? '售后详情' : '售后审核' }}</h1><p v-if="selected">{{ selected }}</p></div><a v-if="selected" href="#refunds">返回退款审核</a></div>
    <section class="catalog" aria-label="退款处理">
      <div v-if="!selected" class="list-head">
        <label>退款状态<select v-model="status" @change="turn(1)"><option value="">全部状态</option><option v-for="key in statuses" :key="key" :value="key">{{ refundLabel(key) }}</option></select></label>
      </div>
      <p v-if="error" class="empty error" role="alert">{{ error }} <button type="button" @click="load()">刷新</button></p>
      <p v-if="loading" class="empty" role="status">正在读取售后记录…</p>
      <template v-else-if="!selected">
        <table v-if="records?.items.length">
          <thead><tr><th scope="col">申请号 / 订单号</th><th scope="col">状态</th><th scope="col">金额</th><th scope="col">申请时间</th><th scope="col">操作</th></tr></thead>
          <tbody><tr v-for="item in records.items" :key="item.requestId">
            <th scope="row">{{ item.requestId }}<br><small>{{ item.orderNo }}</small></th>
            <td data-label="状态">{{ refundLabel(item.status) }}</td><td data-label="金额">¥{{ item.amount ?? '—' }}</td>
            <td data-label="申请时间">{{ localTime(item.createdAt) }}</td>
            <td class="actions"><a :href="'#refunds/' + encodeURIComponent(item.requestId)">查看退款</a></td>
          </tr></tbody>
        </table>
        <p v-else-if="!error" class="empty">没有匹配的退款申请。</p>
        <footer class="list-pagination"><span>共 {{ records?.total || 0 }} 笔申请</span><div v-if="lastPage > 1" class="page-buttons">
          <button type="button" :disabled="page===1" @click="turn(page-1)">上一页</button><span>{{ page }} / {{ lastPage }}</span>
          <button type="button" :disabled="page===lastPage" @click="turn(page+1)">下一页</button></div>
        </footer>
      </template>
      <div v-else-if="detail" class="list-head refund-detail">
        <h2>{{ refundLabel(detail.status) }}</h2>
        <p>申请来源　{{ detail.source === 'AI_SUPPORT' ? '智能客服' : '普通申请' }}</p>
        <section v-if="detail.source === 'AI_SUPPORT' || detail.conversationId || detail.workflowId" class="consultation">
          <p v-if="detail.conversationId">关联会话　{{ detail.conversationId }}</p>
          <p v-if="detail.workflowId">工作流　{{ detail.workflowId }}</p>
          <button type="button" :disabled="consulting" @click="consultation ? closeConsultation() : showConsultation()">
            {{ consulting ? '正在读取…' : consultation ? '收起关联咨询' : '查看关联咨询' }}
          </button>
          <p v-if="consultationError" role="alert">{{ consultationError }}</p>
          <template v-if="consultation">
            <small>仅展示关联轮次最近 50 条消息 · 只读</small>
            <p v-if="!consultation.length">暂无关联咨询记录。</p>
            <ol v-else>
              <li v-for="message in consultation" :key="message.seq">
                <small>{{ { BUYER:'买家', SEAT:'人工坐席', AI:'青橙智能客服', SYSTEM:'接待通知' }[message.senderRole] }} · {{ localTime(message.createdAt) }}</small>
                <p v-if="message.body">{{ message.body }}</p>
                <div v-if="message.orderCard">订单 {{ message.orderCard.orderNo }} · ¥{{ message.orderCard.payable }}</div>
                <div v-if="message.afterSaleCard">售后 {{ message.afterSaleCard.requestId }} · {{ refundLabel(message.afterSaleCard.status) }}</div>
                <div v-if="message.afterSaleDraft">
                  申请草稿 · {{ message.afterSaleDraft.productName }} · {{ refundTypes[message.afterSaleDraft.type] }} · ¥{{ message.afterSaleDraft.amount }}
                  <p>{{ message.afterSaleDraft.reasonLabel }} {{ message.afterSaleDraft.note }}</p>
                </div>
              </li>
            </ol>
          </template>
        </section>
        <p><a :href="'#orders/' + encodeURIComponent(detail.orderNo)">订单 {{ detail.orderNo }} →</a></p>
        <p>申请金额 ¥{{ detail.amount ?? '—' }} · 申请时间 {{ localTime(detail.createdAt) }}</p>
        <p>售后类型　{{ refundTypes[detail.type] || detail.requestType || '—' }}</p>
        <p>申请原因　{{ reasonNames[detail.reasonCode] || detail.reason || '—' }}</p>
        <p v-if="detail.buyerNote">申请说明　{{ detail.buyerNote }}</p>
        <p v-if="detail.supplementNote">买家补充　{{ detail.supplementNote }}</p>
        <p v-if="detail.returnAddress">退货地址　{{ detail.returnAddress.name }} {{ detail.returnAddress.phone }}<br>{{ detail.returnAddress.address }}</p>
        <p v-if="detail.returnTrackingNo">退件物流　{{ detail.returnCarrier }} {{ detail.returnTrackingNo }}</p>
        <p v-if="detail.reviewedAt">审核时间　{{ localTime(detail.reviewedAt) }}</p>
        <p v-if="detail.handlingNote">审核说明　{{ detail.handlingNote }}</p>
        <p v-if="detail.refundNo">原路退款号　{{ detail.refundNo }}</p>
        <p v-if="detail.returnReceivedAt">退件核实时间　{{ localTime(detail.returnReceivedAt) }}</p>
        <p v-if="detail.returnNote">退件核实说明　{{ detail.returnNote }}</p>
        <p v-if="detail.restock != null">库存处置　{{ detail.restock ? '退件可售，恢复库存' : '退件不可售，不恢复库存' }}</p>
        <p v-if="detail.refundedAt">渠道确认时间　{{ localTime(detail.refundedAt) }}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <form v-if="actions.length" class="refund-detail" @submit.prevent="review">
          <label>处理动作<select v-model="decision" required :disabled="busy">
            <option value="">请选择</option><option v-for="key in actions" :key="key" :value="key">{{ decisionLabel(key) }}</option>
          </select></label>
          <label v-if="quickReasons.length">快捷原因<select v-model="quickReason" :disabled="busy">
            <option value="">请选择（可选）</option><option v-for="[, label] in quickReasons" :key="label">{{ label }}</option>
          </select></label>
          <label v-if="decision">具体说明<textarea v-model="note" rows="3" maxlength="255" :required="needsNote" :disabled="busy"></textarea></label>
          <template v-if="needsAddress">
            <label>退件收件人<input v-model="returnName" maxlength="64" required :disabled="busy"></label>
            <label>退件联系电话<input v-model="returnPhone" maxlength="32" required :disabled="busy"></label>
            <label>退货地址<textarea v-model="returnAddress" rows="3" maxlength="255" required :disabled="busy"></textarea></label>
          </template>
          <label v-if="needsInventory">库存处置<select v-model="inventory" required :disabled="busy">
            <option value="">请选择</option><option value="RESTOCK">退件合格，恢复可售库存</option><option value="NO_RESTOCK">退件不可售，不恢复库存</option>
          </select></label>
          <button class="primary" type="submit" :disabled="busy || !decision">提交处理</button>
        </form>
        <div class="page-buttons">
          <button v-if="detail.actions?.includes('RECHECK') || detail.canRecheck" type="button" :disabled="busy" @click="write('/recheck', undefined, '已请求重新查询渠道结果。')">重新查询渠道结果</button>
          <button type="button" :disabled="busy" @click="load()">刷新退款状态</button>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.refund-detail{display:grid;gap:10px}
.consultation { display:grid; gap:8px; padding:14px; background:#f3f5ef; border-radius:10px; overflow-wrap:anywhere; font-size:14px }
.consultation button { justify-self:start }
.consultation ol { list-style:none; padding:0 12px; margin:0; max-height:40dvh; overflow:auto; background:white; border-radius:8px }
.consultation li { padding:10px 0; border-bottom:1px solid #e2e7dd }
.consultation li p { white-space:pre-wrap }
.consultation small { color:var(--muted) }
.refund-detail textarea{max-width:36rem}
</style>
