<script setup>
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { productRepository } from './products.js'

const props = defineProps({ source: Object, busy: Boolean, error: String })
const emit = defineEmits(['save', 'cancel', 'access-error'])
const localTime = value => {
  if (!value) return ''
  const date = new Date(value)
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 19)
}
const form = ref({
  name: props.source.name || '', description: props.source.description || '',
  startTime: localTime(props.source.startTime), endTime: localTime(props.source.endTime),
  paymentTimeoutMinutes: props.source.paymentTimeoutMinutes ?? 15,
  items: (props.source.items || []).map(item => ({ ...item })),
})
const keyword = ref('')
const results = ref([])
const page = ref(1)
const total = ref(0)
const loading = ref(false)
const searchError = ref('')
const warning = ref('')
const selected = computed(() => new Set(form.value.items.map(i => String(i.productId))))
let request = 0
async function search(target = 1) {
  const id = ++request
  loading.value = true
  searchError.value = ''
  try {
    const data = await productRepository.list({ active: true, keyword: keyword.value.trim(), page: target, size: 10 })
    if (request !== id) return
    results.value = data.items
    for (const item of form.value.items) {
      const match = data.items.find(p => String(p.id) === String(item.productId))
      if (match) item.normalPrice = match.price
    }
    page.value = target
    total.value = data.total
  } catch (error) {
    if (request !== id) return
    if ([401,403].includes(error.status)) emit('access-error', error)
    else searchError.value = '读取在售商品失败，请重新搜索。'
  } finally { if (request === id) loading.value = false }
}
onMounted(() => search())
onBeforeUnmount(() => request++)
function add(product) {
  if (form.value.items.length >= 200 || selected.value.has(String(product.id))) return
  form.value.items.push({ productId: product.id, productName: product.name, normalPrice: product.price, seckillPrice: '', totalStock: 1 })
  warning.value = ''
}
const cents = price => BigInt(String(price).split('.')[0]) * 100n + BigInt((String(price).split('.')[1] || '').padEnd(2, '0').slice(0, 2))
function submit() {
  const { name, description, startTime, endTime, paymentTimeoutMinutes, items } = form.value
  if (!name.trim()) return warning.value = '请填写活动名称。'
  if (new Date(startTime) >= new Date(endTime)) return warning.value = '结束时间须晚于开始时间。'
  if (items.length > 200) return warning.value = '单场最多可选 200 种商品。'
  if (!items.length) return warning.value = '请至少添加一种在售商品。'
  for (const item of items) {
    const price = String(item.seckillPrice).trim()
    if (!/^\d{1,36}(\.\d{1,2})?$/.test(price) || cents(price) <= 0n || (item.normalPrice != null && cents(price) >= cents(item.normalPrice))) {
      warning.value = item.productName + ' 的秒杀价须大于零且低于原价，最多两位小数。'
      return
    }
  }
  warning.value = ''
  emit('save', {
    name: name.trim(), description: description.trim(), startTime: new Date(startTime).toISOString(),
    endTime: new Date(endTime).toISOString(), paymentTimeoutMinutes,
    items: items.map(({productId, seckillPrice, totalStock}) => ({productId, seckillPrice: String(seckillPrice).trim(), totalStock})),
  })
}
</script>

<template>
  <form class="draft" @submit.prevent="submit">
    <fieldset class="catalog fields" :disabled="busy">
      <label>活动名称<input v-model="form.name" required maxlength="100"></label>
      <label>付款期限（分钟）<input v-model.number="form.paymentTimeoutMinutes" type="number" min="1" max="2147483647" required></label>
      <label>开始时间（本地时间）<input v-model="form.startTime" type="datetime-local" step="1" required></label>
      <label>结束时间（本地时间）<input v-model="form.endTime" type="datetime-local" step="1" required></label>
      <label class="wide">活动描述<textarea v-model="form.description" rows="2" maxlength="1000"></textarea></label>
    </fieldset>
    <fieldset class="catalog" :disabled="busy">
      <h2>选择在售商品</h2>
      <div class="search">
        <input v-model="keyword" aria-label="搜索在售商品" placeholder="输入商品名或编码" @keydown.enter.prevent="search()">
        <button type="button" @click="search()">搜索</button>
      </div>
      <p v-if="loading">正在读取商品…</p>
      <p v-else-if="searchError" class="error">{{ searchError }}</p>
      <template v-else>
        <div class="choices">
          <button v-for="p in results" :key="p.id" type="button" :disabled="selected.has(String(p.id)) || form.items.length >= 200" @click="add(p)">
            <b>{{ p.name }}</b><small>{{ p.code }} · ¥{{ p.price }} · 库存 {{ p.stock }}</small>
            <span>{{ selected.has(String(p.id)) ? '已选' : '＋ 添加' }}</span>
          </button>
        </div>
        <div class="pager"><button type="button" :disabled="page === 1" @click="search(page-1)">上一页</button>
          共 {{ total }} 件 · 第 {{ page }} 页
          <button type="button" :disabled="page * 10 >= total" @click="search(page+1)">下一页</button>
        </div>
      </template>
    </fieldset>
    <fieldset class="catalog wide" :disabled="busy">
      <h2>已选商品 · {{ form.items.length }} 种</h2>
      <p>每人每场每种限购 1 件。保存草稿不占库存，发布时统一划拨。</p>
      <div v-for="(item,i) in form.items" :key="item.productId" class="line">
        <div><b>{{ item.productName || '商品 #' + item.productId }}</b><small v-if="item.normalPrice != null">普通售价 ¥{{ item.normalPrice }}</small></div>
        <label>秒杀价（元）<input v-model="item.seckillPrice" inputmode="decimal" required></label>
        <label>划拨数量<input v-model.number="item.totalStock" type="number" min="1" max="2147483647" required></label>
        <button type="button" @click="form.items.splice(i,1)">移除</button>
      </div>
      <p v-if="warning || error" role="alert" class="error">{{ warning || error }}</p>
      <div class="pager"><button type="button" @click="emit('cancel')">返回</button><button class="primary">{{ busy ? '正在保存…' : '保存草稿' }}</button></div>
    </fieldset>
  </form>
</template>

<style scoped>
.draft { display:grid; grid-template-columns:1fr 1fr; gap:16px; align-items:start }
fieldset { min-width:0; margin:0; padding:20px }
input { min-width:0; width:100% }
.search,.pager { display:flex; gap:10px; align-items:center; justify-content:flex-end; margin-top:14px; font-size:14px }
.search button { flex:none }
.choices { max-height:270px; overflow:auto; margin-top:10px }
.choices button { width:100%; display:grid; grid-template-columns:1fr auto; text-align:left; margin-bottom:5px; font-size:14px; gap:4px }
.choices span { grid-column:2; grid-row:1/3; align-self:center }
small,p { display:block; color:var(--muted); margin-top:4px }
.line { display:grid; grid-template-columns:2fr 1fr 1fr auto; align-items:end; gap:14px; padding-top:16px; margin-top:16px; border-top:1px solid var(--line) }
@media(max-width:1150px){.draft {grid-template-columns:1fr}}
@media(max-width:650px){.fields {grid-template-columns:1fr}.line {grid-template-columns:1fr 1fr}.line div {grid-column:1/-1}fieldset{padding:14px}}
</style>
