<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useStore } from './store.js'
import { mallError } from './mallApi.js'
import { useConversationHistory, useSupportEvents } from './supportSync.js'
import { localTime, refundLabel, refundTypes, reasonNames } from './refundUi.js'
import { orderStatuses } from './orderApi.js'

const props = defineProps({ orderNo: String, requestId: String })
const store = useStore()
const request = (path, method, body) => store.privateRequest('/support' + path, { method, body })
const history = useConversationHistory(request)
const { messages, older } = history
const conversation = ref(null)
const queue = ref(null)
const loading = ref(true)
const draft = ref('')
const input = ref(null)
const transcript = ref(null)

function resizeInput() {
  const field = input.value
  const log = transcript.value
  if (!field || !log) return
  const atBottom = log.scrollHeight - log.scrollTop - log.clientHeight < 4
  field.style.height = 'auto'
  field.style.height = field.scrollHeight + 'px'
  if (atBottom) log.scrollTop = log.scrollHeight
}
watch(draft, resizeInput, { flush: 'post' })
watch(input, (field, _, cleanup) => {
  if (!field) return
  let width
  const observer = new ResizeObserver(([entry]) => {
    if (width === entry.contentRect.width) return
    width = entry.contentRect.width
    resizeInput()
  })
  observer.observe(field)
  cleanup(() => observer.disconnect())
})
watch(() => messages.value.at(-1)?.seq, () => {
  const log = transcript.value
  if (log) log.scrollTop = log.scrollHeight
}, { flush: 'post' })
const card = ref(props.requestId ? { afterSaleRequestId: props.requestId }
  : props.orderNo ? { orderNo: props.orderNo } : null)
const picker = ref(null)
const sales = ref(!!props.requestId)
const page = ref(1)
const records = ref(null)
const pickerError = ref('')
let generation = 0

async function loadCards(afterSale, number = 1) {
  const current = ++generation
  sales.value = afterSale
  page.value = number
  records.value = null
  pickerError.value = ''
  try {
    const path = afterSale ? '/after-sales' : '/orders'
    const result = await store.privateRequest(path + '?size=10&page=' + number)
    if (current === generation) records.value = result
  } catch (failure) {
    if (current === generation) pickerError.value = mallError(failure, '加载失败，请重试。')
  }
}

function showCards() {
  picker.value.showModal()
  void loadCards(card.value ? !!card.value.afterSaleRequestId : sales.value)
}

function choose(row) {
  card.value = sales.value ? { afterSaleRequestId: row.requestId } : { orderNo: row.orderNo }
  picker.value.close()
  input.value.focus({ preventScroll: true })
}
const sending = ref(false)
const error = ref('')
let active = true
let refreshing = false
let refreshAgain = false
let pending
let readSeq = 0
const id = computed(() => conversation.value?.id)
const flow = computed(() => conversation.value?.status)
const workingDraft = ref(null)
const draftNotice = ref({})
const now = ref(Date.now())
const draftLabels = { SUBMITTED:'已关联售后单', EXPIRED:'申请草稿已失效', CANCELLED:'已取消草稿', PENDING_CONFIRMATION:'待你确认' }
const pendingDrafts = computed(() => messages.value.map(m => m.afterSaleDraft).filter(d => d?.status === 'PENDING_CONFIRMATION'))
watch(pendingDrafts, (rows, _, cleanup) => {
  now.value = Date.now()
  const next = Math.min(...rows.map(d => Date.parse(d.expiresAt)).filter(t => t > now.value))
  if (!Number.isFinite(next)) return
  const timer = setTimeout(() => { now.value = Date.now(); void refresh() }, next - now.value + 50)
  cleanup(() => clearTimeout(timer))
})
function draftState(row) {
  if (row.status !== 'PENDING_CONFIRMATION') return row.status
  return flow.value === 'AI_SERVING' && Date.parse(row.expiresAt) > now.value ? row.status : 'EXPIRED'
}
async function handleDraft(message, action) {
  const row = message.afterSaleDraft
  now.value = Date.now()
  if (sending.value || workingDraft.value || draftState(row) !== 'PENDING_CONFIRMATION') return
  workingDraft.value = row.draftId
  draftNotice.value = {}
  try {
    const result = await request('/conversations/' + id.value + '/after-sale-drafts/' + row.draftId + '/' + action,
      'POST', { version: row.version })
    if (!active) return
    const current = messages.value.find(m => m.seq === message.seq)
    if (current && current.afterSaleDraft.version <= result.version) current.afterSaleDraft = result
    draftNotice.value = { id: row.draftId, text: result.status === 'SUBMITTED'
      ? '请查看售后进度。如已有在办申请，将沿用原单。' : '草稿已取消，不影响正式售后单。' }
  } catch (failure) {
    if (!active) return
    draftNotice.value = { id: row.draftId, text: failure.status === 409
      ? failure.message || '申请条件已变化，请重新核对。'
      : mallError(failure, '操作结果暂未确认，请刷新后重试同一张卡片。') }
  } finally {
    await refresh()
    workingDraft.value = null
  }
}
const emit = defineEmits(['title'])
const title = computed(() => {
  if (flow.value === 'AI_SERVING') return '青橙智能客服'
  if (!conversation.value) return '青橙客服'
  return flow.value === 'ENDED' && conversation.value.aiEnabled ? '青橙智能客服' : '人工客服'
})
watch(title, value => emit('title', value), { immediate: true })

function updateConversation(next, state) {
  if (!active || next.id !== id.value || next.version < conversation.value.version) return
  conversation.value = next
  queue.value = state?.status === next.status ? state : null
  calibrate(queue.value || next)
}

async function handoff() {
  if (sending.value || flow.value !== 'AI_SERVING') return
  sending.value = true
  error.value = ''
  try {
    const next = await request('/conversations/' + id.value + '/handoff', 'POST', {
      roundNo: conversation.value.roundNo,
    })
    updateConversation(next)
  } catch (failure) {
    if (active) error.value = failure.status === 409
      ? '会话已变化，请查看最新接待状态。' : mallError(failure, '暂时无法转人工，请稍后重试。')
  } finally {
    await refresh()
    sending.value = false
  }
}

const seconds = ref(null)
const countdown = computed(() => [Math.floor(seconds.value / 60), seconds.value % 60]
  .map(value => String(value).padStart(2, '0')).join(':'))
let clock
let checkedDeadline

function calibrate(state) {
  clearInterval(clock)
  seconds.value = null
  const duration = Date.parse(state.autoEndAt) - Date.parse(state.serverTime)
  if (state.status !== 'SERVING' || !Number.isFinite(duration)) {
    checkedDeadline = null
    return
  }
  const deadline = performance.now() + duration
  function tick() {
    seconds.value = Math.max(0, Math.ceil((deadline - performance.now()) / 1000))
    if (seconds.value > 0) return
    clearInterval(clock)
    // 同一截止时间只主动复查一次，结束与否由服务端确认。
    if (checkedDeadline !== state.autoEndAt) {
      checkedDeadline = state.autoEndAt
      void refresh()
    }
  }
  clock = setInterval(tick, 1000)
  tick()
}

async function refresh() {
  if (!active || !id.value) return
  if (refreshing) { refreshAgain = true; return }
  refreshing = true
  try {
    const base = '/conversations/' + id.value
    const [current, state, newest] = await Promise.all([
      request(base),
      request(base + '/queue-status'),
      history.read(id.value),
    ])
    if (!active) return
    updateConversation(current, state)
    if (newest && Number(newest) > readSeq) {
      await request(base + '/read', 'PUT', { lastReadSeq: newest })
      readSeq = Number(newest)
    }
  } catch (failure) {
    if (active && failure.name !== 'AbortError') error.value = mallError(failure, '暂时无法同步聊天，请重试。')
  } finally {
    refreshing = false
    if (refreshAgain) { refreshAgain = false; void refresh() }
  }
}

async function open() {
  loading.value = true
  error.value = ''
  try {
    const opened = await request('/conversations', 'POST')
    if (!active) return
    conversation.value = opened
    await refresh()
  } catch (failure) {
    if (active) error.value = mallError(failure, '暂时无法打开客服会话。')
  } finally { if (active) loading.value = false }
}

const connection = useSupportEvents('/api/mall/support/ws', refresh)
onMounted(open)
onBeforeUnmount(() => { active = false; clearInterval(clock); history.reset() })

async function previous() {
  try { await history.read(id.value, true) }
  catch (failure) { if (active) error.value = mallError(failure, '暂时无法读取更早的消息。') }
}

function handleEnter(event) {
  if (event.shiftKey || event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  if (!event.repeat) void send()
}

async function send() {
  const body = draft.value.trim()
  if ((!body && !card.value) || sending.value || !id.value) return
  const data = { body, ...card.value }
  const signature = JSON.stringify(data)
  if (pending?.signature !== signature) pending = { signature, clientMessageId: crypto.randomUUID() }
  sending.value = true
  error.value = ''
  try {
    await request('/conversations/' + id.value + '/messages', 'POST', { ...data, clientMessageId: pending.clientMessageId })
    if (!active) return
    draft.value = ''
    card.value = null
    pending = null
    await refresh()
  } catch (failure) {
    if (active) error.value = mallError(failure, '发送结果暂未确认，可用原内容重试。')
  } finally { sending.value = false }
}

async function cancelQueue() {
  if (sending.value || !id.value) return
  sending.value = true
  error.value = ''
  try { await request('/conversations/' + id.value + '/cancel', 'POST') }
  catch (failure) { if (active) error.value = mallError(failure, '暂时无法取消排队。') }
  finally { sending.value = false; await refresh() }
}
</script>

<template>
  <section class="panel stack buyer-support" aria-label="客服会话">
    <header class="chat-head">
      <svg viewBox="0 0 24 24" aria-hidden="true">
        <path d="M3 14v-3a9 9 0 0 1 18 0v5a5 5 0 0 1-5 5h-3"/>
        <rect x="3" y="11" width="4" height="7" rx="2"/><rect x="17" y="11" width="4" height="7" rx="2"/>
        <path d="M9 13q3 3 6 0"/>
      </svg>
      <h2>{{ title }}</h2>
      <small :class="{ connected: connection === 'online' }">{{ connection === 'online' ? '实时连接' : '重连中 · 仍可发送' }}</small>
    </header>
    <p v-if="loading" role="status">正在打开会话…</p>
    <div v-if="error" role="alert">{{ error }} <button type="button" class="btn outline" @click="id ? refresh() : open()">重试同步</button></div>
    <template v-if="id">
      <div v-if="flow === 'AI_SERVING'" class="status waiting">
        <span role="status">{{ conversation.aiReplyPending ? '正在回复，你可以继续补充' : '可以继续提问，或发送订单和售后卡片' }}</span>
        <button type="button" class="text-button" :disabled="sending || !!workingDraft" @click="handoff">转人工客服</button>
      </div>
      <div v-else-if="flow === 'WAITING'" class="status waiting" role="status">
        <div>
          <strong>{{ queue?.position === 1 ? '你是下一位' : queue?.position ? '排在第 ' + queue.position + ' 位，前方 ' + queue.peopleAhead + ' 人' : '正在排队' }}</strong>
          <small>{{ queue?.servingSeatCount ?? 0 }} 名客服接待中 · {{ queue?.waitingCount ?? 0 }} 人排队<span v-if="queue?.onlineSeatCount === 0"> · 暂无客服可接入</span></small>
        </div>
        <button type="button" class="text-button" :disabled="sending" @click="cancelQueue">取消排队</button>
      </div>
      <div v-else-if="flow === 'SERVING'" class="status">
        <p>{{ queue?.ownerName || conversation?.ownerName || '客服' }}正在为你服务。</p>
        <small v-if="seconds > 0">若没有新问题，本次接待将在 <b class="countdown">{{ countdown }}</b> 后结束。</small>
        <small v-else-if="seconds === 0">正在确认接待状态…</small>
      </div>
      <p v-else-if="flow === 'LEFT_MESSAGE'" class="status" role="status">已为你保留留言，客服回复后可在这里查看。继续发送消息可重新排队。</p>
      <p class="status" v-else-if="flow === 'ENDED'" role="status">
        {{ messages.length ? '上次接待已结束，发送消息可重新咨询。' : '发送消息即可开始咨询。' }}
        <span v-if="conversation.aiEnabled">需要人工服务时，请发送“转人工”。</span>
      </p>
      <p v-else class="status">发送消息即可开始咨询，也可以继续查看历史消息。</p>
      <button v-if="older" type="button" class="text-button" @click="previous">加载更早消息</button>
      <div class="chat-body">
      <ol ref="transcript" class="buyer-messages" aria-label="聊天记录">
        <li v-for="item in messages" :key="item.seq" :class="{ mine: item.senderRole === 'BUYER', system: item.senderRole === 'SYSTEM' }">
          <small>{{ { BUYER:'我', AI:'青橙智能客服', SYSTEM:'接待通知' }[item.senderRole] || item.senderName || '人工客服' }} · {{ localTime(item.createdAt) }}</small>
          <p v-if="item.body">{{ item.body }}</p>
          <article v-for="row in item.afterSaleDraft ? [item.afterSaleDraft] : []" :key="row.draftId" class="application">
            <strong>整单售后 · {{ draftLabels[draftState(row)] || '请刷新状态' }}</strong>
            <b>{{ row.productName }}</b>
            <small>订单 {{ row.orderNo }}</small>
            <div>{{ refundTypes[row.type] }} · 申请金额 ¥{{ row.amount }}</div>
            <div>原因　{{ row.reasonLabel || reasonNames[row.reasonCode] }}</div>
            <div v-if="row.note" class="description">{{ row.note }}</div>
            <template v-if="draftState(row) === 'PENDING_CONFIRMATION'">
              <small>请在 {{ localTime(row.expiresAt) }} 前确认，提交后由商家审核。</small>
              <div class="draft-actions">
                <button class="btn" :disabled="sending || !!workingDraft" @click="handleDraft(item,'confirm')">确认提交申请</button>
                <button class="text-button" :disabled="sending || !!workingDraft" @click="handleDraft(item,'cancel')">取消草稿</button>
              </div>
            </template>
            <RouterLink v-if="row.status === 'SUBMITTED' && row.requestId" :to="{name:'case',params:{id:row.requestId}}">查看售后进度 →</RouterLink>
            <span v-if="draftNotice.id === row.draftId" role="status">{{ draftNotice.text }} <button class="text-button" @click="refresh">刷新</button></span>
          </article>
          <RouterLink v-if="item.orderCard" class="support-card" :to="{ name: 'order', params: { id: item.orderCard.orderNo } }">
            订单 {{ item.orderCard.orderNo }} <span v-if="item.orderCard.payable">· ¥{{ item.orderCard.payable }}</span> →
          </RouterLink>
          <RouterLink v-if="item.afterSaleCard" class="support-card" :to="{ name: 'case', params: { id: item.afterSaleCard.requestId } }">
            售后 {{ item.afterSaleCard.requestId }} →
          </RouterLink>
        </li>
      </ol>
      <form class="composer" @submit.prevent="send">
        <textarea ref="input" aria-label="消息" v-model="draft" @keydown.enter="handleEnter" rows="1" maxlength="2000" placeholder="输入你想咨询的问题" :readonly="sending"></textarea>
        <div class="attachment">
          <span v-if="card">{{ card.orderNo ? '订单 ' + card.orderNo : '售后 ' + card.afterSaleRequestId }}</span>
          <button type="button" :disabled="sending" @click="showCards">{{ card ? '更换' : '＋ 添加订单或售后卡片' }}</button>
          <button v-if="card" type="button" :disabled="sending" @click="card = null">移除</button>
        </div>
        <button type="submit" class="btn" :disabled="sending || (!draft.trim() && !card)">发送 <span aria-hidden="true">↑</span></button>
      </form>
      </div>
      <dialog ref="picker" class="picker" aria-label="选择要发送的卡片">
        <header>
          <button :aria-pressed="!sales" @click="loadCards(false)">我的订单</button>
          <button :aria-pressed="sales" @click="loadCards(true)">我的售后</button>
          <button class="close-picker" @click="picker.close()">关闭</button>
        </header>
        <div class="choices">
          <p v-if="pickerError" role="alert">{{ pickerError }} <button @click="loadCards(sales,page)">重试</button></p>
          <p v-else-if="!records" role="status">正在加载…</p>
          <p v-else-if="!records.items.length">暂无{{ sales ? '售后记录' : '订单' }}</p>
          <template v-else>
            <button v-for="row in records.items" :key="sales ? row.requestId : row.orderNo" @click="choose(row)">
              <strong>{{ sales ? refundLabel(row.status) : orderStatuses[row.status] || row.status }} · ¥{{ sales ? row.amount : row.payable }}</strong>
              <span v-if="sales">售后 {{ row.requestId }}</span>
              <span v-else>{{ row.items?.[0]?.name || row.items?.[0]?.productName }} {{ localTime(row.createdAt) }}</span>
              <small>订单 {{ row.orderNo }}</small>
            </button>
          </template>
        </div>
        <div v-if="page > 1 || records?.total > 10" class="pages">
          <button :disabled="page === 1" @click="loadCards(sales,page-1)">上一页</button>
          第 {{ page }} 页
          <button :disabled="!records || page * 10 >= records.total" @click="loadCards(sales,page+1)">下一页</button>
        </div>
      </dialog>
    </template>
  </section>
</template>

<style scoped>
.buyer-support {
  --pad: clamp(16px, 2vw, 28px);
  padding:0;
  gap:0;
  border:1px solid var(--line);
  border-radius:16px;
  overflow:hidden;
  box-shadow:0 6px 24px #213e3008;
}
.chat-head,.waiting { display:flex; align-items:center; gap:12px }
.chat-head { padding:18px var(--pad); border-bottom:1px solid #e9ece5 }
.chat-head svg { width:38px; height:38px; padding:8px; border-radius:50%; background:var(--ink); color:white; fill:none; stroke:currentColor; stroke-width:1.6; stroke-linecap:round }
.chat-head h2 { font:600 18px var(--sans) }
.chat-head small { margin-left:auto; font-size:13px }
.chat-head small::before { content:''; display:inline-block; width:7px; height:7px; border-radius:50%; margin-right:7px; background:#ad793c; vertical-align:2px }
.chat-head .connected::before { background:#48855b }
.status,.buyer-support>[role] { padding:12px var(--pad); font-size:14px; background:#eff3eb; overflow-wrap:anywhere }
.waiting { justify-content:space-between }
.waiting small { margin-left:16px; font-size:13px }
.waiting button { flex:none; font-size:13px; text-decoration:underline; text-underline-offset:4px; padding:5px 0 }
.countdown { font-variant-numeric:tabular-nums; color:var(--ink) }
.buyer-support>.text-button { align-self:center; margin-top:14px }
.chat-body { display:flex; flex-direction:column; height:clamp(360px,52dvh,620px) }
.buyer-messages { flex:1; min-height:0; overflow-y:auto; display:flex; flex-direction:column; gap:20px; list-style:none; margin:0; padding:24px var(--pad) }
.buyer-messages li { display:flex; flex-direction:column; align-items:flex-start; align-self:flex-start; gap:6px; max-width:76%; overflow-wrap:anywhere }
.buyer-messages small { font-size:12px; color:#68776e }
.buyer-messages p { white-space:pre-wrap; padding:10px 15px; border-radius:4px 15px 15px; background:#eff1ec; max-width:100% }
.buyer-messages .mine { align-self:flex-end; align-items:flex-end }
.mine p { background:var(--ink); color:white; border-radius:15px 4px 15px 15px }
.buyer-messages .system { align-self:center; align-items:center; text-align:center; gap:2px }
.system p { font-size:13px; background:none; padding:0; color:var(--sub) }
.support-card { padding:10px 14px; border:1px solid var(--line); border-radius:10px; font-size:14px; max-width:100% }
.application { display:grid; gap:7px; width:min(360px,100%); padding:15px; border:1px solid var(--line); border-radius:12px; background:#fafbf8; font-size:14px }
.application strong { color:var(--ink); padding-bottom:8px; border-bottom:1px solid var(--line) }
.application .description { white-space:pre-wrap }
.draft-actions { display:flex; align-items:center; flex-wrap:wrap; gap:8px }
.draft-actions .btn { min-height:38px; padding:7px 12px; border-radius:8px }
.composer { flex:none; margin:0 var(--pad) var(--pad); display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:end; gap:10px; padding:12px; border:1px solid #cbd6cb; border-radius:13px; background:#fafbf8 }
.composer:focus-within { border-color:#557864; box-shadow:0 0 0 3px #3655480c }
.composer textarea { width:100%; min-height:40px; max-height:160px; line-height:24px; resize:none; overflow-y:auto; background:none; border:none; padding:8px 4px; outline:none }
.attachment { grid-area:2/1/3/-1; display:flex; align-items:center; gap:8px; font-size:13px; overflow-wrap:anywhere }
.attachment button,.picker button { flex:none; border:none; background:transparent; color:var(--ink); font:inherit; cursor:pointer; padding:5px }
.attachment button:hover { text-decoration:underline }
.picker { width:min(480px,94vw); max-height:80dvh; margin:auto; border:0; border-radius:16px; padding:16px; color:var(--ink); font-size:14px }
.picker[open] { display:flex; flex-direction:column }
.picker::backdrop { background:#12291f66 }
.picker header,.picker .pages { display:flex; align-items:center; gap:8px }
.picker .pages { justify-content:center; padding-top:10px }
.picker .close-picker { margin-left:auto }
.picker button { border-radius:8px; padding:9px }
.picker button:hover,.picker button[aria-pressed=true] { background:#eaf0e7 }
.picker button:disabled { opacity:.45; cursor:default }
.choices { overflow:auto; margin-top:12px; border-top:1px solid var(--line) }
.choices p { padding:22px 8px }
.choices>button { display:grid; width:100%; text-align:left; gap:4px; overflow-wrap:anywhere; padding:13px 10px; border-bottom:1px solid var(--line) }
.composer .btn { grid-area:1/2; gap:9px; border-radius:9px; min-height:40px; padding:7px 16px }
@media(max-width:650px){
  .waiting small { display:block; margin:3px 0 0 }
  .chat-head { gap:7px; padding-block:14px }
  .chat-head h2 { font-size:16px }
  .chat-head small { font-size:12px }
  .buyer-messages li { max-width:90% }
  .composer { padding:8px; gap:6px }
  .composer .btn { padding-inline:12px }
}
</style>
