<script setup>
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStore } from '../store.js'
import AccountSidebar from '../AccountSidebar.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import { inboxVersion, unreadVersion, markRead, subscriptionPath } from '../saleReminders.js'

const store = useStore()
const route = useRoute()
const router = useRouter()
const notes = computed(() => route.name === 'notifications')
const title = computed(() => notes.value ? '站内消息' : '我的预约')
const types = { BEFORE_START:'开抢提醒', STARTED:'已开抢', CANCELLED:'活动取消' }
const page = ref(1)
const rows = ref([])
const total = ref(0)
const pages = computed(() => Math.max(1,Math.ceil(total.value / 10)))
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const time = value => new Date(value).toLocaleString('zh-CN',{hour12:false})
let serial = 0
let context = 0
async function load(target = page.value) {
  const seq = ++serial
  loading.value = true
  error.value = ''
  try {
    const data = await store.privateRequest('/seckill/' + route.name + '?page=' + target + '&size=10')
    if (seq !== serial) return
    total.value = data.total
    if (target > pages.value) return load(pages.value)
    page.value = target
    rows.value = data.items
    if (notes.value) unreadVersion.value++
  } catch {
    if (seq === serial) error.value = '暂时无法读取，请刷新重试。'
  } finally { if (seq === serial) loading.value = false }
}
watch([notes, () => store.user?.userId], () => {
  context++
  serial++
  busy.value = false
  rows.value = []
  total.value = 0
  page.value = 1
  if (store.user) void load(1)
}, {immediate:true})
watch(inboxVersion, () => { if (!busy.value) void load() })
onBeforeUnmount(() => { context++; serial++ })

async function act(item) {
  if (busy.value) return
  const current = context
  busy.value = true
  error.value = ''
  try {
    if (notes.value) {
      await markRead(store,item)
      if (context === current) await router.push('/seckill/' + item.activityId)
    } else {
      await store.privateRequest(subscriptionPath(item.activityId,item.productId), { method:'DELETE' })
      if (context === current) await load()
    }
  } catch (e) {
    if (context !== current) return
    if (e.status === 409) await load()
    else error.value = '操作未完成，请稍后重试。'
  } finally { if (context === current) busy.value = false }
}
</script>

<template>
  <Breadcrumbs :parents="[['我的账户', '/account']]" :current="title" />
  <h1 class="page-title">{{ title }}</h1>
  <div class="account-layout">
    <AccountSidebar />
    <section class="panel stack">
      <div class="between">
        <strong>{{ notes ? '秒杀提醒' : '即将开抢' }} · {{ total }}</strong>
        <button class="btn outline" :disabled="busy || loading" @click="load()">刷新</button>
      </div>
      <small v-if="!notes">预约仅提供站内提醒，不保留库存，也不会自动购买。</small>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-else-if="!rows.length">{{ loading ? '正在读取…' : notes ? '暂无站内消息' : '暂无预约' }}</p>
      <template v-if="notes">
        <button v-for="item in rows" :key="item.id" class="note" :disabled="busy" @click="act(item)">
          <span class="between"><b>{{ types[item.type] || '活动提醒' }} <span v-if="!item.read" class="badge">未读</span></b><small>{{ time(item.createdAt) }}</small></span>
          {{ item.content }}　→
        </button>
      </template>
      <template v-else>
        <div v-for="item in rows" :key="item.activityId + '/' + item.productId" class="between booking">
          <RouterLink :to="'/seckill/' + item.activityId">
            <b>{{ item.productName }}</b><br><small>{{ item.activityName }} · {{ time(item.startTime) }} 开抢</small>
          </RouterLink>
          <button class="btn outline" :disabled="busy" @click="act(item)">取消预约</button>
        </div>
      </template>
      <div v-if="pages > 1" class="between">
        <button class="btn outline" :disabled="loading || busy || page === 1" @click="load(page-1)">上一页</button>
        {{ page }} / {{ pages }}
        <button class="btn outline" :disabled="loading || busy || page >= pages" @click="load(page+1)">下一页</button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.booking,.note { border:0; border-top:1px solid var(--line); padding:18px 0 0; overflow-wrap:anywhere }
.between { flex-wrap:wrap; gap:10px }
.note { background:none; text-align:left; white-space:normal }
.note .between { margin-bottom:8px }
.note:hover { color:#86532c }
</style>
