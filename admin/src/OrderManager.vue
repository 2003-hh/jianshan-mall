<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import ShipmentPanel from './ShipmentPanel.vue'
import { adminOrderRequest } from './adminApi.js'

const emit = defineEmits(['access-error'])
const names = { CREATING: '创建中', CREATE_FAILED: '创建失败', PENDING_PAYMENT: '待付款', CLOSING: '取消处理中', CANCELLED: '已取消', PAID_PENDING_SHIPMENT: '待发货', SHIPPED: '待收货', COMPLETED: '已完成', REFUNDED: '已退款' }
const orderNo = ref('')
const status = ref('')
const page = ref(1)
const rows = ref([])
const total = ref(0)
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / 10)))
const detail = ref(null)
const viewingOrder = ref('')
const loading = ref(true)
const error = ref('')
const dateText = value => value?.replace('T', ' ') || '—'
let requestId = 0

async function load() {
  const id = ++requestId
  loading.value = true
  error.value = ''
  detail.value = null
  try {
    if (viewingOrder.value) {
      const data = await adminOrderRequest('/' + encodeURIComponent(viewingOrder.value))
      if (requestId === id) detail.value = data
    } else {
      const query = new URLSearchParams({ page: page.value, size: 10 })
      if (orderNo.value.trim()) query.set('orderNo', orderNo.value.trim())
      if (status.value) query.set('status', status.value)
      const data = await adminOrderRequest('?' + query)
      if (requestId !== id) return
      rows.value = data.items
      total.value = data.total
      if (page.value > lastPage.value) {
        page.value = lastPage.value
        if (total.value) return await load()
      }
    }
  } catch (failure) {
    if (requestId !== id) return
    if ([401, 403].includes(failure.status)) emit('access-error', failure)
    else error.value = failure.status === 404 ? '未找到订单。' : '暂时无法读取订单，请重试。'
  } finally {
    if (requestId === id) loading.value = false
  }
}

async function refreshOrder() {
  const id = requestId
  try {
    const data = await adminOrderRequest('/' + encodeURIComponent(viewingOrder.value))
    if (id === requestId) detail.value = data
  } catch (failure) {
    if (id === requestId && [401, 403].includes(failure.status)) emit('access-error', failure)
  }
}

function syncLocation() {
  const hash = location.hash
  if (!/^#orders(?:\/|$)/.test(hash)) return
  try { viewingOrder.value = hash.startsWith('#orders/') ? decodeURIComponent(hash.slice(8)) : '' }
  catch { viewingOrder.value = hash.slice(8) }
  void load()
}
onMounted(() => {
  window.addEventListener('hashchange', syncLocation)
  syncLocation()
})
onBeforeUnmount(() => {
  window.removeEventListener('hashchange', syncLocation)
  requestId++
})
function turn(target) {
  page.value = target
  void load()
}
</script>

<template>
  <div class="workspace">
    <div class="page-head">
      <div><h1>{{ viewingOrder ? '订单详情' : '订单管理' }}</h1><p v-if="viewingOrder">{{ viewingOrder }}</p></div>
      <a v-if="viewingOrder" href="#orders">返回订单列表</a>
    </div>
    <section class="catalog" aria-label="商家订单">
      <div v-if="!viewingOrder" class="list-head">
        <form class="filters" @submit.prevent="turn(1)">
          <label>订单号<input v-model="orderNo" maxlength="255" placeholder="输入订单号"></label>
          <label>状态<select v-model="status" @change="turn(1)"><option value="">全部状态</option><option v-for="(name, key) in names" :key="key" :value="key">{{ name }}</option></select></label>
          <button type="submit" class="primary">查询</button>
        </form>
      </div>
      <p v-if="loading" class="empty" role="status">正在加载订单…</p>
      <p v-else-if="error" class="empty" role="alert">{{ error }} <button type="button" @click="load">重试</button></p>
      <template v-else-if="!viewingOrder">
        <table v-if="rows.length">
          <thead><tr><th scope="col">订单号</th><th scope="col">订单状态</th><th scope="col">应付金额</th><th scope="col">收件人</th><th scope="col">创建时间</th><th scope="col">操作</th></tr></thead>
          <tbody><tr v-for="row in rows" :key="row.orderNo">
            <th scope="row">{{ row.orderNo }}</th><td data-label="订单状态">{{ names[row.status] || row.status }}</td>
            <td data-label="应付金额">¥{{ row.payable }}</td><td data-label="收件人">{{ [row.address?.name, row.address?.phone].filter(Boolean).join(' ') || '—' }}</td><td data-label="创建时间">{{ dateText(row.createdAt) }}</td>
            <td class="actions"><a :href="'#orders/' + encodeURIComponent(row.orderNo)">查看详情</a></td>
          </tr></tbody>
        </table>
        <p v-else class="empty">没有匹配的订单。</p>
        <footer class="list-pagination">
          <span>共 {{ total }} 笔订单</span>
          <div v-if="lastPage > 1" class="page-buttons" aria-label="订单分页">
            <button type="button" :disabled="page === 1" @click="turn(page - 1)">上一页</button>
            <span>第 {{ page }} / {{ lastPage }} 页</span>
            <button type="button" :disabled="page === lastPage" @click="turn(page + 1)">下一页</button>
          </div>
        </footer>
      </template>
      <template v-else-if="detail">
        <div class="list-head">
          <h2>{{ names[detail.status] || detail.status }}</h2>
          <p>应付 ¥{{ detail.payable }} · 运费 {{ detail.freight == null ? '—' : '¥' + detail.freight }}</p>
          <p>创建时间 {{ dateText(detail.createdAt) }} · 付款时间 {{ dateText(detail.paidAt) }}</p>
          <h3>收件快照</h3>
          <p v-if="detail.address">{{ detail.address.name }} {{ detail.address.phone }}<br>{{ detail.address.region }} {{ detail.address.street }}</p>
          <p v-else>暂无收件快照。</p>
          <h3>成交商品</h3>
        </div>
        <table v-if="detail.items?.length">
          <thead><tr><th scope="col">商品</th><th scope="col">数量</th><th scope="col">单价</th><th scope="col">小计</th></tr></thead>
          <tbody><tr v-for="line in detail.items" :key="line.productId">
            <th scope="row">{{ line.name || line.productName }}</th><td data-label="数量">{{ line.quantity }}</td>
            <td data-label="单价">¥{{ line.unitPrice }}</td><td data-label="小计">¥{{ line.lineSubtotal }}</td>
          </tr></tbody>
        </table>
        <ShipmentPanel :key="detail.orderNo" :order="detail" @changed="refreshOrder" @access-error="emit('access-error', $event)" />
      </template>
    </section>
  </div>
</template>
