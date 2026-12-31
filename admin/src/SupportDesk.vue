<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { adminSupport } from './adminApi.js'
import { useConversationHistory } from './supportSync.js'
import { refundLabel, localTime } from './refundUi.js'

const props = defineProps({ connection: String, revision: Number, userId: { type: String, required: true } })
const emit = defineEmits(['access-error'])
const history = useConversationHistory(adminSupport)
const { messages, older } = history
const handoffReasons = {
  USER_REQUEST: '用户主动要求人工', LOW_CONFIDENCE: '缺少可靠政策依据',
  POLICY_EXCEPTION: '特殊政策需要人工核实', HIGH_RISK_OPERATION: '高风险操作待人工处理',
  BUSINESS_UNAVAILABLE: '业务信息暂时无法核实', AGENT_TIMEOUT: '智能客服响应超时',
  AGENT_UNAVAILABLE: '智能客服暂不可用',
}
const seats = ref([])
const waiting = ref(null)
const mine = ref(null)
const left = ref(null)
const leftPage = ref(1)
const invitations = ref([])
const page = ref(1)
const selected = ref(null)
const detail = ref(null)
const error = ref('')
const localError = ref('')
const draft = ref('')
const cardOrder = ref('')
const cardSale = ref('')
const note = ref('')
const target = ref('')
const transferPanel = ref(null)
const seatPanel = ref(null)
const capacity = ref(1)
const capacityChanged = ref(false)
const busy = ref(false)
const selectedSeat = computed(() => seats.value.find(item => item.adminUserId === props.userId))
const activeSeats = computed(() => seats.value.filter(item => item.adminUserId !== props.userId && item.availability === 'ONLINE' && item.occupied < item.capacity))
const availabilityLabel = { ONLINE: '在线', AWAY: '暂离', OFFLINE: '离线' }
let active = true
let lastRead = 0
let pending
let refreshing = false
let again = false

function handle(failure, fallback) {
  if (!active) return ''
  if (failure.status === 401 || (failure.status === 403 && failure.code !== 'INVALID_CSRF_TOKEN')) {
    emit('access-error', failure)
    return ''
  }
  if (failure.code === 'INVALID_CSRF_TOKEN') return '安全令牌已刷新，请重试。'
  return failure.message || fallback
}

function clearConversation() {
  history.reset()
  selected.value = null
  detail.value = null
  draft.value = ''
  cardOrder.value = ''
  cardSale.value = ''
  target.value = ''
  note.value = ''
  pending = null
  lastRead = 0
}

async function refresh() {
  if (!active) return
  if (refreshing) { again = true; return }
  refreshing = true
  try {
    const [pool, queue, assigned, invites, messagesLeft] = await Promise.all([
      adminSupport('/seats'), adminSupport('/queue'),
      adminSupport('/conversations?scope=mine&page=' + page.value + '&size=10'), adminSupport('/transfers'),
      adminSupport('/conversations?scope=left&page=' + leftPage.value + '&size=10'),
    ])
    if (!active) return
    seats.value = pool
    waiting.value = queue
    mine.value = assigned
    left.value = messagesLeft
    const last = Math.max(1, Math.ceil(messagesLeft.total / 10))
    if (leftPage.value > last) {
      leftPage.value = last
      again = true
    }
    invitations.value = invites
    if (!capacityChanged.value) capacity.value = selectedSeat.value?.capacity ?? 1
    const id = selected.value
    if (!id) return
    const path = '/conversations/' + id
    try {
      const current = await adminSupport(path)
      if (!active || selected.value !== id) return
      if (detail.value?.id !== current.id || !(current.version < detail.value.version)) detail.value = current
      const latest = await history.read(id)
      if (latest && active && selected.value === id && Number(latest) > Math.max(lastRead, current.lastReadSeq || 0)) {
        await adminSupport(path + '/read', 'PUT', { lastReadSeq: latest })
        if (active && selected.value === id) lastRead = Number(latest)
      }
    } catch (failure) {
      if (!active || selected.value !== id) return
      if ([404,409].includes(failure.status)) {
        clearConversation()
        localError.value = '该会话已结束或已移交，接待列表已刷新。'
      } else localError.value = handle(failure, '暂时无法读取会话。')
    }
  } catch (failure) { error.value = handle(failure, '暂时无法刷新工作台。') }
  finally {
    refreshing = false
    if (again) { again = false; void refresh() }
  }
}

watch(() => props.revision, refresh)

function claim(id) {
  return act('/conversations/' + id + '/claim', 'POST', undefined, () => {
    page.value = 1
    clearConversation()
    selected.value = id
  })
}
onMounted(refresh)
onBeforeUnmount(() => { active = false; history.reset() })

function select(id) {
  clearConversation()
  localError.value = ''
  selected.value = id
  void refresh()
}

async function act(path, method = 'POST', body, success) {
  if (busy.value) return
  busy.value = true
  localError.value = ''
  error.value = ''
  try {
    await adminSupport(path, method, body)
    if (active) success?.()
  } catch (failure) { localError.value = handle(failure, '操作结果暂未确认，请刷新。') }
  finally { busy.value = false; await refresh() }
}

function setAvailability(availability) {
  return act('/seats/me/availability', 'PUT', { availability, capacity: Number(capacity.value) }, () => { capacityChanged.value = false })
}

const reply = ref(null)
const transcript = ref(null)

function resizeReply() {
  const field = reply.value
  const log = transcript.value
  if (!field || !log) return
  const pinned = log.scrollHeight - log.clientHeight - log.scrollTop < 5
  field.style.height = 'auto'
  field.style.height = field.scrollHeight + 'px'
  if (pinned) log.scrollTop = log.scrollHeight
}

watch(draft, resizeReply, { flush: 'post' })
watch(reply, (field, _, cleanup) => {
  if (!field) return
  let width
  const observer = new ResizeObserver(([entry]) => {
    if (width === entry.contentRect.width) return
    width = entry.contentRect.width
    resizeReply()
  })
  observer.observe(field)
  cleanup(() => observer.disconnect())
})
watch(() => messages.value.at(-1)?.seq, () => {
  const log = transcript.value
  if (log) log.scrollTop = log.scrollHeight
}, { flush: 'post' })

function handleEnter(event) {
  if (event.shiftKey || event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  if (!event.repeat && !busy.value) event.currentTarget.form.requestSubmit()
}

function send() {
  if (!detail.value || !draft.value.trim()) return
  const data = { body: draft.value.trim(), orderNo: cardOrder.value.trim() || undefined, afterSaleRequestId: cardSale.value.trim() || undefined }
  const signature = JSON.stringify(data)
  if (pending?.signature !== signature) pending = { signature, clientMessageId: crypto.randomUUID() }
  return act('/conversations/' + detail.value.id + '/messages', 'POST', { ...data, clientMessageId: pending.clientMessageId }, () => {
    draft.value = ''; cardOrder.value = ''; cardSale.value = ''; pending = null
  })
}
function transfer() {
  if (!detail.value || !target.value) return
  return act('/conversations/' + detail.value.id + '/transfers', 'POST', {
    targetSeatId: target.value, note: note.value.trim(), version: detail.value.version,
  }, () => { target.value = ''; note.value = ''; transferPanel.value?.close() })
}
function invitation(item, action) {
  return act('/transfers/' + item.id + '/' + action, 'POST', undefined, () => {
    if (action === 'accept') select(item.conversationId)
  })
}
async function loadOlder() {
  try { await history.read(selected.value, true) }
  catch (failure) { localError.value = handle(failure, '无法读取更早的消息。') }
}
</script>

<template>
  <div class="workspace desk">
    <div class="desk-bar">
      <h1>客服消息</h1>
      <span class="network" :class="{ connected:connection === 'online' }">{{ connection === 'online' ? '实时连接' : '连接恢复中' }}</span>
      <div class="tools">
        <span v-if="selectedSeat">{{ availabilityLabel[selectedSeat.availability] }} · 接待 {{ selectedSeat.occupied }}/{{ selectedSeat.capacity }}</span>
        <button @click="seatPanel.showModal()">坐席设置</button>
        <button @click="error = ''; refresh()">刷新</button>
        <button v-if="selectedSeat?.availability === 'ONLINE'" :disabled="busy" @click="setAvailability('AWAY')">设为暂离</button>
        <button v-else class="primary" :disabled="busy" @click="setAvailability('ONLINE')">上线接待</button>
      </div>
    </div>
    <p v-if="error || localError" class="error" role="alert">{{ error || localError }}</p>
    <dialog ref="seatPanel" class="editor" aria-label="坐席设置">
      <header><h2>坐席设置</h2><button @click="seatPanel.close()">关闭</button></header>
      <p v-if="error || localError" class="error" role="alert">{{ error || localError }}</p>
      <form class="support-controls" @submit.prevent="setAvailability(selectedSeat?.availability === 'ONLINE' ? 'ONLINE' : 'AWAY')">
        <label>接待容量<input v-model.number="capacity" @input="capacityChanged = true" type="number" min="1" max="20" required></label>
        <button type="submit" :disabled="busy">保存容量</button>
      </form>
      <ul class="support-plain"><li v-for="seat in seats" :key="seat.adminUserId">
        {{ seat.displayName }}{{ seat.adminUserId === userId ? '（我）' : '' }} · {{ availabilityLabel[seat.availability] }} · {{ seat.occupied }}/{{ seat.capacity }}{{ seat.occupied >= seat.capacity ? ' · 满员' : '' }}
      </li></ul>
    </dialog>
    <div class="support-columns catalog">
      <aside class="inbox">
        <section class="catalog list-head support-block">
          <h2>我的接待 · {{ mine?.total ?? 0 }}</h2>
          <p v-if="!mine?.items.length">暂无接待中的会话。</p>
          <button v-for="item in mine?.items" :key="item.id" :aria-pressed="selected === item.id" type="button" @click="select(item.id)">
            <span class="avatar" aria-hidden="true">{{ item.buyerName?.slice(0,1) || '客' }}</span>
            <b>{{ item.buyerName }}</b><small v-if="item.needsReply">待回复</small><span v-if="item.unreadCount" class="unread">{{ item.unreadCount }}</span>
          </button>
          <div v-if="mine?.total > 10" class="page-buttons">
            <button type="button" :disabled="page === 1" @click="page--; refresh()">上一页</button><span>第 {{ page }} 页</span>
            <button type="button" :disabled="page * 10 >= mine.total" @click="page++; refresh()">下一页</button>
          </div>
        </section>
        <section class="catalog list-head support-block">
          <h2>客户等待池</h2><p>{{ waiting?.waitingCount ?? 0 }} 人排队 · {{ waiting?.servingSeatCount ?? 0 }} 名客服接待中</p>
          <ul class="support-plain"><li v-for="item in waiting?.items" :key="item.conversationId">
            第 {{ item.position }} 位 · {{ item.buyerName }} · {{ localTime(item.queuedAt) }}
          </li></ul>
        </section>
        <section class="catalog list-head support-block">
          <h2>待回复留言 · {{ left?.total ?? 0 }}</h2>
          <p v-if="!left?.items.length">暂无待回复留言。</p>
          <div v-for="item in left?.items" :key="item.id" class="support-controls">
            <span>{{ item.buyerName }} · 会话 {{ item.id }}</span>
            <button type="button" class="primary" :disabled="busy" @click="claim(item.id)">认领并回复</button>
          </div>
          <div v-if="left?.total > 10" class="page-buttons">
            <button :disabled="busy || leftPage === 1" @click="leftPage--; refresh()">上一页</button>
            <span>第 {{ leftPage }} 页</span>
            <button :disabled="busy || leftPage * 10 >= left.total" @click="leftPage++; refresh()">下一页</button>
          </div>
        </section>
        <section class="catalog list-head support-block"><h2>转接邀请</h2>
          <p v-if="!invitations.length">暂无待处理邀请。</p>
          <article v-for="item in invitations" :key="item.id" class="support-block">
            <strong>会话 {{ item.conversationId }} · {{ item.targetSeatId === userId ? '收到邀请' : '等待对方接受' }}</strong>
            <p v-if="item.note">内部交接说明　{{ item.note }}</p><small>到期 {{ localTime(item.expiresAt) }}</small>
            <div class="shipment-actions">
              <template v-if="item.targetSeatId === userId">
                <button type="button" :disabled="busy" @click="invitation(item,'accept')">接受转接</button>
                <button type="button" :disabled="busy" @click="invitation(item,'reject')">拒绝转接</button>
              </template>
              <button v-else type="button" :disabled="busy" @click="invitation(item,'withdraw')">撤回邀请</button>
            </div>
          </article>
        </section>
      </aside>
      <section class="conversation">
        <header class="chat-head">
          <h2>{{ detail?.buyerName || '会话详情' }}</h2>
          <small v-if="detail">{{ detail.needsReply ? '待回复' : '接待中' }}</small>
          <div v-if="detail" class="tools">
            <button :disabled="busy" @click="transferPanel.showModal()">转接</button>
            <button type="button" :disabled="busy" @click="act('/conversations/' + detail.id + '/end', 'POST', undefined, clearConversation)">结束接待</button>
          </div>
        </header>
        <p v-if="!detail" class="placeholder">从「我的接待」中选择客户。</p>
        <template v-else>
          <small v-if="detail.handoffReason">转人工原因 · {{ handoffReasons[detail.handoffReason] || '需要人工跟进' }}</small>
          <button v-if="older" type="button" @click="loadOlder">加载更早消息</button>
          <div class="chat-body">
          <ol ref="transcript" aria-label="客户消息" class="work-messages">
            <li v-for="message in messages" :key="message.seq" :class="{ ai: message.senderRole === 'AI', mine: message.senderRole === 'SEAT', system: message.senderRole === 'SYSTEM' }">
              <small>{{ { BUYER:'买家', AI:'青橙智能客服', SEAT:'人工坐席', SYSTEM:'接待通知' }[message.senderRole] }} · {{ localTime(message.createdAt) }}</small>
              <p v-if="message.body">{{ message.body }}</p>
              <a v-if="message.orderCard" target="_blank" rel="noopener" :href="'#orders/' + encodeURIComponent(message.orderCard.orderNo)">
                订单 {{ message.orderCard.orderNo }} · ¥{{ message.orderCard.payable }} →
              </a>
              <a v-if="message.afterSaleCard" target="_blank" rel="noopener" :href="'#refunds/' + encodeURIComponent(message.afterSaleCard.requestId)">
                售后 {{ message.afterSaleCard.requestId }} · {{ refundLabel(message.afterSaleCard.status) }} →
              </a>
            </li>
          </ol>
          <form class="composer" @submit.prevent="send">
            <textarea ref="reply" v-model="draft" aria-label="回复买家" placeholder="回复买家…" maxlength="2000"
              rows="1" required :readonly="busy" @keydown.enter="handleEnter"></textarea>
            <button class="primary" type="submit" :disabled="busy || !draft.trim()">发送 ↑</button>
            <details><summary>添加订单或售后卡片</summary>
              <label>关联订单号<input v-model="cardOrder" maxlength="255"></label>
              <label>关联售后号<input v-model="cardSale" maxlength="255"></label>
            </details>
          </form>
          </div>
          <dialog ref="transferPanel" class="editor" aria-label="转接给其他坐席">
            <header><h2>转接给其他坐席</h2><button @click="transferPanel.close()">关闭</button></header>
            <p v-if="localError || error" class="error" role="alert">{{ localError || error }}</p>
            <form class="support-block" @submit.prevent="transfer">
            <label>目标坐席<select v-model="target" required>
              <option value="">选择可接待坐席</option>
              <option v-for="seat in activeSeats" :key="seat.adminUserId" :value="seat.adminUserId">{{ seat.displayName }}</option>
            </select></label>
            <label>仅坐席可见的交接说明<textarea v-model="note" rows="2" maxlength="500"></textarea></label>
            <button type="submit" :disabled="busy || !target">发出转接邀请</button>
            </form>
          </dialog>

        </template>
      </section>
    </div>
  </div>
</template>

<style scoped>
.desk { padding-block:22px; font-size:14px; max-width:1640px }
.desk-bar,.tools,.inbox button[aria-pressed] { display:flex; align-items:center; gap:10px }
.desk-bar,.tools { flex-wrap:wrap }
.desk-bar { margin-bottom:18px; gap:16px }
.desk h1 { font-size:30px }
.network,.tools span,.inbox p { color:var(--muted); font-size:13px }
.network::before { content:''; display:inline-block; width:7px; height:7px; border-radius:50%; background:#bd8042; margin-right:6px }
.connected::before { background:#49885b }
.tools { margin-left:auto; gap:7px }
.tools button { font-size:13px; padding:6px 12px; min-height:34px }
.support-columns { display:grid; grid-template-columns:clamp(280px,24vw,355px) minmax(0,1fr); height:calc(100dvh - 172px); min-height:510px }
.inbox,.work-messages { overflow-y:auto; scrollbar-width:thin; scrollbar-color:#c2cfc4 transparent }
.inbox { background:#f7f8f3; border-right:1px solid var(--line) }
.inbox .catalog { background:transparent; border:0; border-bottom:1px solid var(--line); border-radius:0; margin:0; padding:20px; overflow-wrap:anywhere }
.inbox h2 { font-size:15px }
.inbox button[aria-pressed] { padding:12px; background:transparent; text-align:left; border:0 }
.inbox button[aria-pressed=true] { background:#e1ebe0; box-shadow:inset 3px 0 var(--green) }
.inbox button[aria-pressed]:hover { background:#eaf0e7 }
.avatar,.unread { border-radius:50%; background:var(--green); color:white; display:grid; place-items:center; width:34px; height:34px; flex:none }
.inbox button small { margin-left:auto; color:#815529 }
.unread { width:auto; min-width:20px; height:20px; font-size:12px; padding-inline:4px }
.conversation { min-height:0; display:flex; flex-direction:column; padding:18px 22px; gap:10px; background:white }
.conversation h2 { font-size:18px }
.conversation > button { align-self:center; border:0; font-size:13px; color:var(--muted); min-height:26px; padding:3px }
.placeholder { margin:auto; color:var(--muted) }
.editor .support-plain { margin-top:18px }
.chat-head { flex-wrap:wrap }
.support-block{display:grid;gap:10px;margin-bottom:12px}
.support-controls{display:flex;flex-wrap:wrap;align-items:end;gap:8px}
.support-controls input{max-width:7rem}
.support-plain,.work-messages{list-style:none;padding:0;margin:0}
.support-plain li{padding:8px 10px;background:#eff2ea;margin-bottom:5px;overflow-wrap:anywhere}
.chat-head { display:flex; align-items:center; justify-content:space-between; gap:10px; border-bottom:1px solid var(--line); padding-bottom:14px; overflow-wrap:anywhere }
.chat-head small { background:#e7eee4; padding:4px 10px; border-radius:20px; white-space:nowrap }
.chat-body { display:flex; flex-direction:column; flex:1; min-height:0; min-width:0 }
.work-messages { flex:1; min-height:0; overflow-y:auto; padding:10px 8px 18px; display:flex; flex-direction:column; gap:16px }
.work-messages li { display:flex; flex-direction:column; align-items:flex-start; align-self:flex-start; max-width:78%; gap:5px; overflow-wrap:anywhere }
.work-messages small { color:var(--muted); font-size:12px }
.work-messages p { white-space:pre-wrap; background:#eef1eb; border-radius:4px 14px 14px; padding:10px 14px; max-width:100% }
.work-messages .mine { align-self:flex-end; align-items:flex-end }
.work-messages .ai { align-self:flex-end; align-items:flex-end }
.work-messages .ai p { background:#f6f2e8; border-radius:14px 4px 14px 14px }
.mine p { background:var(--green); color:white; border-radius:14px 4px 14px 14px }
.work-messages .system { align-self:center; align-items:center; text-align:center; gap:2px }
.system p { background:none; color:var(--muted); font-size:13px; padding:0 }
.work-messages a { max-width:100%; font-size:14px; padding:10px; border:1px solid var(--line); border-radius:8px }
.composer { display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:end; gap:8px; background:#fafbf8; border:1px solid #cbd6cb; border-radius:14px; padding:10px }
.composer:focus-within { border-color:#557864; box-shadow:0 0 0 3px #3655480c }
.composer textarea { min-height:40px; max-height:160px; line-height:24px; resize:none; overflow-y:auto; padding:8px 4px; border:0; outline:none; background:none }
.composer button { min-height:40px }
.composer details { grid-column:1/-1; font-size:13px; color:var(--muted); padding:4px }
.composer summary { cursor:pointer; width:fit-content }
.composer label { margin-top:8px }
@media(max-width:600px){.work-messages li{max-width:90%}.composer{padding:7px}}
.shipment-actions{display:flex;flex-wrap:wrap;gap:8px}
@media(max-width:1050px){.support-columns{height:calc(100dvh - 218px)}.conversation{padding:14px}}
@media(max-width:760px){
  .desk-bar .tools { margin-left:0 }
  .support-columns { grid-template-columns:1fr; height:auto }
  .inbox { max-height:32dvh; border-right:0; border-bottom:1px solid var(--line) }
  .inbox .catalog { padding:14px }
  .conversation { height:75dvh; min-height:490px }
  .chat-head { gap:6px }
  .chat-head .tools button { padding:5px 8px }
}
</style>
