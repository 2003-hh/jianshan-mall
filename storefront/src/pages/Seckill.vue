<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Breadcrumbs from '../Breadcrumbs.vue'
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
  now.value = performance.now() + offset
  if (!document.hidden && now.value >= nextBoundary) void load()
}
function resume() {
  clearTimeout(resumeTimer)
  if (!document.hidden && !loading.value) resumeTimer = setTimeout(() => load(), 200)
}
watch([id,page], () => { clearTimeout(resumeTimer); void load(true) }, {immediate:true})
onMounted(() => {
  clock = setInterval(tick, 1000)
  document.addEventListener('visibilitychange',resume)
  window.addEventListener('focus',resume)
})
onUnmounted(() => {
  clearInterval(clock)
  clearTimeout(resumeTimer)
  controller?.abort()
  document.removeEventListener('visibilitychange',resume)
  window.removeEventListener('focus',resume)
})
</script>

<template>
  <Breadcrumbs :parents="parents" :current="id ? '场次详情' : '限时秒杀'" />
  <div class="between page-title">
    <h1>{{ id ? '场次详情' : '限时秒杀' }}</h1>
    <button class="btn outline" :disabled="loading" @click="load()">{{loading ? '更新中…' : '刷新场次'}}</button>
  </div>
  <p v-if="error" class="panel" role="alert">{{ error }}</p>
  <p v-else-if="!sessions.length" class="panel" role="status">{{ loading ? '正在读取活动…' : '暂无秒杀活动，稍后再来看看。' }}</p>
  <template v-else>
    <p class="intro">目前仅展示活动商品与价格，暂未开放抢购。</p>
    <section v-for="row in sessions" :key="row.id" class="session">
      <header>
        <div>
          <p>{{ labels[row.status] }}　{{ countdown(row) }}</p>
          <h2>{{ row.name }}</h2>
          <p>{{ time(row.startTime) }} 至 {{ time(row.endTime) }}</p>
        </div>
        <RouterLink v-if="!id" :to="{path:'/seckill/'+row.id,query:listing(page).query}">场次详情　→</RouterLink>
      </header>
      <p v-if="row.status==='CANCELLED'" class="panel" role="status">活动已取消。</p>
      <template v-else>
        <p v-if="row.description" class="description">{{ row.description }}</p>
        <div class="offers">
          <article v-for="item in row.items" :key="item.productId">
            <img v-if="item.imageUrl" :src="item.imageUrl" :alt="item.productName" loading="lazy" referrerpolicy="no-referrer">
            <h3>{{ item.productName }}</h3>
            <small>每人限购 {{ item.purchaseLimit }} 件</small>
            <p class="prices"><strong aria-label="秒杀价">{{ money(item.seckillPrice) }}</strong> <del aria-label="普通价">{{ money(item.originalPrice) }}</del></p>
            <div class="between stock">
              <span>{{ row.status === 'ONGOING' && item.soldOut ? '已抢光' : labels[row.status] }}</span>
              <span>{{ known(item) ? '已抢 ' + item.progressPercent + '%' : '库存更新中' }}</span>
            </div>
            <progress v-if="known(item)" max="100" :value="item.progressPercent" aria-label="已抢比例"></progress>
            <small v-if="countdown(row)">{{ countdown(row) }}</small>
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
.intro,.description { color:var(--sub); margin:0 0 18px }
.session { margin-bottom:40px; overflow-wrap:anywhere; font-variant-numeric:tabular-nums }
.session header { padding:24px 28px; display:flex; align-items:center; justify-content:space-between; gap:16px; flex-wrap:wrap; background:var(--ink); color:var(--paper) }
header h2 { margin:6px 0 10px }
header p,header a { font-size:14px; color:#f1e0bd }
header p:last-child { color:#dbe5da }
.description { margin-top:16px }
.offers { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:16px; margin-top:16px }
article { background:white; padding:20px }
img { width:100%; aspect-ratio:4/3; object-fit:contain; margin-bottom:14px }
h3 { font-size:17px; font-weight:500 }
.prices { margin:12px 0; color:var(--sub); font-size:14px }
.prices strong { color:#90432a; font-size:24px; margin-right:8px }
.stock { font-size:14px; flex-wrap:wrap; gap:4px }
progress { display:block; width:100%; height:7px; border:none; border-radius:6px; overflow:hidden; margin:7px 0; background:var(--tint); accent-color:#a85a38 }
progress::-webkit-progress-bar { background:var(--tint) }
progress::-webkit-progress-value { background:#a85a38 }
.pager { display:flex; justify-content:center; align-items:center; gap:16px; margin-bottom:30px }
@media(max-width:1000px){.offers{grid-template-columns:repeat(3,minmax(0,1fr))}}
@media(max-width:720px){
  .offers{grid-template-columns:repeat(2,minmax(0,1fr)); gap:8px}
  article{padding:12px}
  .session header{padding:18px}
  .prices strong{font-size:19px}
  .stock,article small{font-size:12px}
}
</style>
