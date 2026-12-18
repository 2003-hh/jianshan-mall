<script setup>
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useStore } from './store.js'
import { inboxVersion, unreadVersion, markRead } from './saleReminders.js'

const store = useStore()
const router = useRouter()
const count = ref(0)
const notice = ref(null)
const reading = ref(false)
const seen = new Set()
let socket, reconnect, dismiss, refresh
let disposed = false
let retry = 1000
let request = 0

async function sync() {
  const seq = ++request
  try {
    const data = await store.privateRequest('/seckill/notifications/unread-count')
    if (!disposed && seq === request) count.value = data.count
  } catch { /* 保留现有读数，下次返回窗口时重试 */ }
}
function resync() {
  clearTimeout(refresh)
  if (!document.hidden) refresh = setTimeout(() => {
    inboxVersion.value++
    void sync()
  }, 200)
}
function connect() {
  if (disposed) return
  const url = new URL('/api/mall/seckill/notifications/ws', location.href)
  url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
  socket = new WebSocket(url)
  socket.onopen = () => {
    retry = 1000
    resync()
  }
  socket.onmessage = event => {
    let item
    try { item = JSON.parse(event.data) } catch { return }
    if (!item?.id || !item.activityId || !item.content || item.read || seen.has(item.id)) return
    seen.add(item.id)
    notice.value = item
    clearTimeout(dismiss)
    dismiss = setTimeout(() => { notice.value = null }, 6500)
    resync()
  }
  socket.onclose = () => {
    if (disposed) return
    reconnect = setTimeout(connect, retry)
    retry = Math.min(30000, retry * 2)
  }
}
async function visit() {
  const item = notice.value
  if (!item || reading.value) return
  reading.value = true
  try {
    await markRead(store,item)
    if (!disposed) await router.push('/seckill/' + item.activityId)
  } catch {
    if (!disposed) await router.push('/notifications')
  } finally {
    if (notice.value === item) notice.value = null
    reading.value = false
  }
}
watch(unreadVersion, sync)
onMounted(() => {
  void sync()
  connect()
  document.addEventListener('visibilitychange', resync)
  window.addEventListener('focus', resync)
})
onBeforeUnmount(() => {
  disposed = true
  clearTimeout(reconnect)
  clearTimeout(dismiss)
  clearTimeout(refresh)
  socket?.close()
  document.removeEventListener('visibilitychange', resync)
  window.removeEventListener('focus', resync)
})
</script>

<template>
  <RouterLink class="bell" to="/notifications" :aria-label="'站内消息，未读 ' + count + ' 条'" title="站内消息">
    <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" aria-hidden="true"><path d="M5 10a7 7 0 0114 0v4l2 4H3l2-4zM10 20a2 2 0 004 0"/></svg>
    <span v-if="count">{{ count > 99 ? '99+' : count }}</span>
  </RouterLink>
  <Teleport to="body">
    <button v-if="notice" class="sale-note" aria-live="polite" :disabled="reading" @click="visit">{{ notice.content }}　→</button>
  </Teleport>
</template>

<style scoped>
.bell { position:relative; display:grid; place-items:center; width:30px; height:34px; flex:none }
.bell span { position:absolute; top:-3px; left:16px; color:white; background:#a0442b; border-radius:14px; padding:0 5px; font-size:11px }
.sale-note { position:fixed; z-index:100; bottom:calc(24px + env(safe-area-inset-bottom)); right:4vw; max-width:min(92vw,420px); background:var(--ink); color:white; border:0; border-radius:10px; text-align:left; padding:14px 20px; overflow-wrap:anywhere; box-shadow:0 6px 24px #12271c26 }
</style>
