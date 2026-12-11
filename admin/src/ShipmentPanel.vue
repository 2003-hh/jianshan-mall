<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { adminOrderRequest } from './adminApi.js'

const props = defineProps({ order: { type: Object, required: true } })
const emit = defineEmits(['changed', 'access-error'])
const carriers = { SF: '顺丰速运', STO: '申通快递' }
const stageNames = {
  WAITING_PICKUP: '等待揽收', PICKED_UP: '已揽收', IN_TRANSIT: '运输中', OUT_FOR_DELIVERY: '派送中', SIGNED: '已签收',
}
const address = computed(() => props.order.address)
const carrier = ref('')
const shipment = ref(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const path = computed(() => '/' + encodeURIComponent(props.order.orderNo) + '/shipment')
const shipped = computed(() => Boolean(props.order.trackingNo || props.order.shippedAt || ['SHIPPED','COMPLETED','DELIVERED'].includes(props.order.status)))
const dateText = date => date ? new Date(date).toLocaleString('zh-CN', { hour12: false }) : ''
let active = true

function accessFailure(failure) {
  if (failure.status !== 401 && (failure.status !== 403 || failure.code === 'INVALID_CSRF_TOKEN' || ['SIMULATION_DISABLED', 'SHIPMENT_SIMULATION_DISABLED'].includes(failure.code))) return false
  emit('access-error', failure)
  return true
}

async function refresh() {
  loading.value = true
  try {
    const data = await adminOrderRequest(path.value)
    if (active) shipment.value = data?.trackingNo ? data : null
  } catch (failure) {
    if (!active || accessFailure(failure)) return
    if (failure.status === 404) shipment.value = null
    else error.value = '暂时无法读取物流，请重试。'
  } finally { if (active) loading.value = false }
}

watch(shipped, value => {
  if (value && !shipment.value && !loading.value) void refresh()
}, { immediate: true })
onBeforeUnmount(() => { active = false })

async function update(suffix, method, body, message) {
  if (busy.value || loading.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await adminOrderRequest(path.value + suffix, method, body)
    if (!active) return
    notice.value = message
    await refresh()
    if (active) emit('changed')
  } catch (failure) {
    if (!active || accessFailure(failure)) return
    error.value = failure.status === 409 ? '订单或运单已更新，已重新读取，请核对后再操作。'
      : failure.code === 'INVALID_CSRF_TOKEN' ? '安全令牌已刷新，请重试。'
        : failure.message || '操作结果暂未确认，请刷新物流。'
    if (failure.status === 409) {
      await refresh()
      if (active) emit('changed')
    }
  } finally { if (active) busy.value = false }
}
</script>

<template>
  <section v-if="order.canShip || shipped || shipment || error" class="list-head shipment-admin" aria-label="发货与物流">
    <h3>{{ shipment?.simulated || order.canShip ? '模拟物流' : '物流' }}</h3>
    <form v-if="order.canShip && !shipment" class="ship-form" @submit.prevent="update('', 'POST', { carrierCode: carrier }, '已发货。')">
      <p v-if="address">请核对收件快照：{{ address.name }}，{{ address.region }} {{ address.street }}</p>
      <label>承运商<select v-model="carrier" required><option disabled value="">选择承运商</option>
        <option v-for="(name, code) in carriers" :key="code" :value="code">{{ name }}</option></select></label>
      <button class="primary" type="submit" :disabled="busy || !carrier">确认发货</button>
    </form>
    <p v-if="loading" role="status">正在读取运单…</p>
    <template v-if="shipment">
      <p>{{ carriers[shipment.carrierCode] || shipment.carrierCode }}　运单号 {{ shipment.trackingNo }}</p>
      <p>{{ stageNames[shipment.stage] || shipment.stage }}<template v-if="shipment.signedAt"> · 签收于 {{ dateText(shipment.signedAt) }}</template></p>
      <p v-if="shipment.nextStepAt">下一站预计 {{ dateText(shipment.nextStepAt) }}</p>
      <p v-if="!shipment.events?.length">暂无详细轨迹。</p>
      <ol v-else class="shipment-events">
        <li v-for="event in shipment.events" :key="event.stepNo">
          <strong>{{ stageNames[event.stage] || event.stage }}</strong>
          <time :datetime="event.occurredAt">{{ dateText(event.occurredAt) }}</time>
          <span>{{ event.description }}</span>
        </li>
      </ol>
      <div v-if="shipment.simulationControlsEnabled && !shipment.signedAt" class="shipment-actions">
        <button type="button" :disabled="busy || loading" @click="update('/advance', 'POST', { version: shipment.version }, '已推进到下一站。')">推进到下一站</button>
        <button type="button" :disabled="busy || loading" @click="update('/simulation', 'PATCH', { autoEnabled: !shipment.autoEnabled, version: shipment.version }, shipment.autoEnabled ? '已暂停自动推进。' : '已恢复自动推进。')">
          {{ shipment.autoEnabled ? '暂停自动推进' : '恢复自动推进' }}
        </button>
      </div>
    </template>
    <p v-else-if="shipped && !loading && !error">暂无详细轨迹。<template v-if="order.trackingNo">运单号 {{ order.trackingNo }}</template></p>
    <p v-if="order.receiptConfirmedAt">确认收货于 {{ dateText(order.receiptConfirmedAt) }} · {{ order.receiptSource === 'SYSTEM' ? '系统自动确认' : '买家确认' }}</p>
    <p v-if="order.receiptDueAt && !order.receiptConfirmedAt">预计自动确认 {{ dateText(order.receiptDueAt) }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <button v-if="shipped" type="button" :disabled="busy || loading" @click="error = ''; refresh(); emit('changed')">刷新物流</button>
  </section>
</template>

<style scoped>
.shipment-admin{border-top:1px solid var(--line);display:grid;gap:10px}
.shipment-admin h3{margin:0}
.shipment-admin > button,.ship-form button{justify-self:start}
.ship-form{display:grid;gap:10px;max-width:32rem}
.shipment-actions{display:flex;flex-wrap:wrap;gap:8px}
.shipment-events{margin:0;padding-inline-start:24px}
.shipment-events li{padding-block:5px}
.shipment-events time,.shipment-events span{display:block;color:var(--muted)}
</style>
