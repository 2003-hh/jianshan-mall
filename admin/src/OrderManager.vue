<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import PaymentReview from './PaymentReview.vue'
import ShipmentPanel from './ShipmentPanel.vue'
import { adminOrderRequest } from './adminApi.js'

const emit = defineEmits(['access-error'])
const names = { CREATING: '创建中', CREATE_FAILED: '创建失败', PENDING_PAYMENT: '待付款', CLOSING: '取消处理中', CANCELLED: '已取消', PAID_PENDING_SHIPMENT: '待发货', SHIPPED: '待收货', COMPLETED: '已完成', REFUNDED: '已退款' }
const filters = ref({ orderNo: '', status: '' })
const page = ref(1)
const result = ref({ items: [], total: 0 })
const lastPage = computed(() => Math.max(1, Math.ceil(result.value.total / 10)))
const detail = ref(null)
const viewingOrder = ref('')
const loading = ref(true)
const error = ref('')
const dateText = value => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
let requestId = 0

async function load({ background = false, target = page.value } = {}) {
  page.value = target
  const id = ++requestId
  if (!background) {
    loading.value = true
    error.value = ''
    detail.value = null
  }
  try {
    if (viewingOrder.value) {
      const data = await adminOrderRequest('/' + encodeURIComponent(viewingOrder.value))
      if (requestId === id) detail.value = data
    } else {
      const query = new URLSearchParams({ page: page.value, size: 10 })
      for (const [key, value] of Object.entries(filters.value)) if (value.trim()) query.set(key, value.trim())
      const data = await adminOrderRequest('?' + query)
      if (requestId !== id) return
      result.value = data
      if (page.value > lastPage.value && data.total) return await load({ target: lastPage.value })
      if (!data.total) page.value = 1
    }
  } catch (failure) {
    if (requestId !== id) return
    if ([401, 403].includes(failure.status)) emit('access-error', failure)
    else if (!background) error.value = failure.status === 404 ? '未找到订单。' : '暂时无法读取订单，请重试。'
  } finally {
    if (requestId === id) loading.value = false
  }
}

function syncLocation() {
  const hash = location.hash
  if (!/^#orders(?:\/|$)/.test(hash)) return
  try { viewingOrder.value = decodeURIComponent(hash.slice(8)) }
  catch { viewingOrder.value = hash.slice(8) }
  void load()
}
onMounted(() => window.addEventListener('hashchange', syncLocation))
syncLocation()
onBeforeUnmount(() => {
  window.removeEventListener('hashchange', syncLocation)
  requestId++
})
</script>

<template>
  <div class="workspace">
    <div class="page-head">
      <div><h1>{{ viewingOrder ? '订单详情' : '订单管理' }}</h1><p v-if="viewingOrder">{{ viewingOrder }}</p></div>
      <a v-if="viewingOrder" href="#orders">← 返回订单列表</a>
    </div>
    <section :class="detail ? 'detail' : 'catalog'" aria-label="商家订单">
      <div v-if="!viewingOrder" class="list-head">
        <form class="filters" @submit.prevent="load({ target: 1 })">
          <label>订单号<input v-model="filters.orderNo" maxlength="255" placeholder="输入订单号"></label>
          <label>状态<select v-model="filters.status" @change="load({ target: 1 })"><option value="">全部状态</option><option v-for="(name, key) in names" :key="key" :value="key">{{ name }}</option></select></label>
          <button type="submit" class="primary">查询</button>
        </form>
      </div>
      <p v-if="loading" class="empty" role="status">正在加载订单…</p>
      <p v-else-if="error" class="empty" role="alert">{{ error }} <button type="button" @click="load()">重试</button></p>
      <template v-else-if="!viewingOrder">
        <table v-if="result.items.length">
          <thead><tr><th scope="col">订单号</th><th scope="col">订单状态</th><th scope="col">应付金额</th><th scope="col">收件人</th><th scope="col">创建时间</th><th scope="col">操作</th></tr></thead>
          <tbody><tr v-for="row in result.items" :key="row.orderNo">
            <th scope="row">{{ row.orderNo }}</th><td data-label="订单状态">{{ names[row.status] || row.status }}</td>
            <td data-label="应付金额">¥{{ row.payable }}</td><td data-label="收件人">{{ [row.address?.name, row.address?.phone].filter(Boolean).join(' ') || '—' }}</td><td data-label="创建时间">{{ dateText(row.createdAt) }}</td>
            <td class="actions"><a :href="'#orders/' + encodeURIComponent(row.orderNo)">查看详情</a></td>
          </tr></tbody>
        </table>
        <p v-else class="empty">没有匹配的订单。</p>
        <footer class="list-pagination">
          <span>共 {{ result.total }} 笔订单</span>
          <div v-if="lastPage > 1" class="page-buttons" aria-label="订单分页">
            <button type="button" :disabled="page === 1" @click="load({ target: page - 1 })">上一页</button>
            <span>第 {{ page }} / {{ lastPage }} 页</span>
            <button type="button" :disabled="page === lastPage" @click="load({ target: page + 1 })">下一页</button>
          </div>
        </footer>
      </template>
      <template v-else-if="detail">
        <section class="catalog overview">
          <div>
            <span class="mode">{{ names[detail.status] || detail.status }}</span>
            <p class="amount">应付金额 <strong>¥{{ detail.payable }}</strong></p>
            <small>运费　{{ detail.freight == null ? '—' : '¥' + detail.freight }}</small>
          </div>
          <div>
            <h2>订单时间</h2>
            <p><small>创建　</small>{{ dateText(detail.createdAt) }}</p>
            <p><small>付款　</small>{{ dateText(detail.paidAt) }}</p>
          </div>
          <div>
            <h2>收件信息</h2>
            <template v-if="detail.address">
              <p>{{ detail.address.name }}　{{ detail.address.phone }}</p>
              <p>{{ detail.address.region }} {{ detail.address.street }}</p>
            </template>
            <p v-else>暂无收件信息</p>
          </div>
        </section>
        <section class="catalog goods">
          <h2>商品明细</h2>
          <table v-if="detail.items?.length" aria-label="商品明细">
            <thead><tr><th scope="col">商品</th><th scope="col">数量</th><th scope="col">单价</th><th scope="col">小计</th></tr></thead>
            <tbody><tr v-for="line in detail.items" :key="line.productId">
              <th scope="row">
                <span class="product">
                  <img v-if="line.imageUrl" :src="line.imageUrl" alt="" referrerpolicy="no-referrer" @error="$event.target.hidden = true">
                  <span><b>{{ line.name || line.productName }}</b><small>{{ line.productCode }}</small></span>
                </span>
              </th>
              <td data-label="数量">{{ line.quantity }}</td>
              <td data-label="单价">¥{{ line.unitPrice }}</td>
              <td data-label="小计"><strong>¥{{ line.lineSubtotal }}</strong></td>
            </tr></tbody>
          </table>
          <p v-else class="empty">暂无商品明细</p>
        </section>
        <PaymentReview :key="'review-' + detail.orderNo" :number="detail.orderNo" :names="names" @changed="load({ background: true })" @access-error="emit('access-error', $event)" />
        <ShipmentPanel class="catalog" :key="detail.orderNo" :order="detail" @changed="load({ background: true })" @access-error="emit('access-error', $event)" />
      </template>
    </section>
  </div>
</template>

<style scoped>
.page-head, .detail { overflow-wrap: anywhere; }
.page-head a { flex: none; font-size: 14px; text-underline-offset: 4px; }
.detail { display: grid; gap: 16px; font-size: 14px; font-variant-numeric: tabular-nums; }
.detail h2 { font-size: 17px; margin-bottom: 12px; }
.overview { display: grid; grid-template-columns: 1fr 1fr 1.35fr; }
.overview > div { padding: 22px; }
.overview > div:first-child { background: #e7eee5; }
.overview > div + div { border-left: 1px solid var(--line); }
.overview small { color: var(--muted); font-size: 13px; }
.overview p { margin-top: 5px; }
.amount strong { font-size: 26px; margin-left: 6px; }
.goods { padding: 20px; }
.goods :is(td, th):last-child { text-align: right; }
@media (max-width: 1000px) {
  .overview { grid-template-columns: 1fr 1fr; }
  .overview > div:last-child { grid-column: 1/-1; border: 0; border-top: 1px solid var(--line); }
}
@media (max-width: 700px) {
  .page-head { flex-wrap: wrap; }
  .overview { display: block; }
  .overview > div, .goods { padding: 16px; }
  .goods tr { grid-template-columns: repeat(3, minmax(0, 1fr)); padding-inline: 0; }
}
</style>
