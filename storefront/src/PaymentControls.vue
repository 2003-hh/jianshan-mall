<script setup>
defineProps({
  action: String,
  activity: String,
  paid: Boolean,
  unavailable: Boolean,
  error: String,
  busy: Boolean,
  canCheck: Boolean,
})
defineEmits(['pay', 'check'])
</script>

<template>
  <div class="stack">
    <p v-if="paid" role="status">已付款</p>
    <p v-else-if="activity === 'start'" role="status">正在打开收银台…</p>
    <p v-else-if="activity === 'query'" role="status">正在核实付款状态…</p>
    <p v-else-if="action === 'CHECK'" role="status">付款结果待确认。返回商城后可查询结果，请勿重复支付。</p>
    <p v-else-if="action === 'START'" role="status">尚未发起支付。</p>
    <p v-else-if="action === 'CONTINUE'">尚未付款。若已关闭支付宝，可继续付款重新打开收银台。</p>
    <p v-else-if="unavailable" role="status">当前无法发起付款。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <button v-if="!activity && (action === 'START' || action === 'CONTINUE')" class="btn wide"
      :disabled="busy" @click="$emit('pay')">{{ action === 'CONTINUE' ? '继续付款' : '去付款' }}</button>
    <button v-if="canCheck" class="btn outline wide" :disabled="!!activity || busy" @click="$emit('check')">
      {{ activity === 'query' ? '正在查询…' : '查询付款结果' }}
    </button>
  </div>
</template>
