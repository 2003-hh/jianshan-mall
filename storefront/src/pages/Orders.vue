<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import AccountSidebar from '../AccountSidebar.vue'
import ShipmentDetails from '../ShipmentDetails.vue'
import { shipmentStages, localOrderTime } from '../shipmentUi.js'
import PaymentControls from '../PaymentControls.vue'
import { forgetPayment, hasPaymentMarker, latestPayment, paymentMarkerChanged, resolvePaymentAction, trackPayment } from '../paymentReturn.js'
import Breadcrumbs from '../Breadcrumbs.vue'
import { useStore } from '../store'
import { mallError } from '../mallApi.js'
import { tradeReason } from '../tradeUi.js'
import { beginOrderPayment, orderStatuses, queryOrderPayment } from '../orderApi.js'

const route = useRoute()
const store = useStore()
const page = ref(1)
const result = ref(null)
const order = ref(null)
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const cancelError = ref('')
const cancellation = ref(null)
const receiptDialog = ref(null)
const showShipment = computed(() => route.name === 'logistics' || Boolean(order.value?.trackingNo || order.value?.shippedAt || order.value?.shipmentStage))
const receiptError = ref('')
const confirming = ref(false)
const returningOrder = ref('')
const currentPaymentOrder = ref(null)
const paymentError = ref('')
const activity = ref('')
const action = ref('')
const paid = computed(() => currentPaymentOrder.value?.paymentStatus === 'PAID')
const paymentTarget = computed(() => route.name === 'order' ? order.value?.orderNo : returningOrder.value)
const canCheck = computed(() => !!paymentTarget.value && !paid.value && action.value !== 'NONE')
let paymentContext = 0
let timer
let pollsRemaining = 0
const pollDelay = 5000
const pollLimit = 12
let requestId = 0
const list = computed(() => route.name === 'orders')
const visibleOrders = computed(() => (result.value?.items ?? []).map(item => {
  const known = currentPaymentOrder.value
  if (item.orderNo !== known?.orderNo) return item
  if (item.paymentStatus === 'PAID' && known.paymentStatus !== 'PAID') return item
  return known.paymentStatus === 'PAID' || (known.version ?? 0) >= (item.version ?? 0) ? known : item
}))
const lastPage = computed(() => Math.max(1, Math.ceil((result.value?.total ?? 0) / 10)))
const tabs = ['', 'PENDING_PAYMENT', 'PAID_PENDING_SHIPMENT', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'REFUNDED']
const statusLabel = status => orderStatuses[status] || status
const breadcrumbs = computed(() => {
  const parents = [['我的账户', '/account']]
  if (!list.value) parents.push(['我的订单', '/orders'])
  if (route.name === 'logistics') parents.push(['订单详情', { name: 'order', params: { id: route.params.id } }])
  return parents
})

async function load(checkPayment = true) {
  const id = ++requestId
  loading.value = true
  error.value = ''
  try {
    if (list.value) {
      const query = new URLSearchParams({ page: page.value, size: 10 })
      if (route.query.status) query.set('status', route.query.status)
      const data = await store.privateRequest('/orders?' + query)
      if (id !== requestId) return
      result.value = data
      if (page.value > lastPage.value) {
        page.value = lastPage.value
        if (data.total) return await load()
      }
    } else {
      const data = await store.privateRequest('/orders/' + encodeURIComponent(route.params.id))
      if (id === requestId) {
        order.value = data
        if (checkPayment && route.name === 'order' && data.status === 'PENDING_PAYMENT' && data.paymentStatus !== 'PAID') {
          void refreshPayment()
        } else if (route.name === 'order' && (data.paymentStatus === 'PAID' || data.status !== 'PENDING_PAYMENT')) {
          currentPaymentOrder.value = data
          action.value = 'NONE'
          if (data.paymentStatus === 'PAID') forgetPayment(store.user?.userId, data.orderNo)
        }
      }
    }
  } catch (failure) {
    if (id === requestId && failure.name !== 'AbortError') error.value = failure.status === 404
      ? '未找到订单或订单不可查看。' : mallError(failure, '暂时无法读取订单，请重试。')
  } finally {
    if (id === requestId) loading.value = false
  }
}

watch([() => route.name, () => route.params.id, () => route.query.status, () => store.user?.userId], (_, prior) => {
  resetPayment()
  page.value = 1
  order.value = null
  cancelError.value = ''
  cancellation.value?.close()
  receiptError.value = ''
  receiptDialog.value?.close()
  const userId = store.user?.userId
  const accountChanged = prior?.length && prior[3] !== userId
  if (accountChanged) result.value = null
  returningOrder.value = route.name === 'orders' ? latestPayment(userId) : ''
  if (!userId) { requestId++; return }
  void load()
  if (returningOrder.value) void refreshPayment()
}, { immediate: true })

watch(
  [() => order.value?.orderNo, () => order.value?.receiptDueAt, () => order.value?.status],
  ([number, due, status], _, onCleanup) => {
    if (!due || status !== 'SHIPPED') return
    const deadline = Date.parse(due)
    if (!Number.isFinite(deadline)) return
    let remaining = 12
    let timerId
    let active = true
    function schedule() {
      if (!active || !remaining || order.value?.orderNo !== number || order.value?.status !== 'SHIPPED') return
      const wait = deadline - Date.now()
      timerId = setTimeout(async () => {
        if (Date.now() >= deadline) {
          remaining--
          await load(false)
        }
        schedule()
      }, Math.min(2147483647, wait > 0 ? wait + 1000 : 5000))
    }
    onCleanup(() => { active = false; clearTimeout(timerId) })
    schedule()
  },
)

async function confirmReceipt() {
  if (confirming.value || !order.value?.canConfirmReceipt) return
  const number = order.value.orderNo
  const userId = store.user?.userId
  confirming.value = true
  receiptError.value = ''
  try {
    await store.privateRequest('/orders/' + encodeURIComponent(number) + '/confirm-receipt', { method: 'POST' })
  } catch (failure) {
    if (route.params.id === number && store.user?.userId === userId && failure.name !== 'AbortError') {
      receiptError.value = failure.status === 409 ? '当前状态已变化，请核对最新订单。'
        : mallError(failure, '暂时无法确认收货结果，请刷新后查看。')
    }
  } finally {
    confirming.value = false
    if (route.params.id === number && store.user?.userId === userId) {
      receiptDialog.value?.close()
      await load(false)
    }
  }
}

function resetPayment() {
  clearTimeout(timer)
  paymentContext++
  currentPaymentOrder.value = null
  paymentError.value = ''
  activity.value = ''
  action.value = ''
  pollsRemaining = 0
}

function schedulePoll() {
  clearTimeout(timer)
  if (action.value !== 'CHECK' || paid.value || !pollsRemaining) return
  pollsRemaining--
  timer = setTimeout(() => { void runPayment('query') }, pollDelay)
}

function refreshPayment() {
  pollsRemaining = pollLimit
  return runPayment('query')
}

async function runPayment(operation) {
  const id = paymentTarget.value
  const userId = store.user?.userId
  if (!id || !userId || busy.value || activity.value || paid.value) return
  if (operation === 'start' && !['START', 'CONTINUE'].includes(action.value)) return
  clearTimeout(timer)
  const context = ++paymentContext
  activity.value = operation
  paymentError.value = ''
  let navigating = false
  try {
    const data = await (operation === 'start' ? beginOrderPayment(store, id) : queryOrderPayment(store, id))
    if (context !== paymentContext || paymentTarget.value !== id || store.user?.userId !== userId) return
    if (data.order?.orderNo !== id) throw new Error('Unexpected payment order')
    const updated = data.order
    currentPaymentOrder.value = updated
    if (route.name === 'order') order.value = updated
    action.value = resolvePaymentAction(data, hasPaymentMarker(userId, id))
    if (paid.value || action.value === 'NONE') {
      forgetPayment(userId, id)
      if (list.value && paid.value) void load(false)
    }
    if (operation === 'start' && !paid.value && action.value !== 'NONE' && data.checkoutUrl) {
      const url = new URL(data.checkoutUrl)
      if (url.protocol !== 'https:') throw new Error('Invalid checkout URL')
      trackPayment(userId, id)
      window.location.assign(url.href)
      navigating = true
      return
    }
    schedulePoll()
  } catch (failure) {
    if (context !== paymentContext || failure.name === 'AbortError') return
    action.value = failure.status === 404 ? 'NONE' : 'CHECK'
    if (failure.status === 404) forgetPayment(userId, id)
    if (failure.status === 404 || failure.status === 409) {
      await load(false)
      if (context !== paymentContext) return
      if (route.name === 'order' && order.value?.paymentStatus === 'PAID') {
        currentPaymentOrder.value = order.value
        action.value = 'NONE'
        forgetPayment(userId, id)
        return
      }
    }
    paymentError.value = failure.status === 404 ? '未找到可查询的订单。'
      : failure.code === 'PAYMENT_UNAVAILABLE' ? '沙箱收银台暂不可用，请稍后查询或重试。'
      : mallError(failure, '暂时无法确认支付状态。请保留订单号，稍后重查。')
    schedulePoll()
  } finally {
    if (context === paymentContext && !navigating) activity.value = ''
  }
}

function restorePage(event) {
  if (!event.persisted) return
  resetPayment()
  if (route.name === 'orders') returningOrder.value ||= latestPayment(store.user?.userId)
  void load()
  if (route.name === 'orders' && returningOrder.value) void refreshPayment()
}

function onPaymentStorage(event) {
  const userId = store.user?.userId
  if (route.name === 'order' && !paymentTarget.value) return
  if (!['order', 'orders'].includes(route.name) || !paymentMarkerChanged(event, userId, paymentTarget.value)) return
  if (route.name === 'orders' && event.newValue && !returningOrder.value) returningOrder.value = latestPayment(userId)
  resetPayment()
  if (paymentTarget.value) void refreshPayment()
}

onMounted(() => {
  window.addEventListener('pageshow', restorePage)
  window.addEventListener('pagehide', resetPayment)
  window.addEventListener('storage', onPaymentStorage)
})
onUnmounted(() => {
  window.removeEventListener('pageshow', restorePage)
  window.removeEventListener('pagehide', resetPayment)
  window.removeEventListener('storage', onPaymentStorage)
  resetPayment()
  requestId++
})

function turn(number) {
  page.value = number
  void load()
}

async function cancelOrder() {
  if (busy.value || activity.value || !order.value?.canCancel) return
  clearTimeout(timer)
  const id = order.value.orderNo
  busy.value = true
  cancelError.value = ''
  try {
    await store.privateRequest('/orders/' + encodeURIComponent(id) + '/cancel', { method: 'POST' })
  } catch (failure) {
    if (failure.name !== 'AbortError' && route.params.id === id) {
      cancelError.value = failure.code === 'PAYMENT_REQUIRES_RECONCILIATION'
        ? '此订单已发起过支付，需要先核对渠道状态。'
        : mallError(failure, '暂时无法确认取消结果，请查询订单状态。')
    }
  } finally {
    busy.value = false
    if (route.params.id === id) {
      cancellation.value?.close()
      await load()
    }
  }
}
</script>

<template>
  <Breadcrumbs :parents="breadcrumbs" :current="{ orders: '我的订单', order: '订单详情', logistics: '物流详情' }[route.name]" />

  <template v-if="list">
    <h1 class="page-title">我的订单</h1>
    <div class="account-layout">
      <AccountSidebar />
      <section class="panel">
        <section v-if="returningOrder" class="panel stack payment-return" aria-label="刚才的付款">
          <div class="between"><h2>刚才的付款</h2><RouterLink :to="{ name: 'order', params: { id: returningOrder } }">查看订单</RouterLink></div>
          <small>订单号　{{ returningOrder }}</small>
          <PaymentControls :action="action" :activity="activity" :paid="paid" :error="paymentError" :can-check="canCheck" :unavailable="action === 'NONE' && !paid"
            @pay="runPayment('start')" @check="refreshPayment" />
        </section>
        <nav class="tabs" aria-label="订单状态">
          <RouterLink v-for="key in tabs" :key="key"
            :class="{ active: (route.query.status || '') === key }"
            :to="{ name: 'orders', query: key ? { status: key } : {} }">
            {{ key ? statusLabel(key) : '全部订单' }}
          </RouterLink>
        </nav>
        <p v-if="loading" role="status">正在加载订单…</p>
        <p v-else-if="error" role="alert">{{ error }} <button class="btn outline" @click="load">重试</button></p>
        <template v-else>
          <p v-if="!result?.items.length" class="empty">当前状态下没有订单。</p>
          <div v-for="item in visibleOrders" :key="item.orderNo" class="order-row">
            <div class="order-meta"><small>订单号　{{ item.orderNo }}</small><span class="order-status">{{ statusLabel(item.status) }}</span></div>
            <p v-if="item.shipmentStage" class="shipment-preview">模拟物流 · {{ shipmentStages[item.shipmentStage] || item.shipmentStage }}</p>
            <div class="line-item">
              <b class="grow">{{ item.items?.[0]?.name || item.createdAt?.replace('T', ' ') || '商城订单' }}</b>
              <strong>¥{{ item.payable }}</strong>
              <RouterLink class="btn outline" :to="{ name: 'order', params: { id: item.orderNo } }">订单详情</RouterLink>
            </div>
          </div>
          <div v-if="lastPage > 1" class="between ruled" aria-label="订单分页">
            <button class="btn outline" :disabled="page === 1" @click="turn(page - 1)">上一页</button>
            <span>第 {{ page }} / {{ lastPage }} 页</span>
            <button class="btn outline" :disabled="page === lastPage" @click="turn(page + 1)">下一页</button>
          </div>
        </template>
      </section>
    </div>
  </template>

  <p v-else-if="loading" class="panel" role="status">正在加载订单…</p>
  <section v-else-if="error" class="panel stack">
    <p role="alert">{{ error }}</p>
    <div class="actions"><RouterLink to="/orders" class="btn">返回我的订单</RouterLink><button class="btn outline" @click="load">重试</button></div>
  </section>
  <template v-else-if="order">
    <div class="between page-title order-title"><h1>{{ route.name === 'logistics' ? '物流详情' : '订单详情' }}</h1><span>订单号　{{ order.orderNo }}</span></div>
    <div class="split order-detail">
      <div class="stack">
        <section class="panel stack">
          <div class="between"><h3>订单状态</h3><span class="badge">{{ statusLabel(order.status) }}</span></div>
          <p v-if="order.status === 'CREATING'">订单正在确认库存，可稍后刷新。</p>
          <p v-else-if="order.status === 'CLOSING'">取消正在处理，可稍后刷新。</p>
          <p v-else-if="order.status === 'CREATE_FAILED'">订单创建失败。{{ order.failureCode ? tradeReason(order.failureCode, '请重新选购。') : '请重新选购。' }}</p>
          <p v-if="order.expiresAt && order.status === 'PENDING_PAYMENT'">付款期限　{{ order.expiresAt.replace('T', ' ') }}</p>
          <p v-if="(order.shipmentStage || order.trackingNo) && route.name === 'order'">
            {{ order.shipmentStage ? '模拟物流 · ' + (shipmentStages[order.shipmentStage] || order.shipmentStage) : '运单号 ' + order.trackingNo }}
          </p>
          <p v-if="order.signedAt">
            {{ order.status === 'SHIPPED' ? '已签收，待确认收货' : '物流签收' }}　{{ localOrderTime(order.signedAt) }}
          </p>
          <p v-if="order.receiptDueAt && !order.receiptConfirmedAt">预计自动确认　{{ localOrderTime(order.receiptDueAt) }}</p>
          <p v-if="order.receiptConfirmedAt">确认收货　{{ localOrderTime(order.receiptConfirmedAt) }}（{{ order.receiptSource === 'SYSTEM' ? '系统自动确认' : '买家确认' }}）</p>
          <RouterLink v-if="route.name === 'order' && (order.trackingNo || order.shippedAt || ['SHIPPED', 'DELIVERED', 'COMPLETED'].includes(order.status))"
            :to="{ name: 'logistics', params: { id: order.orderNo } }">查看物流　→</RouterLink>
          <button v-if="['CREATING', 'CLOSING'].includes(order.status)" class="btn outline" @click="load">刷新进度</button>
        </section>
        <ShipmentDetails v-if="showShipment" :key="order.orderNo" :order="order" :compact="route.name !== 'logistics'" @refresh-order="load(false)" />
        <section v-if="route.name !== 'logistics'" class="panel">
          <h3>商品清单</h3>
          <div v-for="line in order.items" :key="line.productId" class="line-item">
            <img v-if="line.imageUrl" :src="line.imageUrl" alt="">
            <b class="grow">{{ line.name || line.productName }}</b>
            <span>× {{ line.quantity }}</span><strong>¥{{ line.lineSubtotal }}</strong>
          </div>
        </section>
      </div>
      <aside class="summary stack checkout-receipt">
        <h3>订单摘要</h3>
        <p v-if="order.address">{{ order.address.name }}　{{ order.address.phone }}<br>{{ order.address.region }} {{ order.address.street }}</p>
        <div class="between"><span>商品金额</span><b>{{ order.subtotal == null ? '—' : '¥' + order.subtotal }}</b></div>
        <div class="between"><span>运费</span><b>{{ order.freight == null ? '—' : '¥' + order.freight }}</b></div>
        <hr>
        <div class="between"><span>订单金额</span><strong class="price">¥{{ order.payable }}</strong></div>
        <PaymentControls v-if="route.name === 'order'" :action="action" :activity="activity" :paid="paid"
          :error="paymentError" :busy="busy" :can-check="canCheck" :unavailable="action === 'NONE' && order.status === 'PENDING_PAYMENT'"
          @pay="runPayment('start')" @check="refreshPayment" />
        <template v-if="route.name === 'order'">
          <RouterLink v-if="order.canRequestRefund" class="btn outline" :to="{ name: 'request', params: { id: order.orderNo } }">申请售后</RouterLink>
          <RouterLink v-else-if="order.paymentStatus === 'PAID'" class="btn outline" :to="{ name: 'request', params: { id: order.orderNo } }">查看售后条件</RouterLink>
          <p v-if="order.afterSaleDeadlineAt">售后申请截止　{{ localOrderTime(order.afterSaleDeadlineAt) }}</p>
          <p v-if="!order.canRequestRefund && order.paymentStatus === 'PAID'">
            {{ order.afterSaleDeadlineAt && Date.parse(order.afterSaleDeadlineAt) <= Date.now() ? '已超过售后申请期限。' : '当前订单暂无可发起的售后申请。' }}
          </p>
          <RouterLink class="text-button" :to="{ name: 'chat', params: { id: order.orderNo } }">联系人工客服 →</RouterLink>
        </template>
        <p v-if="receiptError" role="alert">{{ receiptError }}</p>
        <button v-if="order.canConfirmReceipt" class="btn wide" :disabled="confirming" @click="receiptDialog.showModal()">确认收货</button>
        <p v-if="cancelError" role="alert">{{ cancelError }}</p>
        <button v-if="order.canCancel" class="btn outline" :disabled="busy || !!activity" @click="cancellation.showModal()">取消订单</button>
      </aside>
    </div>
  </template>
  <dialog ref="receiptDialog" class="photo-dialog order-cancel-dialog" aria-labelledby="receipt-title" @cancel="confirming && $event.preventDefault()">
    <div class="panel stack">
      <h2 id="receipt-title">确认收到商品？</h2>
      <p>请核对包裹和商品后确认。本次确认会完成订单。</p>
      <div class="actions">
        <button class="btn outline" :disabled="confirming" autofocus @click="receiptDialog.close()">暂不确认</button>
        <button class="btn" :disabled="confirming" @click="confirmReceipt">{{ confirming ? '正在确认…' : '确认已收到' }}</button>
      </div>
    </div>
  </dialog>
  <dialog ref="cancellation" class="photo-dialog order-cancel-dialog" aria-labelledby="cancel-title" @cancel="busy && $event.preventDefault()">
    <div class="panel stack">
      <h2 id="cancel-title">取消这笔订单？</h2>
      <p>取消成功后，可重新选购商品。</p>
      <div class="actions">
        <button class="btn outline" :disabled="busy" autofocus @click="cancellation.close()">保留订单</button>
        <button class="btn" :disabled="busy" @click="cancelOrder">{{ busy ? '正在取消…' : '确认取消' }}</button>
      </div>
    </div>
  </dialog>
</template>

<style scoped>
.payment-return { margin-bottom: 20px; }
.order-cancel-dialog { width: min(420px, calc(100% - 32px)); }
</style>

