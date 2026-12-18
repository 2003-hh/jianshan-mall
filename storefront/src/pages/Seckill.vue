<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Breadcrumbs from '../Breadcrumbs.vue'
import { useStore } from '../store.js'
import { requestLogin } from '../loginPrompt.js'
import { subscriptionPath } from '../saleReminders.js'
import { mall } from '../mallApi.js'

const route = useRoute()
const router = useRouter()
const page = computed(() => Math.max(1, Math.min(2147483647, parseInt(route.query.page, 10) || 1)))
const id = computed(() => route.params.id)
const listing = number => ({ path: '/seckill', query: number > 1 ? {page:number} : {} })
const parents = computed(() => id.value ? [['首页','/'],['限时秒杀',listing(page.value)]] : [['首页','/']])
const sessions = ref([])
const pages = ref(1)
const loading = ref(false)
const error = ref('')
const now = ref(0)
let offset = 0
let controller
let clock
let resumeTimer
let nextBoundary = Infinity
const labels = { SCHEDULED:'即将开抢', ONGOING:'进行中', ENDED:'已结束', CANCELLED:'已取消' }
const format = new Intl.DateTimeFormat('zh-CN',{year:'numeric', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit',second:'2-digit',hour12:false})
const time = value => format.format(new Date(value))
const money = value => value == null ? '—' : '¥' + Number(value).toFixed(2)
const known = item => Number.isInteger(item.progressPercent) && item.progressPercent >= 0 && item.progressPercent <= 100
const store = useStore()
const results = ref(new Map())
const orders = ref(new Map())
const polls = new Map()
const cooldowns = ref(new Map())
const elapsed = ref(performance.now())
function cooldownText(key) {
  const seconds = Math.ceil((cooldowns.value.get(key) - elapsed.value) / 1000)
  if (!(seconds > 0)) return '正在确认参与资格'
  return Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2,'0') + ' 后可再试'
}
function clearPolls() {
  polls.forEach(timer => clearTimeout(timer))
  polls.clear()
  orders.value.clear()
  cooldowns.value.clear()
  context++
}
let context = 0
const feedback = ref('')
let noticeTimer
const retry = '暂时无法参与，请稍后再试'
const frequent = '操作太频繁，请稍后再试'
const messages = new Map(Object.entries({
  FORBIDDEN: '仅限买家参与，请切换到买家账号',
  INVALID_CSRF_TOKEN: '请刷新页面后重试',
  IP_RATE_LIMITED: frequent, USER_RATE_LIMITED: frequent,
  ACTIVITY_UNAVAILABLE: '活动暂不可用，请查看其他场次',
  ACTIVITY_CANCELLED: '活动已取消，请查看其他场次',
  ACTIVITY_NOT_STARTED: '活动尚未开始，请等待开场',
  ACTIVITY_ENDED: '活动已结束，请查看其他场次',
  PRODUCT_NOT_IN_ACTIVITY: '该商品未参加本场活动，请刷新场次',
  PRODUCT_UNAVAILABLE: '商品暂不可用，请看看其他商品',
  SOLD_OUT: '这件商品已抢光，看看其他商品吧',
  ALREADY_PURCHASED: '你已参与过，请查看原抢购结果',
  IP_UNAVAILABLE: retry, SESSION_CHECK_UNAVAILABLE: retry, ELIGIBILITY_UNAVAILABLE: retry,
}))
function notify(message) {
  clearTimeout(noticeTimer)
  feedback.value = message
  noticeTimer = setTimeout(() => { feedback.value = '' }, 3200)
}
const keyOf = (row, item) => row.id + '/' + item.productId
const subscriptions = ref(new Set())
const saving = ref(new Set())
const reading = ref(false)
const unavailable = ref(false)
let subscriptionSeq = 0
watch([sessions, () => store.user?.userId], async () => {
  const seq = ++subscriptionSeq
  subscriptions.value.clear()
  unavailable.value = reading.value = false
  if (!store.user || store.user.roleCode === 'ADMIN' || !sessions.value.some(row => row.status === 'SCHEDULED')) return
  reading.value = true
  const keys = new Set()
  try {
    for (let page = 1; ; page++) {
      const data = await store.privateRequest('/seckill/subscriptions?page=' + page + '&size=10')
      if (seq !== subscriptionSeq) return
      for (const item of data.items) keys.add(item.activityId + '/' + item.productId)
      if (!data.items.length || page * data.size >= data.total) break
    }
    subscriptions.value = keys
  } catch {
    if (seq === subscriptionSeq) unavailable.value = true
  } finally { if (seq === subscriptionSeq) reading.value = false }
})

async function subscribe(row,item) {
  const key = keyOf(row,item)
  if (saving.value.has(key) || reading.value || performance.now() + offset >= boundary(row)) return
  if (!store.user) {
    requestLogin({source:route.fullPath,next:route.fullPath,title:'登录后预约提醒',detail:item.productName + ' · 登录后请再次点击预约'})
    return
  }
  if (unavailable.value) return load()
  const generation = context
  const cancel = subscriptions.value.has(key)
  saving.value.add(key)
  try {
    const data = await store.privateRequest(subscriptionPath(row.id,item.productId), {method:cancel ? 'DELETE' : 'PUT'})
    if (generation !== context) return
    if (data.subscribed) subscriptions.value.add(key)
    else subscriptions.value.delete(key)
    notify(data.subscribed ? '预约成功，请留意站内消息' : '已取消预约')
  } catch (e) {
    if (generation !== context) return
    if (e.status === 409) void load()
    notify(e.status === 409 ? '场次已变化，请查看最新状态' : messages.get(e.code) || '预约操作未完成，请刷新重试')
  } finally {
    if (generation === context) saving.value.delete(key)
  }
}

function available(row, item, time = now.value) {
  return row.status === 'ONGOING' && time >= Date.parse(row.startTime) && time < Date.parse(row.endTime)
    && known(item) && item.soldOut === false
}

// 本机只记录需要回查的场次和商品，不保存凭证或推断抢购结果。
function marker(key) {
  return 'jianshan:seckill:' + encodeURIComponent(store.user.userId) + ':' + key
}
function remembered(key) {
  try { return localStorage.getItem(marker(key)) === '1' }
  catch { return false }
}
function remember(key, keep) {
  try {
    if (keep) localStorage.setItem(marker(key), '1')
    else localStorage.removeItem(marker(key))
  } catch { /* 禁用存储时仍可手动查询 */ }
}
function restore() {
  if (!store.user?.userId) return
  for (const row of sessions.value) {
    for (const item of row.items) {
      const key = keyOf(row,item)
      const state = results.value.get(key)
      // 只回查本账号参与过的商品，包括已经售罄的商品。
      if (['created','cooldown','failed','waiting','unknown'].includes(state) || (!state && remembered(key))) {
        void purchase(row,item,true,6,true)
      }
    }
  }
}
watch([id, page, () => store.user?.userId], () => {
  clearPolls()
  results.value.clear()
  saving.value.clear()
  feedback.value = ''
}, { flush: 'sync' })
watch([sessions, () => store.user?.userId], restore)

async function purchase(row, item, query = false, remaining = 6, silent = false) {
  const key = keyOf(row,item)
  const state = results.value.get(key)
  if (state === 'checking' || state === 'sending') return
  if (polls.has(key)) return
  if (!query && ((state && state !== 'failed') || loading.value || !available(row, item, performance.now() + offset))) return
  const source = route.fullPath
  const prompt = (expired = false) => requestLogin({
    source, next: source, title: expired ? '登录已失效，请重新登录' : '登录后参与秒杀',
    detail: item.productName + ' · 登录后请返回查看',
  })
  if (!store.user) return prompt()
  const generation = context
  const path = '/seckill/activities/' + row.id + '/products/' + item.productId + '/purchase'
  orders.value.delete(key)
  cooldowns.value.delete(key)
  results.value.set(key, query ? 'checking' : 'sending')
  if (!query) remember(key,true)
  let timer
  try {
    const data = await Promise.race([
      store.privateRequest(path, { method: query ? 'GET' : 'POST' }),
      new Promise((_,reject) => { timer = setTimeout(() => reject(new Error('timeout')), 10000) }),
    ])
    if (generation !== context) return
    const product = sessions.value.find(r => r.id === row.id)?.items.find(i => i.productId === item.productId)
    if (product && known(data)) {
      product.progressPercent = data.progressPercent
      product.soldOut = data.soldOut
    }
    if (query && data?.status === 'COOLDOWN') {
      const remainingMs = Date.parse(data.cooldownUntil) - Date.parse(data.serverTime)
      if (!Number.isFinite(remainingMs) || remainingMs <= 0) {
        results.value.set(key,'unknown')
        return
      }
      // 用本人结果中的服务器时间计算间隔，不受场次重新校时影响。
      elapsed.value = performance.now()
      cooldowns.value.set(key, elapsed.value + remainingMs)
      results.value.set(key,'cooldown')
      remember(key,true)
      return
    }
    if (query && data?.status === 'NONE') {
      results.value.delete(key)
      remember(key,false)
      if (!silent) notify('暂未查到抢购记录')
      return
    }
    if (data?.status === 'CREATED' && data.orderNo) {
      orders.value.set(key, data.orderNo)
      results.value.set(key,'created')
    } else if (data?.status === 'FAILED') {
      results.value.set(key,'failed')
    } else if (data?.status === 'PENDING') {
      results.value.set(key, remaining ? 'reserved' : 'waiting')
      if (remaining) {
        polls.set(key, setTimeout(() => {
          polls.delete(key)
          if (generation !== context) return
          if (document.hidden) results.value.set(key, 'waiting')
          else void purchase(row,item,true,remaining - 1)
        }, 2500))
      }
    } else throw new Error('unknown')
    remember(key,true)
  } catch (e) {
    if (e.status === 401 && !store.user && route.fullPath === source && !controller.signal.aborted) return prompt(true)
    if (generation !== context) return
    if (e.code === 'DEFAULT_ADDRESS_REQUIRED') {
      remember(key,false)
      results.value.set(key,'address')
      notify('请先设置默认收货地址')
      return
    }
    if (!query && (!e.status || e.status >= 500 || e.code === 'ALREADY_PURCHASED' || e.code === 'PURCHASE_COOLDOWN')) {
      results.value.set(key,'unknown')
      return purchase(row,item,true)
    }
    if (query) results.value.set(key,'unknown')
    else {
      results.value.delete(key)
      remember(key,false)
    }
    notify(messages.get(e.code) || retry)
    if (e.status === 409 && !query) void load()
  } finally {
    clearTimeout(timer)
  }
}

function boundary(row) {
  if (row.status === 'SCHEDULED') return Date.parse(row.startTime)
  if (row.status === 'ONGOING') return Date.parse(row.endTime)
  return Infinity
}
function countdown(row) {
  const left = Math.ceil((boundary(row) - now.value) / 1000)
  if (!Number.isFinite(left)) return ''
  if (left <= 0) return '正在更新场次'
  const digits = [Math.floor(left/3600), Math.floor(left/60)%60, left%60].map(n => String(n).padStart(2,'0'))
  return (row.status === 'SCHEDULED' ? '距开始 ' : '距结束 ') + digits.join(':')
}

async function load(reset = false) {
  clearTimeout(resumeTimer)
  if (!reset && loading.value) return
  if (reset) {
    controller?.abort()
    sessions.value = []
    pages.value = 1
  }
  controller = new AbortController()
  const { signal } = controller
  loading.value = true
  error.value = ''
  nextBoundary = Infinity
  try {
    if (id.value && !/^\d+$/.test(id.value)) {
      error.value = '活动不存在。'
      return
    }
    const suffix = id.value ? '/' + encodeURIComponent(id.value) : '?page=' + page.value + '&size=10'
    const data = await mall('/seckill/activities' + suffix, { signal })
    if (signal.aborted) return
    const serverTime = Date.parse(data.serverTime)
    if (!Number.isFinite(serverTime)) throw new Error('Invalid server time')
    offset = serverTime - performance.now()
    now.value = serverTime
    pages.value = id.value ? 1 : Math.max(1, Math.ceil(data.total / data.size))
    if (!id.value && page.value > pages.value) return router.replace(listing(pages.value))
    sessions.value = id.value ? [data] : data.items.filter(row => Object.hasOwn(labels,row.status) && row.status !== 'CANCELLED')
    nextBoundary = Math.min(...sessions.value.map(boundary).filter(t => t > serverTime))
  } catch (e) {
    if (signal.aborted) return
    error.value = id.value && e.status === 404 ? '活动不存在或已取消。' : '暂时无法获取场次，请稍后重试。'
    sessions.value = []
  } finally {
    if (!signal.aborted) loading.value = false
  }
}
function tick() {
  elapsed.value = performance.now()
  now.value = elapsed.value + offset
  if (document.hidden || loading.value || error.value) return
  // 同一秒到期只刷新一次场次，随后由 restore 确认本人资格。
  let expired = false
  for (const [key, until] of cooldowns.value) {
    if (until > elapsed.value) continue
    cooldowns.value.delete(key)
    expired = true
  }
  if (now.value >= nextBoundary || expired) void load()
}
function resume() {
  clearTimeout(resumeTimer)
  if (!document.hidden && !loading.value && !saving.value.size) resumeTimer = setTimeout(() => load(), 200)
}
watch([id,page], () => { clearTimeout(resumeTimer); void load(true) }, {immediate:true})
onMounted(() => {
  clock = setInterval(tick, 1000)
  document.addEventListener('visibilitychange',resume)
  window.addEventListener('focus',resume)
})
onUnmounted(() => {
  clearPolls()
  subscriptionSeq++
  clearTimeout(noticeTimer)
  clearInterval(clock)
  clearTimeout(resumeTimer)
  controller?.abort()
  document.removeEventListener('visibilitychange',resume)
  window.removeEventListener('focus',resume)
})
</script>

<template>
  <Teleport to="body"><p v-if="feedback" class="sale-toast" role="status">{{ feedback }}</p></Teleport>
  <Breadcrumbs :parents="parents" :current="id ? '场次详情' : '限时秒杀'" />
  <div class="between page-title">
    <h1>{{ id ? '场次详情' : '限时秒杀' }}</h1>
    <button class="btn outline" :disabled="loading" @click="load()">{{loading ? '更新中…' : '刷新场次'}}</button>
  </div>
  <p v-if="error" class="panel" role="alert">{{ error }}</p>
  <p v-else-if="!sessions.length" class="panel" role="status">{{ loading ? '正在读取活动…' : '暂无秒杀活动，稍后再来看看。' }}</p>
  <template v-else>
    <p class="intro">预约仅提供站内提醒，不锁库存。抢购使用默认收货地址，付款前可更换。</p>
    <section v-for="row in sessions" :key="row.id" class="session">
      <header>
        <div>
          <p>{{ labels[row.status] }}</p>
          <h2>{{ row.name }}</h2>
          <p>{{ time(row.startTime) }} 至 {{ time(row.endTime) }}</p>
        </div>
        <strong v-if="countdown(row)" class="timer">{{ countdown(row) }}</strong>
        <RouterLink v-if="!id" :to="{path:'/seckill/'+row.id,query:listing(page).query}">场次详情　→</RouterLink>
      </header>
      <p v-if="row.status==='CANCELLED'" class="panel" role="status">活动已取消。</p>
      <template v-else>
        <p v-if="row.description" class="description">{{ row.description }}</p>
        <div class="offers">
          <article v-for="item in row.items" :key="item.productId">
            <div class="photo">
              <img v-if="item.imageUrl" :src="item.imageUrl" :alt="item.productName" loading="lazy" referrerpolicy="no-referrer">
              <small v-else>暂无图片</small>
            </div>
            <h3 :title="item.productName">{{ item.productName }}</h3>
            <p class="prices"><strong aria-label="秒杀价">{{ money(item.seckillPrice) }}</strong><del aria-label="普通价">{{ money(item.originalPrice) }}</del></p>
            <div class="between stock">
              <span>限购 {{ item.purchaseLimit }} 件</span>
              <span>{{ known(item) ? '已抢 ' + item.progressPercent + '%' : '库存更新中' }}</span>
            </div>
            <progress v-if="known(item)" max="100" :value="item.progressPercent" aria-label="已抢比例"></progress>
            <button v-if="row.status === 'SCHEDULED'" class="btn enter-sale"
              :class="{outline:subscriptions.has(keyOf(row,item))}"
              :disabled="loading || reading || saving.has(keyOf(row,item)) || store.sessionState === 'unknown' || now >= boundary(row)"
              @click="subscribe(row,item)">
              {{ reading || saving.has(keyOf(row,item)) ? '处理中…' : unavailable ? '刷新预约状态' : subscriptions.has(keyOf(row,item)) ? '取消预约' : '预约提醒' }}
            </button>
            <RouterLink v-else-if="orders.has(keyOf(row,item))" class="btn enter-sale" :to="{name:'order',params:{id:orders.get(keyOf(row,item))}}">查看订单</RouterLink>
            <RouterLink v-else-if="results.get(keyOf(row,item)) === 'address'" class="btn enter-sale" :to="{path:'/addresses',query:{next:route.fullPath}}">设置默认地址</RouterLink>
            <span v-else-if="results.get(keyOf(row,item)) === 'cooldown'" class="unavailable">
              {{ row.status === 'ONGOING' ? cooldownText(keyOf(row,item)) : labels[row.status] }}
            </span>
            <button v-else-if="results.get(keyOf(row,item)) === 'failed' && available(row,item)" class="btn enter-sale"
              :disabled="loading" @click="purchase(row,item)">重新抢购</button>
            <span v-else-if="results.get(keyOf(row,item)) === 'failed'" class="unavailable">{{ row.status === 'ENDED' ? '已结束' : item.soldOut ? '已抢光' : '未能生成订单' }}</span>
            <button v-else-if="results.get(keyOf(row,item)) === 'waiting'" class="btn enter-sale reserved" @click="purchase(row,item,true)">等待生成订单 · 刷新</button>
            <button v-else-if="results.get(keyOf(row,item)) === 'reserved'" class="btn enter-sale reserved" disabled>已抢到，等待生成订单</button>
            <button v-else-if="results.get(keyOf(row,item)) === 'unknown'" class="btn enter-sale" @click="purchase(row,item,true)">查询抢购结果</button>
            <button v-else-if="results.has(keyOf(row,item))" class="btn enter-sale" disabled>
              {{ results.get(keyOf(row,item)) === 'sending' ? '提交中…' : '查询中…' }}
            </button>
            <button v-else-if="available(row,item)" class="btn enter-sale"
              :disabled="loading || store.sessionState === 'unknown'" @click="purchase(row,item)">立即抢购</button>
            <span v-else class="unavailable">{{ row.status !== 'ONGOING' ? labels[row.status] : item.soldOut ? '已抢光' : '暂不可抢' }}</span>
            <RouterLink v-if="results.get(keyOf(row,item)) === 'cooldown'" class="lookup" to="/orders">查看历史订单</RouterLink>
            <button v-else-if="store.user && !results.has(keyOf(row,item)) && row.status !== 'SCHEDULED'" class="lookup" @click="purchase(row,item,true)">查看我的抢购结果</button>
          </article>
        </div>
      </template>
    </section>
  </template>
  <nav v-if="!id && pages>1" class="pager" aria-label="场次分页">
    <RouterLink v-if="page>1" class="btn outline" :to="listing(page-1)">上一页</RouterLink>
    第 {{ page }} / {{ pages }} 页
    <RouterLink v-if="page<pages" class="btn outline" :to="listing(page+1)">下一页</RouterLink>
  </nav>
</template>

<style scoped>
.lookup { text-align:center; background:none; border:0; padding:8px 0 0; font-size:13px; color:var(--sub) }
.lookup:hover { text-decoration:underline }
.enter-sale.reserved { white-space:normal; background:var(--tint); color:var(--ink); opacity:1; font-size:14px; padding-inline:4px }
.sale-toast { position:fixed; z-index:1000; bottom:calc(32px + env(safe-area-inset-bottom)); left:50%; transform:translateX(-50%); width:max-content; max-width:90vw; background:#17382f; color:white; padding:11px 20px; border-radius:10px; box-shadow:0 5px 22px #12271c26; font-size:15px; text-align:center; pointer-events:none }
.timer { margin-left:auto; color:#f4dfb3; font-size:20px; font-weight:500 }
header > div { min-width:0; flex:1 1 310px }
.enter-sale,.unavailable { width:100%; margin-top:auto; min-height:46px; display:grid; place-items:center }
.unavailable { background:var(--tint); color:var(--sub) }
.intro,.description { color:var(--sub); margin:0 0 18px }
.session { margin-bottom:40px; overflow-wrap:anywhere; font-variant-numeric:tabular-nums }
.session header { padding:24px 28px; display:flex; align-items:center; justify-content:space-between; gap:16px; flex-wrap:wrap; background:var(--ink); color:var(--paper) }
header h2 { margin:6px 0 10px }
header p,header a { font-size:14px; color:#f1e0bd }
header p:last-child { color:#dbe5da }
.description { margin-top:16px }
.offers { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:16px; margin-top:16px }
article { display:flex; flex-direction:column; min-width:0; background:white; padding:18px }
.photo { display:grid; place-items:center; aspect-ratio:4/3; margin-bottom:14px; overflow:hidden }
img { width:100%; aspect-ratio:4/3; object-fit:contain; height:100% }
h3 { font-size:17px; font-weight:500; line-height:1.45; height:2.9em; display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden }
.prices { display:flex; flex-wrap:wrap; align-items:baseline; margin:6px 0 12px; color:var(--sub); font-size:14px }
.prices strong { color:#90432a; font-size:24px; margin-right:8px }
.stock { margin-bottom:8px; font-size:14px; flex-wrap:wrap; gap:4px }
progress { display:block; width:100%; height:7px; border:none; border-radius:6px; overflow:hidden; margin:7px 0 16px; background:var(--tint); accent-color:#a85a38 }
progress::-webkit-progress-bar { background:var(--tint) }
progress::-webkit-progress-value { background:#a85a38 }
.pager { display:flex; justify-content:center; align-items:center; gap:16px; margin-bottom:30px }
@media(max-width:1000px){.offers{grid-template-columns:repeat(3,minmax(0,1fr))}}
@media(max-width:720px){
  .offers{grid-template-columns:repeat(2,minmax(0,1fr)); gap:8px}
  article{padding:10px}
  h3{font-size:15px}
  .timer{margin-left:0;font-size:16px}
  .enter-sale,.unavailable{font-size:14px;padding-inline:4px}
  .prices del{font-size:12px}
  .session header{padding:18px}
  .prices strong{font-size:19px}
  .stock,article small{font-size:12px}
}
</style>
