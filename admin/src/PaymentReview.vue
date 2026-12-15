<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { adminOrderRequest } from './adminApi.js'

const props = defineProps({ number: String, names: Object })
const emit = defineEmits(['changed', 'access-error'])
const review = ref(null)
const busy = ref(false)
const message = ref('')
let disposed = false
onBeforeUnmount(() => { disposed = true })

async function inspect(recheck = false) {
  if (busy.value || (recheck && !review.value?.needsReview)) return
  const path = '/' + encodeURIComponent(props.number) + '/payment-review'
  busy.value = true
  message.value = ''
  try {
    try {
      review.value = await (recheck ? adminOrderRequest(path + '/recheck', 'POST') : adminOrderRequest(path))
      if (recheck) message.value = '已按原支付号重新核验。'
    } catch (error) {
      if (disposed || !recheck || error.status !== 409) throw error
      review.value = await adminOrderRequest(path)
      message.value = '核查状态已变化，已读取最新结果。'
    }
    if (!disposed) emit('changed')
  } catch (error) {
    if (disposed) return
    review.value = null
    if ([401, 403].includes(error.status)) emit('access-error', error)
    else message.value = error.status === 503 ? '支付渠道暂不可用，请稍后再查。' : '核查信息读取失败，请重试。'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="catalog review">
    <header>
      <h2>支付核查</h2>
      <button :disabled="busy" @click="inspect()">{{ busy ? '核查中…' : review ? '刷新核查信息' : '查看核查信息' }}</button>
      <button v-if="review?.needsReview === true" class="primary" :disabled="busy" @click="inspect(true)">按原支付号重新核验</button>
    </header>
    <p v-if="message" role="status">{{ message }}</p>
    <dl v-if="review">
      <div><dt>支付号</dt><dd>{{ review.paymentNo || '暂无支付流水' }}</dd></div>
      <div><dt>订单与支付</dt><dd>{{ names[review.status] || review.status }} · {{ { PAID: '已付款', UNPAID: '未付款', REFUNDED: '已退款' }[review.paymentStatus] || review.paymentStatus }}</dd></div>
      <div><dt>核查状态</dt><dd>{{ review.needsReview ? '待人工核查' : '无需人工核查' }}</dd></div>
      <div><dt>异常原因</dt><dd>{{ review.lastErrorCode || '无' }}</dd></div>
    </dl>
  </section>
</template>

<style scoped>
.review { padding: 16px 20px; }
header { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
h2 { margin-right: auto; font-size: 17px; }
dl { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(210px,100%),1fr)); gap: 16px; border-top: 1px solid var(--line); }
dl, p { margin-top: 14px; padding-top: 12px; }
dt { color: var(--muted); font-size: 13px; margin-bottom: 5px; }
</style>
