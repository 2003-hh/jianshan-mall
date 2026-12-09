<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useStore } from './store.js'
import { mallError } from './mallApi.js'
import { carrierNames, shipmentStages, localOrderTime } from './shipmentUi.js'

const props = defineProps({ order: { type: Object, required: true }, compact: Boolean })
const emit = defineEmits(['refresh-order'])
const store = useStore()
const shipment = ref(null)
const loading = ref(false)
const error = ref('')
let active = true

async function load(refreshOrder = false) {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const data = await store.privateRequest('/orders/' + encodeURIComponent(props.order.orderNo) + '/shipment')
    if (active) {
      shipment.value = data?.trackingNo ? data : null
      if (refreshOrder) emit('refresh-order')
    }
  } catch (failure) {
    if (!active || failure.name === 'AbortError') return
    if (failure.status === 404) shipment.value = null
    else error.value = mallError(failure, '暂时无法读取物流，请重试。')
  } finally { if (active) loading.value = false }
}

onMounted(() => load())
onBeforeUnmount(() => { active = false })
</script>

<template>
  <section class="panel stack" aria-label="物流轨迹">
    <div class="between"><h3>{{ shipment?.simulated ? '模拟物流' : '物流轨迹' }}</h3>
      <button type="button" class="text-button" :disabled="loading" @click="load(true)">刷新物流</button></div>
    <p v-if="loading" role="status">正在查询物流…</p>
    <p v-else-if="error" role="alert">{{ error }}</p>
    <template v-else-if="shipment">
      <p>{{ carrierNames[shipment.carrierCode] || shipment.carrierCode }}　运单号 {{ shipment.trackingNo }}</p>
      <p v-if="shipment.signedAt">签收时间　{{ localOrderTime(shipment.signedAt) }}</p>
      <ol v-if="!compact" class="tracking-events">
        <li v-for="event in shipment.events" :key="event.stepNo">
          <b>{{ shipmentStages[event.stage] || event.stage }}</b>
          <time :datetime="event.occurredAt">{{ localOrderTime(event.occurredAt) }}</time>
          <p>{{ event.description }}</p>
        </li>
      </ol>
      <p v-if="!shipment.events?.length">暂无详细轨迹。</p>
    </template>
    <p v-if="!loading && !error && !shipment && order.trackingNo">运单号 {{ order.trackingNo }}。暂无详细轨迹。</p>
    <p v-else-if="!loading && !error && !shipment">{{ order.shippedAt || order.trackingNo || ['SHIPPED','DELIVERED','COMPLETED'].includes(order.status) ? '暂无详细轨迹。' : '等待商家发货。' }}</p>
  </section>
</template>

<style scoped>
.tracking-events{margin:0;padding-inline-start:24px}
.tracking-events li{padding:8px 0}
.tracking-events time{display:block;font-size:.9em}
</style>
