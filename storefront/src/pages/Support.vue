<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AccountSidebar from '../AccountSidebar.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import BuyerChat from '../BuyerChat.vue'
import { useStore } from '../store.js'
import { mallError } from '../mallApi.js'
import { refundLabel, localTime, refundTypes, reasonNames, unavailableNames } from '../refundUi.js'

const route = useRoute()
const router = useRouter()
const store = useStore()
const order = ref(null)
const eligibility = ref(null)
const sale = ref(null)
const pageData = ref(null)
const page = ref(1)
const reason = ref('')
const reasonCode = ref('')
const type = ref('')
const received = ref('')
const supplement = ref('')
const carrier = ref('')
const trackingNo = ref('')
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const chat = computed(() => ['chat','order-support'].includes(route.name))
const chatTitle = ref('青橙客服')
const pageTitle = computed(() => ({ request: '申请售后', case: '售后详情', cases: '我的售后', chat: chatTitle.value, 'order-support': chatTitle.value })[route.name])
const typeOptions = computed(() => (eligibility.value?.options ?? []).map(item => item.type))
const canApply = computed(() => typeOptions.value.length > 0)
const deadline = computed(() => eligibility.value?.deadlineAt || order.value?.afterSaleDeadlineAt)
const unavailableMessage = computed(() =>
  deadline.value && Date.parse(deadline.value) <= Date.now()
    ? unavailableNames.AFTER_SALE_EXPIRED
    : '当前订单暂无可申请的售后服务。如果已提交申请，可在「我的售后」查看进度。',
)
const receivedOptions = computed(() => {
  const options = typeOptions.value
  return [
    ...(options.includes('INTERCEPT_REFUND') ? [['NO', '未收到或已拒收']] : []),
    ...(options.includes('RETURN_REFUND') ? [['YES', '已收到商品']] : []),
  ]
})
const availableTypes = computed(() => typeOptions.value.filter(item => {
  if (item === 'REFUND_ONLY' || !received.value) return true
  return item === (received.value === 'YES' ? 'RETURN_REFUND' : 'INTERCEPT_REFUND')
}))
const reasonOptions = computed(() => eligibility.value?.options.find(item => item.type === type.value)?.reasons ?? [])
const requiresNote = computed(() => reasonOptions.value.some(item => item.code === reasonCode.value && item.requiresNote))
watch(received, () => {
  if (!availableTypes.value.includes(type.value)) type.value = ''
  if (availableTypes.value.length === 1) type.value = availableTypes.value[0]
})
watch(type, () => { reasonCode.value = '' })

const last = computed(() => Math.max(1, Math.ceil((pageData.value?.total ?? 0) / 10)))
let requestId = 0
let pending

async function load(silent = false) {
  const id = ++requestId
  if (!silent) error.value = ''
  if (chat.value) return
  if (!silent) loading.value = true
  try {
    const routeId = encodeURIComponent(route.params.id ?? '')
    if (route.name === 'cases') {
      const data = await store.privateRequest('/after-sales?page=' + page.value + '&size=10')
      if (requestId === id) pageData.value = data
    } else if (route.name === 'request') {
      const [data, options] = await Promise.all([
        store.privateRequest('/orders/' + routeId),
        store.privateRequest('/orders/' + routeId + '/after-sales/options'),
      ])
      if (requestId === id) {
        order.value = data
        eligibility.value = options
        if (!typeOptions.value.includes(type.value)) type.value = ''
        if (typeOptions.value.length === 1 && !type.value) {
          type.value = typeOptions.value[0]
          if (type.value === 'RETURN_REFUND') received.value = 'YES'
          if (type.value === 'INTERCEPT_REFUND') received.value = 'NO'
        }
      }
    } else {
      const data = await store.privateRequest('/after-sales/' + routeId)
      if (requestId === id) sale.value = data
    }
  } catch (failure) {
    if (requestId === id && !silent && failure.name !== 'AbortError') error.value = mallError(failure, '暂时无法读取售后信息。')
  } finally { if (requestId === id) loading.value = false }
}

watch(() => route.fullPath, () => {
  page.value = 1
  order.value = null
  eligibility.value = null
  sale.value = null
  reason.value = ''
  type.value = ''
  received.value = ''
  reasonCode.value = ''
  supplement.value = ''
  carrier.value = ''
  trackingNo.value = ''
  pending = null
  void load()
}, { immediate: true })

let timer
onMounted(() => {
  timer = setInterval(() => {
    if (!document.hidden && route.name === 'case' && sale.value?.status === 'REFUNDING') void load(true)
  }, 5000)
})
onBeforeUnmount(() => { clearInterval(timer); requestId++ })

function turn(target) {
  page.value = target
  void load()
}

async function submit() {
  const text = reason.value.trim()
  if (!canApply.value || busy.value || !typeOptions.value.includes(type.value) || !reasonOptions.value.some(item => item.code === reasonCode.value) || (requiresNote.value && !text)) return
  const path = route.fullPath
  const body = { type: type.value, reasonCode: reasonCode.value, note: text || undefined }
  // 网络中断后，按原内容重试沿用同一个提交标识，后端可以找回已经创建的售后单。
  const signature = JSON.stringify(body)
  if (pending?.signature !== signature) pending = { signature, key: crypto.randomUUID() }
  busy.value = true
  error.value = ''
  try {
    const result = await store.privateRequest('/orders/' + encodeURIComponent(order.value.orderNo) + '/after-sales', {
      method: 'POST', headers: { 'Idempotency-Key': pending.key }, body,
    })
    if (route.fullPath === path) await router.replace({ name: 'case', params: { id: result.requestId } })
  } catch (failure) {
    if (route.fullPath !== path || failure.name === 'AbortError') return
    if (failure.status === 409) await load()
    error.value = failure.code === 'AFTER_SALE_EXPIRED' ? unavailableNames.AFTER_SALE_EXPIRED : mallError(failure, '暂时无法确认申请结果，可用原理由重试。')
  } finally { busy.value = false }
}
async function updateSale(action, body) {
  if (busy.value || !sale.value?.requestId) return
  const path = route.fullPath
  busy.value = true
  error.value = ''
  try {
    const result = await store.privateRequest('/after-sales/' + encodeURIComponent(sale.value.requestId) + action, { method: 'POST', body })
    if (route.fullPath !== path) return
    if (result?.requestId) sale.value = result
    await load(true)
    supplement.value = ''
    carrier.value = ''
    trackingNo.value = ''
  } catch (failure) {
    if (route.fullPath !== path || failure.name === 'AbortError') return
    if (failure.status === 409) await load(true)
    error.value = mallError(failure, '暂时无法确认提交结果，请刷新后核对。')
  } finally { busy.value = false }
}
</script>

<template>
  <Breadcrumbs :parents="[['我的账户', '/account'], ...(['case','request'].includes(route.name) ? [['我的售后','/after-sales']] : [])]" :current="pageTitle" />
  <h1 class="page-title">{{ pageTitle }}</h1>
  <div class="account-layout">
    <AccountSidebar />
    <BuyerChat v-if="chat" @title="chatTitle = $event" :key="route.fullPath" :order-no="route.name === 'chat' ? route.params.id : undefined"
      :request-id="typeof route.query.requestId === 'string' ? route.query.requestId : undefined" />
    <section v-else class="panel stack">
      <p v-if="error" role="alert">{{ error }} <button type="button" class="btn outline" @click="load()">刷新</button></p>
      <p v-if="loading" role="status">正在读取售后信息…</p>
      <template v-else-if="route.name === 'cases'">
        <p v-if="!pageData?.items.length">还没有售后记录。</p>
        <div v-for="item in pageData?.items" :key="item.requestId" class="between ruled">
          <div><b>{{ item.requestId }}</b><p>{{ item.orderNo }} · {{ refundLabel(item.status) }}</p></div>
          <strong>¥{{ item.amount ?? '—' }}</strong>
          <RouterLink class="btn outline" :to="{ name: 'case', params: { id: item.requestId } }">查看进度</RouterLink>
        </div>
        <div v-if="last > 1" class="between">
          <button class="btn outline" :disabled="page===1" @click="turn(page-1)">上一页</button><span>{{ page }} / {{ last }}</span>
          <button class="btn outline" :disabled="page===last" @click="turn(page+1)">下一页</button>
        </div>
      </template>
      <template v-else-if="route.name === 'request' && order">
        <h2>整单售后</h2>
        <p>订单 {{ order.orderNo }} · 订单金额 ¥{{ order.payable }}</p>
        <ul><li v-for="item in order.items" :key="item.productId">{{ item.name }} × {{ item.quantity }}</li></ul>
        <p v-if="deadline">申请截止　{{ localTime(deadline) }}</p>
        <form v-if="canApply && typeOptions.length" class="stack" @submit.prevent="submit">
          <label v-if="receivedOptions.length">是否收到商品
            <select v-model="received" required :disabled="busy"><option value="">请选择</option>
              <option v-for="[key, label] in receivedOptions" :key="key" :value="key">{{ label }}</option>
            </select>
          </label>
          <label>售后类型<select v-model="type" required :disabled="busy || (receivedOptions.length > 0 && !received)">
            <option value="">请选择</option><option v-for="key in availableTypes" :key="key" :value="key">{{ refundTypes[key] || key }}</option>
          </select></label>
          <label>申请原因<select v-model="reasonCode" required :disabled="busy || !type">
            <option value="">请选择</option><option v-for="item in reasonOptions" :key="item.code" :value="item.code">{{ item.label }}</option>
          </select></label>
          <label>补充说明<textarea v-model="reason" maxlength="1000" :required="requiresNote" rows="4" :disabled="busy"></textarea></label>
          <button class="btn" :disabled="busy || !type || !reasonCode || (requiresNote && !reason.trim())">提交售后申请</button>
        </form>
        <p v-else>{{ unavailableMessage }}</p>
        <RouterLink v-if="!canApply" :to="{ name: 'cases' }">查看我的售后 →</RouterLink>
        <RouterLink :to="{ name: 'chat', params: { id: order.orderNo } }">联系客服 →</RouterLink>
      </template>
      <template v-else-if="sale">
        <h2>{{ refundLabel(sale.status) }}</h2>
        <p>售后单 {{ sale.requestId }} · 订单 {{ sale.orderNo }}</p>
        <p>申请金额 ¥{{ sale.amount ?? '—' }}</p>
        <p>售后类型　{{ refundTypes[sale.type] || sale.requestType || '—' }}</p>
        <p>申请原因　{{ reasonNames[sale.reasonCode] || sale.reason || '—' }}</p>
        <p v-if="sale.buyerNote">申请说明　{{ sale.buyerNote }}</p>
        <p v-if="sale.supplementNote">已补充　{{ sale.supplementNote }}</p>
        <p v-if="sale.returnAddress">退货地址　{{ sale.returnAddress.name }} {{ sale.returnAddress.phone }}<br>{{ sale.returnAddress.address }}</p>
        <p v-if="sale.returnTrackingNo">退件物流　{{ sale.returnCarrier }} {{ sale.returnTrackingNo }}</p>
        <p v-if="sale.status === 'WAITING_INTERCEPT'">商家正在核实拦截或拒收退回，结果会在这里更新。</p>
        <p v-if="sale.returnTrackingNo && sale.status === 'RETURN_IN_TRANSIT'">已登记运单，等待商家收到退件并验收。</p>
        <p v-if="sale.returnReceivedAt">退件核实时间　{{ localTime(sale.returnReceivedAt) }}</p>
        <p v-if="sale.returnNote">退件核实说明　{{ sale.returnNote }}</p>
        <form v-if="sale.actions?.includes('SUPPLEMENT')" class="stack" @submit.prevent="updateSale('/supplement', { note: supplement.trim() })">
          <label>补充说明<textarea v-model="supplement" rows="3" maxlength="1000" required :disabled="busy"></textarea></label>
          <button class="btn" :disabled="busy || !supplement.trim()">提交补充说明</button>
        </form>
        <form v-if="sale.actions?.includes('SUBMIT_RETURN')" class="stack" @submit.prevent="updateSale('/return-shipment', { carrier: carrier.trim(), trackingNo: trackingNo.trim() })">
          <label>退件承运商<input v-model="carrier" maxlength="64" required :disabled="busy"></label>
          <label>退件运单号<input v-model.trim="trackingNo" maxlength="64" pattern="[A-Za-z0-9\-]+" required :disabled="busy"></label>
          <button class="btn" :disabled="busy || !carrier.trim() || !trackingNo.trim()">提交寄回信息</button>
        </form>
        <p>申请时间　{{ localTime(sale.createdAt) }}</p>
        <p v-if="sale.requestedDeadlineAt">申请时的售后截止　{{ localTime(sale.requestedDeadlineAt) }}</p>
        <p v-if="sale.reviewedAt">审核时间　{{ localTime(sale.reviewedAt) }}</p>
        <p v-if="sale.handlingNote">审核说明　{{ sale.handlingNote }}</p>
        <p v-if="sale.refundedAt">退款完成时间　{{ localTime(sale.refundedAt) }}</p>
        <div class="actions">
          <button class="btn outline" @click="load()">刷新进度</button>
          <RouterLink v-if="sale.orderNo" class="btn outline" :to="{ name: 'chat', params: { id: sale.orderNo }, query: { requestId: sale.requestId } }">联系客服</RouterLink>
        </div>
      </template>
    </section>
  </div>
</template>
