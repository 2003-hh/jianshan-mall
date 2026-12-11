<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { adminSupport } from './adminApi.js'
import { useConversationHistory, useSupportEvents } from './supportSync.js'
import { refundLabel, localTime } from './refundUi.js'

const props = defineProps({ userId: { type: String, required: true } })
const emit = defineEmits(['access-error'])
const history = useConversationHistory(adminSupport)
const { messages, older } = history
const seats = ref([])
const waiting = ref(null)
const mine = ref(null)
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
    const [pool, queue, assigned, invites] = await Promise.all([
      adminSupport('/seats'), adminSupport('/queue'),
      adminSupport('/conversations?scope=mine&page=' + page.value + '&size=10'), adminSupport('/transfers'),
    ])
    if (!active) return
    seats.value = pool
    waiting.value = queue
    mine.value = assigned
    invitations.value = invites
    if (!capacityChanged.value) capacity.value = selectedSeat.value?.capacity ?? 1
    const id = selected.value
    if (!id) return
    const path = '/conversations/' + id
    try {
      const current = await adminSupport(path)
      if (!active || selected.value !== id) return
      detail.value = current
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

const connection = useSupportEvents('/api/admin/support/ws', refresh)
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
  }, () => { target.value = ''; note.value = '' })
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
  <div class="workspace">
    <div class="page-head"><div><h1>客服消息</h1><p>{{ connection === 'online' ? '实时连接' : '实时连接重连中' }}</p></div>
      <button type="button" @click="error = ''; refresh()">刷新工作台</button>
    </div>
    <p v-if="error || localError" class="error" role="alert">{{ error || localError }}</p>
    <section class="catalog list-head support-block">
      <h2>坐席池</h2>
      <form class="support-controls" @submit.prevent="setAvailability(selectedSeat?.availability === 'ONLINE' ? 'ONLINE' : 'AWAY')">
        <label>接待容量<input v-model.number="capacity" @input="capacityChanged = true" type="number" min="1" max="20" required></label>
        <button type="submit" :disabled="busy">保存容量</button>
        <button type="button" class="primary" :disabled="busy" @click="setAvailability('ONLINE')">上线接待</button>
        <button type="button" :disabled="busy" @click="setAvailability('AWAY')">设为暂离</button>
      </form>
      <ul class="support-plain"><li v-for="seat in seats" :key="seat.adminUserId">
        {{ seat.displayName }}{{ seat.adminUserId === userId ? '（我）' : '' }} · {{ availabilityLabel[seat.availability] }} · {{ seat.occupied }}/{{ seat.capacity }}{{ seat.occupied >= seat.capacity ? ' · 满员' : '' }}
      </li></ul>
    </section>
    <div class="support-columns">
      <div class="support-block">
        <section class="catalog list-head support-block">
          <h2>客户等待池</h2><p>{{ waiting?.waitingCount ?? 0 }} 人排队 · {{ waiting?.servingSeatCount ?? 0 }} 名客服接待中</p>
          <ul class="support-plain"><li v-for="item in waiting?.items" :key="item.conversationId">
            第 {{ item.position }} 位 · {{ item.buyerName }} · {{ localTime(item.queuedAt) }}
          </li></ul>
        </section>
        <section class="catalog list-head support-block">
          <h2>我的接待</h2>
          <p v-if="!mine?.items.length">暂无接待中的会话。</p>
          <button v-for="item in mine?.items" :key="item.id" :aria-pressed="selected === item.id" type="button" @click="select(item.id)">
            {{ item.buyerName }} <span v-if="item.needsReply">· 待回复</span><span v-if="item.unreadCount"> · {{ item.unreadCount }} 条未读</span>
          </button>
          <div v-if="mine?.total > 10" class="page-buttons">
            <button type="button" :disabled="page === 1" @click="page--; refresh()">上一页</button><span>第 {{ page }} 页</span>
            <button type="button" :disabled="page * 10 >= mine.total" @click="page++; refresh()">下一页</button>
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
      </div>
      <section class="catalog list-head support-block">
        <h2>{{ detail?.buyerName || '会话详情' }}</h2>
        <p v-if="!detail">从「我的接待」中选择客户。</p>
        <template v-else>
          <button v-if="older" type="button" @click="loadOlder">加载更早消息</button>
          <ol aria-label="客户消息" class="work-messages">
            <li v-for="message in messages" :key="message.seq" :class="{ mine: message.senderRole === 'SEAT' }">
              <small>{{ { BUYER:'买家', SEAT:'坐席', SYSTEM:'接待通知' }[message.senderRole] }} · {{ localTime(message.createdAt) }}</small>
              <p>{{ message.body }}</p>
              <a v-if="message.orderCard" target="_blank" rel="noopener" :href="'#orders/' + encodeURIComponent(message.orderCard.orderNo)">
                订单 {{ message.orderCard.orderNo }} · ¥{{ message.orderCard.payable }} →
              </a>
              <a v-if="message.afterSaleCard" target="_blank" rel="noopener" :href="'#refunds/' + encodeURIComponent(message.afterSaleCard.requestId)">
                售后 {{ message.afterSaleCard.requestId }} · {{ refundLabel(message.afterSaleCard.status) }} →
              </a>
            </li>
          </ol>
          <form class="support-block" @submit.prevent="send">
            <label>回复买家<textarea v-model="draft" maxlength="2000" rows="3" required :disabled="busy"></textarea></label>
            <details><summary>添加订单或售后卡片</summary>
              <label>关联订单号<input v-model="cardOrder" maxlength="255"></label>
              <label>关联售后号<input v-model="cardSale" maxlength="255"></label>
            </details>
            <button class="primary" type="submit" :disabled="busy || !draft.trim()">发送回复</button>
          </form>
          <form class="support-block" @submit.prevent="transfer">
            <h3>转接给其他坐席</h3>
            <label>目标坐席<select v-model="target" required>
              <option value="">选择可接待坐席</option>
              <option v-for="seat in activeSeats" :key="seat.adminUserId" :value="seat.adminUserId">{{ seat.displayName }}</option>
            </select></label>
            <label>仅坐席可见的交接说明<textarea v-model="note" rows="2" maxlength="500"></textarea></label>
            <button type="submit" :disabled="busy || !target">发出转接邀请</button>
          </form>
          <button type="button" :disabled="busy" @click="act('/conversations/' + detail.id + '/end', 'POST', undefined, clearConversation)">结束接待</button>
        </template>
      </section>
    </div>
  </div>
</template>

<style scoped>
.support-columns{display:grid;grid-template-columns:minmax(245px,.8fr) minmax(0,1.5fr);gap:16px;align-items:start}
.support-block{display:grid;gap:10px;margin-bottom:12px}
.support-controls{display:flex;flex-wrap:wrap;align-items:end;gap:8px}
.support-controls input{max-width:7rem}
.support-plain,.work-messages{list-style:none;padding:0;margin:0}
.support-plain li,.work-messages li{padding:8px 10px;background:#eff2ea;margin-bottom:5px;overflow-wrap:anywhere}
.work-messages li.mine{background:#dfeadd}
.work-messages p{white-space:pre-wrap}
.work-messages a{display:block;text-decoration:underline}
.shipment-actions{display:flex;flex-wrap:wrap;gap:8px}
@media(max-width:760px){.support-columns{grid-template-columns:1fr}}
</style>
