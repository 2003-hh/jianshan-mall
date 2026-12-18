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
const choices = ref(null)
const addressId = ref(null)
const addressMessage = ref('')
const editableAddress = computed(() => route.name === 'order' && order.value?.seckill === true &&
  order.value.status === 'PENDING_PAYMENT' && order.value.paymentStatus !== 'PAID' && !closing(order.value))

async function changeAddress(save = false) {
  if (!editableAddress.value || busy.value || activity.value || (save && !addressId.value)) return
  const number = order.value.orderNo
  const user = store.user?.userId
  const current = () => order.value?.orderNo === number && store.user?.userId === user
  busy.value = true
  addressMessage.value = ''
  try {
    if (!save) {
      const rows = await store.privateRequest('/addresses')
      if (current()) {
        choices.value = rows
        addressId.value = null
      }
      return
    }
    await store.privateRequest('/orders/' + encodeURIComponent(number) + '/address', {
      method:'PUT', body:{ addressId:addressId.value },
    })
    if (!current()) return
    choices.value = null
    await load(false)
    if (current() && !error.value) addressMessage.value = '已更新本单收货地址。'
  } catch (e) {
    if (!current() || e.name === 'AbortError') return
    addressMessage.value = e.status === 409 ? '订单状态已变化，请核对最新信息。' : '暂时无法更换地址，请重新选择。'
    choices.value = null
    if (save) await load(false)
  } finally {
    if (current()) busy.value = false
  }
}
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
let returnTimer
let lastReturn = 0
let requestId = 0
const list = computed(() => route.name === 'orders')
const visibleOrders = computed(() => (result.value?.items ?? []).map(item => {
  const known = currentPaymentOrder.value
  if (item.orderNo !== known?.orderNo) return item
  if (closing(item) || item.status !== "PENDING_PAYMENT") return item
  if (item.paymentStatus === 'PAID' && known.paymentStatus !== 'PAID') return item
  return known.paymentStatus === 'PAID' || (known.version ?? 0) >= (item.version ?? 0) ? known : item
}))
const lastPage = computed(() => Math.max(1, Math.ceil((result.value?.total ?? 0) / 10)))
const tabs = ['', 'PENDING_PAYMENT', 'PAID_PENDING_SHIPMENT', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'REFUNDED']
const now = ref(Date.now())
let clock
let cashierOpened = false
function remaining(item) {
  if (item?.status !== 'PENDING_PAYMENT' || closing(item)) return ''
  const seconds = Math.ceil((Date.parse(item.expiresAt) - now.value) / 1000)
  if (!(seconds > 0)) return ''
  return Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0')
}

function onReturn() {
  now.value = Date.now()
  clearTimeout(returnTimer)
  if (document.hidden || activity.value || busy.value || loading.value || paid.value) return
  if (!cashierOpened && !closing(paymentOrder.value)) return
  returnTimer = setTimeout(() => {
    if (document.hidden || activity.value || busy.value || loading.value || paid.value) return
    if (Date.now() - lastReturn < 1000) return
    lastReturn = Date.now()
    if (closing(paymentOrder.value, lastReturn)) void load(false)
    else if (cashierOpened) void refreshPayment()
  }, 180)
}

function reserveTab() {
  // 浏览器只允许在点击事件中同步打开新标签页。
  const tab = window.open('about:blank', '_blank')
  if (tab) {
    tab.opener = null
    tab.document.title = '见山商城 · 正在打开支付宝'
    tab.document.body.textContent = '正在核对订单，请稍候…'
  }
  return tab
}

const cancelTarget = ref(null)
function closing(item, time = now.value) {
  if (item?.status === 'CLOSING') return '取消处理中'
  if (item?.status !== 'PENDING_PAYMENT') return ''
  if (item.closeReason === 'USER_CANCELLED') return '取消处理中'
  return Date.parse(item.expiresAt) <= time ? '正在确认付款结果' : ''
}
const paymentOrder = computed(() => list.value
  ? visibleOrders.value.find(row => row.orderNo === returningOrder.value) || currentPaymentOrder.value
  : order.value)

function askCancel(item) {
  cancelTarget.value = item
  cancellation.value.showModal()
}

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
      const returned = data.items.find(row => row.orderNo === returningOrder.value)
      if (returned && (closing(returned) || returned.status !== 'PENDING_PAYMENT')) {
        resetPayment()
        forgetPayment(store.user?.userId, returned.orderNo)
        returningOrder.value = ''
      } else if (checkPayment && returningOrder.value) {
        cashierOpened = true
        void refreshPayment()
      }
      if (page.value > lastPage.value) {
        page.value = lastPage.value
        if (data.total) return await load(false)
      }
    } else {
      const data = await store.privateRequest('/orders/' + encodeURIComponent(route.params.id))
      if (id === requestId) {
        order.value = data
        if (closing(data)) {
          resetPayment()
          forgetPayment(store.user?.userId, data.orderNo)
        } else if (checkPayment && route.name === 'order' && data.status === 'PENDING_PAYMENT' && data.paymentStatus !== 'PAID') {
          cashierOpened = hasPaymentMarker(store.user?.userId, data.orderNo)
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
  choices.value = null
  addressMessage.value = ''
  cancelTarget.value = null
  busy.value = false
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
  cashierOpened = false
  clearTimeout(returnTimer)
  paymentContext++
  currentPaymentOrder.value = null
  paymentError.value = ''
  activity.value = ''
  action.value = ''
  lastReturn = 0
}

function refreshPayment() {
  return runPayment('query')
}

async function runPayment(operation) {
  const id = paymentTarget.value
  const userId = store.user?.userId
  if (!id || !userId || busy.value || activity.value || paid.value) return
  if (closing(paymentOrder.value, Date.now())) return
  if (operation === 'start' && !['START', 'CONTINUE'].includes(action.value)) return
  clearTimeout(returnTimer)
  const context = ++paymentContext
  if (operation === 'query') {
    if (hasPaymentMarker(userId, id)) cashierOpened = true
    lastReturn = Date.now()
    if (action.value === 'CONTINUE') action.value = 'CHECK'
  }
  activity.value = operation
  paymentError.value = ''
  let tab
  try {
    if (operation === 'start') tab = reserveTab()
    const data = await (operation === 'start' ? beginOrderPayment(store, id) : queryOrderPayment(store, id))
    if (context !== paymentContext || paymentTarget.value !== id || store.user?.userId !== userId) return
    if (data.order?.orderNo !== id) throw new Error('Unexpected payment order')
    const updated = data.order
    currentPaymentOrder.value = updated
    if (route.name === 'order') order.value = updated
    action.value = closing(updated, Date.now()) ? 'NONE' : resolvePaymentAction(data, hasPaymentMarker(userId, id))
    if (paid.value || action.value === 'NONE') {
      cashierOpened = false
      forgetPayment(userId, id)
      if (list.value && paid.value) void load(false)
    }
    if (operation === 'start' && !paid.value && action.value !== 'NONE' && data.checkoutUrl) {
      const url = new URL(data.checkoutUrl)
      if (url.protocol !== 'https:') throw new Error('Invalid checkout URL')
      trackPayment(userId, id)
      action.value = 'CHECK'
      if (!tab) {
        cashierOpened = false
        window.location.assign(url.href)
        return
      }
      if (!tab.closed) {
        tab.location.replace(url.href)
        lastReturn = 0
        cashierOpened = true
        tab = null
      }
    }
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
  } finally {
    tab?.close()
    if (context === paymentContext) activity.value = ''
  }
}

function restorePage(event) {
  if (!event.persisted) return
  resetPayment()
  if (route.name === 'orders') returningOrder.value ||= latestPayment(store.user?.userId)
  void load()
}

function onPaymentStorage(event) {
  const userId = store.user?.userId
  if (route.name === 'order' && !paymentTarget.value) return
  if (!['order', 'orders'].includes(route.name) || !paymentMarkerChanged(event, userId, paymentTarget.value)) return
  if (route.name === 'orders' && event.newValue && !returningOrder.value) returningOrder.value = latestPayment(userId)
  if (!paymentTarget.value || activity.value || busy.value || paid.value) return
  // 其他标签页刚签发链接时不抢查渠道，结果变更只重读商城订单。
  if (event.newValue) {
    cashierOpened = true
    action.value = 'CHECK'
  } else {
    cashierOpened = false
    void load(false)
  }
}

onMounted(() => {
  clock = setInterval(() => { now.value = Date.now() }, 1000)
  document.addEventListener('visibilitychange', onReturn)
  window.addEventListener('focus', onReturn)
  window.addEventListener('pageshow', restorePage)
  window.addEventListener('pagehide', resetPayment)
  window.addEventListener('storage', onPaymentStorage)
})
onUnmounted(() => {
  clearInterval(clock)
  document.removeEventListener('visibilitychange', onReturn)
  window.removeEventListener('focus', onReturn)
  window.removeEventListener('pageshow', restorePage)
  window.removeEventListener('pagehide', resetPayment)
  window.removeEventListener('storage', onPaymentStorage)
  resetPayment()
  requestId++
})

function turn(number) {
  page.value = number
  void load(false)
}

async function cancelOrder() {
  const target = cancelTarget.value
  if (busy.value || activity.value || !target?.canCancel || closing(target, Date.now())) return
  const id = target.orderNo
  const user = store.user?.userId
  const active = () => cancelTarget.value === target && store.user?.userId === user
  const tracked = paymentTarget.value === id
  if (tracked) resetPayment()
  busy.value = true
  cancelError.value = ''
  try {
    const updated = await store.privateRequest('/orders/' + encodeURIComponent(id) + '/cancel', { method: 'POST' })
    if (!active()) return
    if (tracked) {
      forgetPayment(user, id)
      returningOrder.value = ''
    }
    if (list.value) {
      const index = result.value.items.findIndex(row => row.orderNo === id)
      if (index >= 0) result.value.items[index] = updated
    } else order.value = updated
  } catch (failure) {
    if (active() && failure.name !== 'AbortError') {
      cancelError.value = failure.status === 409
        ? '订单状态已变化，请核对最新状态。如已付款，订单将继续履约。'
        : mallError(failure, '暂时无法确认取消结果，请刷新订单。')
    }
  } finally {
    if (active()) {
      cancellation.value?.close()
      await load(false)
      if (active()) {
        busy.value = false
        if (tracked && paymentOrder.value?.status === 'PENDING_PAYMENT' && !closing(paymentOrder.value)) action.value = 'CHECK'
      }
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
        <section v-if="returningOrder" class="panel stack payment-return" aria-labelledby="recent-order-title">
          <div class="between"><h2 id="recent-order-title">刚才的订单</h2><RouterLink :to="{ name: 'order', params: { id: returningOrder } }">查看订单</RouterLink></div>
          <small>订单号　{{ returningOrder }}</small>
          <p v-if="remaining(paymentOrder)">剩余付款时间　{{ remaining(paymentOrder) }}</p>
          <p v-if="closing(paymentOrder)" role="status">{{ closing(paymentOrder) }}</p>
          <PaymentControls v-else :busy="busy" :action="action" :activity="activity" :paid="paid" :error="paymentError" :can-check="canCheck" :unavailable="action === 'NONE' && !paid"
            @pay="runPayment('start')" @check="refreshPayment" />
        </section>
        <p v-if="cancelError" role="alert">{{ cancelError }}</p>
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
            <div class="order-meta"><small>订单号　{{ item.orderNo }}</small><span class="order-status">{{ closing(item) || statusLabel(item.status) }}</span></div>
            <p v-if="item.shipmentStage" class="shipment-preview">模拟物流 · {{ shipmentStages[item.shipmentStage] || item.shipmentStage }}</p>
            <div class="line-item">
              <b class="grow">{{ item.items?.[0]?.name || item.createdAt?.replace('T', ' ') || '商城订单' }}</b>
              <strong>¥{{ item.payable }}</strong>
              <button v-if="closing(item)" class="btn outline" :disabled="busy" @click="load(false)">刷新进度</button>
              <button v-else-if="item.canCancel" class="btn outline" :disabled="busy || !!activity" @click="askCancel(item)">取消订单</button>
              <RouterLink class="btn outline" :to="{ name: 'order', params: { id: item.orderNo } }">{{ item.canPay && !closing(item) ? '查看并付款' : '订单详情' }}</RouterLink>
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
          <div class="between"><h3>订单状态</h3><span class="badge">{{ closing(order) || statusLabel(order.status) }}</span></div>
          <p v-if="order.status === 'CREATING'">订单正在确认库存，可稍后刷新。</p>
          <p v-else-if="order.status === 'CLOSING'">订单正在取消，请稍后刷新查看结果。</p>
          <p v-else-if="closing(order)">正在核对支付渠道记录，请稍后刷新。若已付款，订单将继续履约。</p>
          <p v-else-if="order.status === 'CREATE_FAILED'">订单创建失败。{{ order.failureCode ? tradeReason(order.failureCode, '请重新选购。') : '请重新选购。' }}</p>
          <p v-if="remaining(order)">剩余付款时间　{{ remaining(order) }}</p>
          <p v-if="order.expiresAt && order.status === 'PENDING_PAYMENT'">付款期限　{{ localOrderTime(order.expiresAt) }}</p>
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
          <button v-if="order.status === 'CREATING' || closing(order)" class="btn outline" @click="load(false)">刷新进度</button>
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
        <small v-if="order.seckill">秒杀订单</small>
        <p v-if="order.address">{{ order.address.name }}　{{ order.address.phone }}<br>{{ order.address.region }} {{ order.address.street }}</p>
        <template v-if="editableAddress">
          <button v-if="!choices" class="btn outline" :disabled="busy || !!activity" @click="changeAddress()">更换收货地址</button>
          <form v-else class="stack" @submit.prevent="changeAddress(true)">
            <label v-if="choices.length">本单收货地址
              <select v-model="addressId" required style="width:100%" :disabled="busy">
                <option disabled :value="null">请选择地址</option>
                <option v-for="a in choices" :key="a.id" :value="a.id">{{ a.name }} {{ a.phone }} {{ a.region }} {{ a.street }}</option>
              </select>
            </label>
            <RouterLink v-else to="/addresses">前往添加收货地址</RouterLink>
            <div class="actions">
              <button type="button" class="btn outline" :disabled="busy" @click="choices = null">取消</button>
              <button v-if="choices.length" class="btn" :disabled="!addressId || busy || !!activity">确认更换</button>
            </div>
          </form>
        </template>
        <p v-if="addressMessage" role="status">{{ addressMessage }}</p>
        <div class="between"><span>商品金额</span><b>{{ order.subtotal == null ? '—' : '¥' + order.subtotal }}</b></div>
        <div class="between"><span>运费</span><b>{{ order.freight == null ? '—' : '¥' + order.freight }}</b></div>
        <hr>
        <div class="between"><span>订单金额</span><strong class="price">¥{{ order.payable }}</strong></div>
        <PaymentControls v-if="route.name === 'order' && !closing(order) && order.status !== 'CANCELLED'" :action="action" :activity="activity" :paid="paid"
          :error="paymentError" :busy="busy || (editableAddress && !!choices)" :can-check="canCheck" :unavailable="action === 'NONE' && order.status === 'PENDING_PAYMENT'"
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
        <button v-if="order.canCancel && !closing(order)" class="btn outline" :disabled="busy || !!activity" @click="askCancel(order)">取消订单</button>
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
      <p>订单 {{ cancelTarget?.orderNo }} 将先核对付款结果。已付款的订单不会取消。</p>
      <div class="actions">
        <button class="btn outline" :disabled="busy" autofocus @click="cancellation.close()">保留订单</button>
        <button class="btn" :disabled="busy || !!activity || !!closing(cancelTarget)" @click="cancelOrder">{{ busy ? '正在取消…' : '确认取消' }}</button>
      </div>
    </div>
  </dialog>
</template>

<style scoped>
.payment-return {
  margin-bottom: 24px;
  padding: clamp(16px, 2vw, 26px);
  gap: 12px;
  background: #eaf0e7;
  border-left: 3px solid #365749;
}
.payment-return small { color: #465f54; overflow-wrap: anywhere; }
.payment-return a { text-decoration: underline; text-underline-offset: 4px; }
.payment-return :deep(.btn.outline:not(:hover)) { background: #fff; border-color: #bccdc0; }
.order-cancel-dialog { width: min(420px, calc(100% - 32px)); }
</style>
