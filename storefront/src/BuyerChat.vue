<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useStore } from './store.js'
import { mallError } from './mallApi.js'
import { useConversationHistory, useSupportEvents } from './supportSync.js'
import { localTime } from './refundUi.js'

const props = defineProps({ orderNo: String, requestId: String })
const store = useStore()
const request = (path, method, body) => store.privateRequest('/support' + path, { method, body })
const history = useConversationHistory(request)
const { messages, older } = history
const conversation = ref(null)
const queue = ref(null)
const loading = ref(true)
const draft = ref('')
const includeCard = ref(!!(props.orderNo || props.requestId))
const sending = ref(false)
const error = ref('')
let active = true
let refreshing = false
let refreshAgain = false
let pending
let readSeq = 0
const id = computed(() => conversation.value?.id)
const flow = computed(() => queue.value?.status || conversation.value?.status)

async function refresh() {
  if (!active || !id.value) return
  if (refreshing) { refreshAgain = true; return }
  refreshing = true
  try {
    const base = '/conversations/' + id.value
    const [state, newest] = await Promise.all([request(base + '/queue-status'), history.read(id.value)])
    if (!active) return
    queue.value = state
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
    if (active) error.value = mallError(failure, '暂时无法打开人工客服。')
  } finally { if (active) loading.value = false }
}

const connection = useSupportEvents('/api/mall/support/ws', refresh)
onMounted(open)
onBeforeUnmount(() => { active = false; history.reset() })

async function previous() {
  try { await history.read(id.value, true) }
  catch (failure) { if (active) error.value = mallError(failure, '暂时无法读取更早的消息。') }
}

async function send() {
  const body = draft.value.trim()
  if (!body || sending.value || !id.value) return
  const data = { body, orderNo: includeCard.value ? props.orderNo : undefined, afterSaleRequestId: includeCard.value ? props.requestId : undefined }
  const signature = JSON.stringify(data)
  if (pending?.signature !== signature) pending = { signature, clientMessageId: crypto.randomUUID() }
  sending.value = true
  error.value = ''
  try {
    await request('/conversations/' + id.value + '/messages', 'POST', { ...data, clientMessageId: pending.clientMessageId })
    if (!active) return
    draft.value = ''
    includeCard.value = false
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
  <section class="panel stack buyer-support" aria-label="人工客服会话">
    <div class="between"><h2>人工客服</h2><small>{{ connection === 'online' ? '实时连接' : '重连中 · 消息仍可发送' }}</small></div>
    <p v-if="loading" role="status">正在打开会话…</p>
    <div v-if="error" role="alert">{{ error }} <button type="button" class="btn outline" @click="id ? refresh() : open()">重试同步</button></div>
    <template v-if="id">
      <div v-if="flow === 'WAITING'" class="panel tinted" role="status">
        <p>{{ queue?.servingSeatCount ?? 0 }} 名客服正在接待，{{ queue?.waitingCount ?? 0 }} 人排队。</p>
        <p v-if="queue?.position">{{ queue.position === 1 ? '你是下一位' : '你排第 ' + queue.position + ' 位' }}，前方 {{ queue.peopleAhead ?? 0 }} 人。</p>
        <p v-if="!queue?.onlineSeatCount">已留言，等待客服上线。</p>
        <button type="button" class="text-button" :disabled="sending" @click="cancelQueue">取消排队</button>
      </div>
      <p v-else-if="flow === 'SERVING'" role="status">{{ queue?.ownerName || conversation?.ownerName || '客服' }}正在为你服务。</p>
      <p v-else>发送消息即可开始咨询，也可以继续查看历史消息。</p>
      <button v-if="older" type="button" class="text-button" @click="previous">加载更早消息</button>
      <ol class="buyer-messages" aria-label="聊天记录">
        <li v-for="item in messages" :key="item.seq" :class="{ mine: item.senderRole === 'BUYER' }">
          <small>{{ item.senderRole === 'BUYER' ? '我' : item.senderName || (item.senderRole === 'SYSTEM' ? '接待通知' : '客服') }} · {{ localTime(item.createdAt) }}</small>
          <p>{{ item.body }}</p>
          <RouterLink v-if="item.orderCard" class="support-card" :to="{ name: 'order', params: { id: item.orderCard.orderNo } }">
            订单 {{ item.orderCard.orderNo }} <span v-if="item.orderCard.payable">· ¥{{ item.orderCard.payable }}</span> →
          </RouterLink>
          <RouterLink v-if="item.afterSaleCard" class="support-card" :to="{ name: 'case', params: { id: item.afterSaleCard.requestId } }">
            售后 {{ item.afterSaleCard.requestId }} →
          </RouterLink>
        </li>
      </ol>
      <form class="stack" @submit.prevent="send">
        <label>消息<textarea v-model="draft" rows="3" maxlength="2000" placeholder="输入你想咨询的问题" :disabled="sending"></textarea></label>
        <label v-if="orderNo || requestId"><input v-model="includeCard" type="checkbox" :disabled="sending"> 同时发送{{ requestId ? '售后' : '订单' }}卡片</label>
        <button type="submit" class="btn" :disabled="sending || !draft.trim()">发送</button>
      </form>
    </template>
  </section>
</template>

<style scoped>
.buyer-support{max-width:840px}
.buyer-messages{display:grid;gap:12px;list-style:none;margin:0;padding:0}
.buyer-messages li{width:min(90%,550px);padding:12px;background:#edf0e7}
.buyer-messages li.mine{justify-self:end;background:#e2eadf}
.buyer-messages p{white-space:pre-wrap;overflow-wrap:anywhere;margin:4px 0}
.support-card{display:block;margin-top:6px;text-decoration:underline;overflow-wrap:anywhere}
</style>
