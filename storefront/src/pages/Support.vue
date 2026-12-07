<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AccountSidebar from '../AccountSidebar.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import { useStore } from '../store'
import { DEMO_USER } from '../demoAuth'

const route = useRoute()
const router = useRouter()
const store = useStore()

const reason = ref('')
const note = ref('')
const draft = ref('')
const messages = ref([])
const files = ref([])

const statuses = {
  review: ['待人工审核', '退款申请已提交', '审核结果会显示在这里。'],
  materials: ['待补材料', '审核人员需要更多信息', '请补充取消订单的原因，有相关凭证也可一并上传。'],
  processing: ['退款处理中', '审核已通过，退款处理中', '退款已提交至支付渠道，正在等待渠道确认。'],
  complete: ['退款完成', '已原路退回', '支付渠道已确认退款成功，可在原支付渠道查看记录。'],
  rejected: ['审核未通过', '本次申请未通过审核', '可联系订单客服了解审核说明。'],
}

const demo = {
  id: 'AS-0621',
  orderId: 'DEMO-0621',
  amount: 599,
  status: 'review',
  reason: '不再需要商品',
}
const hasDemoOrders = computed(() => store.user === DEMO_USER)

const sale = computed(
  () =>
    store.cases.find(item => item.id === route.params.id) ||
    (hasDemoOrders.value && route.params.id === demo.id ? demo : null)
)
const status = computed(() => {
  const key =
    sale.value === demo && Object.hasOwn(statuses, route.query.preview)
      ? route.query.preview
      : sale.value?.status
  return statuses[key] || statuses.review
})
const orderId = computed(() => sale.value?.orderId || route.params.id)
const order = computed(() => store.orders.find(item => item.id === orderId.value))
const reference = computed(
  () =>
    order.value?.lines[0] ||
    (hasDemoOrders.value && ['DEMO-0618', 'DEMO-0621', 'DEMO-0613'].includes(orderId.value)
      ? {
          name: orderId.value === 'DEMO-0613' ? '65W GaN 快充充电器' : '降噪蓝牙耳机',
          image:
            '/products/' +
            (orderId.value === 'DEMO-0613' ? 'gan-fast-charger' : 'noise-cancelling-earbuds') +
            '.png',
        }
      : null)
)
const amount = computed(
  () => sale.value?.amount ?? order.value?.total ?? (orderId.value === 'DEMO-0613' ? 199 : 599)
)
const eligible = computed(() => order.value?.status === '待发货' || orderId.value === 'DEMO-0621')
const cases = computed(() => {
  if (hasDemoOrders.value && !store.cases.some(item => item.id === demo.id)) return [...store.cases, demo]
  return store.cases
})
const pageTitles = { request: '申请售后', case: '售后详情', materials: '补充材料', chat: '订单客服' }
const breadcrumbs = computed(() => {
  if (['request', 'chat'].includes(route.name)) {
    const parents = [['我的订单', '/orders']]
    if (reference.value) parents.push(['订单详情', { name: 'order', params: { id: orderId.value } }])
    return parents
  }
  const parents = [['我的账户', '/account'], ['我的售后', '/after-sales']]
  if (route.name === 'materials' && sale.value) {
    parents.push(['售后详情', { name: 'case', params: { id: sale.value.id }, query: route.query }])
  }
  return parents
})

watch(
  () => route.fullPath,
  () => {
    reason.value = ''
    note.value = ''
    draft.value = ''
    files.value = []
    messages.value =
      hasDemoOrders.value && route.name === 'chat' && orderId.value === 'DEMO-0618'
        ? [
            ['我', '帮我看看这单到哪了？'],
            ['见山客服 Agent', '订单 DEMO-0618 已发货，包裹已到达中转站。'],
          ]
        : []
  },
  { immediate: true }
)

function submit() {
  const existing =
    store.cases.find(item => item.orderId === orderId.value) ||
    (orderId.value === demo.orderId ? demo : null)
  if (existing) {
    router.push('/after-sales/' + existing.id)
    return
  }
  if (!eligible.value || !reason.value) return

  const item = {
    id: 'AS-' + Date.now().toString(36).toUpperCase(),
    orderId: orderId.value,
    amount: amount.value,
    status: 'review',
    reason: reason.value,
    note: note.value,
  }
  store.cases.unshift(item)
  router.push('/after-sales/' + item.id)
}

function append() {
  if (sale.value === demo) {
    store.cases.unshift({ ...demo, status: 'review', note: note.value, files: files.value })
  } else {
    Object.assign(sale.value, { status: 'review', note: note.value, files: files.value })
  }
  router.push('/after-sales/' + sale.value.id)
}

function send() {
  const content = draft.value.trim()
  if (!content) return

  messages.value.push(
    ['我', content],
    [
      '见山客服 Agent',
      orderId.value === 'DEMO-0618'
        ? '演示回复：包裹正在运输中，详情见订单物流。'
        : '演示回复：你可以打开订单详情查看当前状态。',
    ]
  )
  draft.value = ''
}
</script>

<template>
  <!-- 售后记录列表 -->
  <template v-if="route.name === 'cases'">
    <Breadcrumbs :parents="[['我的账户', '/account']]" current="我的售后" />
    <h1 class="page-title">我的售后</h1>

    <div class="account-layout">
      <AccountSidebar />

      <section class="panel">
        <h3>售后记录</h3>
        <p v-if="!cases.length">还没有售后记录。</p>
        <div
          v-for="item in cases"
          :key="item.id"
          class="line-item"
        >
          <div class="grow">
            <b>{{ item.id }}</b><br>
            <small>关联订单 {{ item.orderId }}</small>
          </div>
          <strong>¥{{ item.amount.toLocaleString() }}</strong>
          <span class="badge amber">{{ statuses[item.status][0] }}</span>
          <RouterLink class="btn outline" :to="'/after-sales/' + item.id">查看进度</RouterLink>
        </div>
      </section>
    </div>
  </template>

  <template v-else>
    <Breadcrumbs :parents="breadcrumbs" :current="pageTitles[route.name]" />

    <div class="between page-title">
      <h1>{{ pageTitles[route.name] }}</h1>
      <span v-if="reference">{{ sale ? '售后单号　' + sale.id : '订单号　' + orderId }}</span>
    </div>

    <div v-if="!reference || (['case', 'materials'].includes(route.name) && !sale) || (route.name === 'request' && !eligible)" class="panel empty">
      <h2>{{ route.name === 'request' && reference ? '当前订单状态暂不可申请此类退款' : '未找到记录或记录不可查看' }}</h2>
      <RouterLink class="btn" to="/orders">返回我的订单</RouterLink>
    </div>

    <div v-else class="split" :class="{ 'chat-layout': route.name === 'chat' }">
      <!-- 申请售后 -->
      <form v-if="route.name === 'request'" class="panel stack" @submit.prevent="submit">
        <h3>填写申请</h3>
        <hr>
        <label>售后类型<input value="仅退款（未发货）" readonly></label>
        <div class="fields">
          <label>
            申请原因
            <select v-model="reason" required>
              <option disabled value="">请选择原因</option>
              <option>不再需要商品</option>
              <option>收货信息有误</option>
              <option>其他原因</option>
            </select>
          </label>
          <label>申请金额<input :value="'¥' + amount" readonly></label>
        </div>
        <label>
          补充说明（选填）
          <textarea v-model="note" rows="3" maxlength="500"></textarea>
        </label>
        <p>提交后进入人工审核，可在「我的售后」查看进度。</p>
        <button class="btn">提交售后申请</button>
      </form>

      <!-- 补充材料 -->
      <form v-else-if="route.name === 'materials'" class="panel stack" @submit.prevent="append">
        <span class="badge amber">待补材料</span>
        <h2>{{ statuses.materials[1] }}</h2>
        <p class="notice">{{ statuses.materials[2] }}</p>
        <label>
          补充说明
          <textarea v-model="note" rows="4" required maxlength="500"></textarea>
        </label>
        <label>
          相关凭证（选填）
          <input
            type="file"
            accept="image/*"
            multiple
            @change="files = Array.from($event.target.files, file => file.name)"
          >
        </label>
        <button class="btn">提交补充材料</button>
      </form>

      <!-- 售后详情 -->
      <section v-else-if="route.name === 'case'" class="panel stack">
        <span class="badge amber">{{ status[0] }}</span>
        <h2>{{ status[1] }}</h2>
        <p>{{ status[2] }}</p>
        <hr>
        <h3>处理记录</h3>
        <ol class="timeline">
          <li>
            <b>{{ status[0] }}</b><br>
            <small>{{ status[2] }}</small>
          </li>
          <li>
            <b>提交申请</b><br>
            <small>{{ sale.reason }}</small>
          </li>
        </ol>
        <RouterLink
          v-if="status === statuses.materials"
          class="btn"
          :to="'/after-sales/' + sale.id + '/materials'"
        >
          补充材料
        </RouterLink>
        <RouterLink v-else class="btn outline" to="/after-sales">返回我的售后</RouterLink>
        <details v-if="sale === demo">
          <summary>查看演示状态</summary>
          <div class="actions">
            <RouterLink
              v-for="(labels, key) in statuses"
              :key="key"
              class="btn outline"
              :to="{ name: 'case', params: { id: sale.id }, query: { preview: key } }"
            >
              {{ labels[0] }}
            </RouterLink>
          </div>
        </details>
      </section>

      <!-- 订单客服 -->
      <section v-else class="panel stack chat">
        <h3 class="chat-title">
          <span class="chat-mark" aria-hidden="true">山</span>见山客服 Agent
        </h3>
        <hr>
        <div class="messages" aria-live="polite">
          <div v-for="([who, msg], index) in messages" :key="index" :class="{ mine: who === '我' }">
            <small>{{ who }}</small>
            <p>{{ msg }}</p>
          </div>
        </div>
        <RouterLink v-if="orderId === 'DEMO-0618'" :to="'/orders/' + orderId + '/logistics'">
          查看完整物流　→
        </RouterLink>
        <form class="composer" @submit.prevent="send">
          <input
            v-model="draft"
            placeholder="输入你的问题…"
            aria-label="输入你的问题"
            maxlength="500"
            required
          >
          <button class="btn">发送</button>
        </form>
      </section>

      <aside class="summary stack">
        <h3>{{ route.name === 'chat' ? '当前咨询的订单' : '关联订单' }}</h3>
        <div class="line-item">
          <img :src="reference.image" alt="">
          <b>{{ reference.name }}</b>
        </div>
        <div class="between">
          <span>订单号</span>
          <b>{{ orderId }}</b>
        </div>
        <div v-if="route.name === 'chat'" class="between">
          <span>订单状态</span>
          <b>
            {{ order?.status || (orderId === 'DEMO-0618' ? '已发货' : orderId === 'DEMO-0613' ? '已完成' : '待发货') }}
          </b>
        </div>
        <div class="between">
          <span>订单金额</span>
          <b>¥{{ amount.toLocaleString() }}</b>
        </div>
        <RouterLink v-if="route.name === 'chat'" :to="'/orders/' + orderId" class="btn outline">
          查看订单详情
        </RouterLink>
        <RouterLink v-else :to="'/orders/' + orderId + '/support'" class="btn outline">
          联系订单客服
        </RouterLink>
      </aside>
    </div>
  </template>
</template>
