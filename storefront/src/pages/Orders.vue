<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import AccountSidebar from '../AccountSidebar.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import { useStore } from '../store'
import { DEMO_USER } from '../demoAuth'

const route = useRoute()
const store = useStore()

const demo = [
  { id: 'DEMO-0621', status: '待发货', name: '降噪蓝牙耳机', total: 599, image: '/products/noise-cancelling-earbuds.png' },
  { id: 'DEMO-0618', status: '待收货', name: '降噪蓝牙耳机', total: 599, image: '/products/noise-cancelling-earbuds.png' },
  { id: 'DEMO-0613', status: '已完成', name: '65W GaN 快充充电器', total: 199, image: '/products/gan-fast-charger.png' },
].map(item => ({
  ...item,
  lines: [{ name: item.name, image: item.image, quantity: 1, price: item.total }],
}))

const all = computed(() => [...store.orders, ...(store.user === DEMO_USER ? demo : [])])
const selectingOrder = computed(() => route.name === 'order-support')
const order = computed(() => all.value.find(item => item.id === route.params.id))
const filtered = computed(() =>
  all.value.filter(item => selectingOrder.value || !route.query.status || item.status === route.query.status)
)
const shipped = computed(() => ['待收货', '已完成'].includes(order.value?.status))
const breadcrumbs = computed(() => {
  const parents = [['我的账户', '/account']]
  if (!['orders', 'order-support'].includes(route.name)) parents.push(['我的订单', '/orders'])
  if (route.name === 'logistics' && order.value) {
    parents.push(['订单详情', { name: 'order', params: { id: order.value.id } }])
  }
  return parents
})

const log = [
  ['运输中', '06 月 19 日 08:42　包裹已到达中转站。'],
  ['运输中', '06 月 18 日 19:26　包裹已离开发货地。'],
  ['已揽收', '06 月 18 日 16:15　承运商已揽收包裹。'],
  ['已发货', '06 月 18 日 15:40　商家已完成发货。'],
]
</script>

<template>
  <Breadcrumbs
    :parents="breadcrumbs"
    :current="{ orders: '我的订单', 'order-support': '订单客服', order: '订单详情', logistics: '物流详情' }[route.name]"
  />

  <!-- 订单列表 -->
  <template v-if="route.name === 'orders' || selectingOrder">
    <h1 class="page-title">{{ selectingOrder ? '订单客服' : '我的订单' }}</h1>

    <div class="account-layout">
      <AccountSidebar />

      <section class="panel">
        <p v-if="selectingOrder">选择需要咨询的订单。</p>
        <nav v-else class="tabs" aria-label="订单状态">
          <RouterLink
            v-for="name in ['全部订单', '待付款', '待发货', '待收货', '已完成']"
            :key="name"
            :class="{ active: (route.query.status || '全部订单') === name }"
            :to="{ name: 'orders', query: name === '全部订单' ? {} : { status: name } }"
          >
            {{ name }}
          </RouterLink>
        </nav>

        <p v-if="!filtered.length" class="empty">当前状态下没有订单。</p>

        <div v-for="item in filtered" :key="item.id" class="order-row">
          <div class="order-meta">
            <small>订单号　{{ item.id }}</small>
            <span class="order-status" :class="{ delivered: item.status === '已完成' }">{{ item.status }}</span>
          </div>
          <div class="line-item">
            <img :src="item.lines[0].image" alt="">
            <b class="grow">
              {{ item.lines[0].name }}<span v-if="item.lines.length > 1"> 等 {{ item.lines.length }} 件</span>
            </b>
            <strong>¥{{ item.total.toLocaleString() }}</strong>
            <RouterLink v-if="selectingOrder" class="btn outline" :to="{ name: 'chat', params: { id: item.id } }">咨询此订单</RouterLink>
            <RouterLink v-else class="btn outline" :to="'/orders/' + item.id">订单详情</RouterLink>
          </div>
        </div>
      </section>
    </div>
  </template>

  <!-- 订单详情 / 物流详情 -->
  <template v-else-if="order">
    <div class="between page-title order-title">
      <h1>{{ route.name === 'logistics' ? '物流详情' : '订单详情' }}</h1>
      <span>订单号　{{ order.id }}</span>
    </div>

    <div class="split order-detail">
      <div class="stack">
        <section class="panel stack">
          <div class="between">
            <h3>物流跟踪</h3>
            <span class="badge">{{ order.status === '待收货' ? '已发货' : order.status }}</span>
          </div>
          <hr>
          <ol v-if="shipped && order.id === 'DEMO-0618'" class="timeline">
            <li
              v-for="[name, desc] in (route.name === 'logistics' ? log : [log[0], log[3]])"
              :key="desc"
            >
              <b>{{ name }}</b><br>
              <small>{{ desc }}</small>
            </li>
          </ol>
          <p v-else>{{ shipped ? '暂无更多物流记录。' : '订单发货后将在这里显示物流进度。' }}</p>
          <RouterLink
            v-if="shipped && route.name === 'order'"
            :to="'/orders/' + order.id + '/logistics'"
          >
            查看完整物流　→
          </RouterLink>
        </section>

        <section class="panel">
          <h3>商品清单</h3>
          <div v-for="line in order.lines" :key="line.name" class="line-item">
            <img :src="line.image" alt="">
            <b class="grow">{{ line.name }}</b>
            <span>× {{ line.quantity }}</span>
            <strong>¥{{ (line.price * line.quantity).toLocaleString() }}</strong>
          </div>
        </section>
      </div>

      <aside class="summary stack checkout-receipt">
        <h3>{{ route.name === 'logistics' ? '配送信息' : '订单摘要' }}</h3>
        <p v-if="route.name === 'logistics' && order.id === 'DEMO-0618'">
          普通快递 · 演示运单 JS-0618-01
        </p>
        <p v-if="order.address">
          {{ order.address.name }}　{{ order.address.region }} {{ order.address.street }}
        </p>
        <div class="between">
          <span>商品金额</span>
          <b>¥{{ order.total.toLocaleString() }}</b>
        </div>
        <div class="between">
          <span>运费</span>
          <b>¥0</b>
        </div>
        <hr>
        <div class="between">
          <span>{{ order.status === '待付款' ? '应付金额' : '实付金额' }}</span>
          <strong class="price">¥{{ order.total.toLocaleString() }}</strong>
        </div>
        <hr>
        <RouterLink v-if="order.status === '待付款'" class="btn wide" :to="'/payment/' + order.id">
          去付款
        </RouterLink>
        <RouterLink
          v-if="order.status === '待发货'"
          class="btn outline wide"
          :to="'/orders/' + order.id + '/after-sale'"
        >
          申请售后
        </RouterLink>
        <h3>咨询这笔订单</h3>
        <p>客服会带上订单信息，帮你查物流或售后。</p>
        <RouterLink class="btn" :to="'/orders/' + order.id + '/support'">联系订单客服　→</RouterLink>
      </aside>
    </div>
  </template>

  <!-- 订单不存在 -->
  <div v-else class="panel empty">
    <h2>未找到订单或订单不可查看</h2>
    <RouterLink to="/orders" class="btn">返回我的订单</RouterLink>
  </div>
</template>
