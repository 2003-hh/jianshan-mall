<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStore } from '../store'
import Breadcrumbs from '../Breadcrumbs.vue'
import { mallError } from '../mallApi'

const route = useRoute()
const router = useRouter()
const store = useStore()

const titles = {
  cart: '购物车',
  checkout: '确认订单',
  payment: '收银台',
  result: '支付结果',
}

const steps = ['购物车', '确认订单', '支付', '完成']
const stepIndexes = { cart: 0, checkout: 1, payment: 2 }

const addressId = ref(null)
const addressLoading = ref(false)
const addressError = ref('')
let addressRequest = 0

const lines = computed(() =>
  route.name === 'cart' ? store.cart : store.purchase ? [store.purchase] : store.selected
)
const selected = computed(() => (route.name === 'cart' ? store.selected : lines.value))
const total = computed(() =>
  selected.value.reduce((sum, line) => sum + line.price * line.quantity, 0)
)
const order = computed(() => store.orders.find(item => item.id === route.params.id))
const address = computed(
  () => store.addresses.find(item => item.id === addressId.value) || store.address
)

async function loadAddresses() {
  const request = ++addressRequest
  addressLoading.value = route.name === 'checkout'
  addressError.value = ''
  addressId.value = null
  if (!addressLoading.value) return
  const requested = String(route.query.addressId ?? '')
  try {
    await store.loadAddresses()
    if (request === addressRequest) {
      addressId.value = store.addresses.find(item => String(item.id) === requested)?.id ?? null
    }
  } catch (error) {
    if (request === addressRequest && error.name !== 'AbortError') {
      addressError.value = mallError(error, '暂时无法加载收货地址，请重试。')
    }
  } finally {
    if (request === addressRequest) addressLoading.value = false
  }
}

watch([() => route.name, () => route.query.addressId], loadAddresses, { immediate: true })

const status = computed(() => {
  if (order.value?.status === '待发货') return 'success'
  return route.query.state === 'failed' ? 'failed' : 'pending'
})
const currentStep = computed(() =>
  route.name === 'result' ? (status.value === 'success' ? 3 : 2) : stepIndexes[route.name]
)
const breadcrumbs = computed(() => {
  const parents = [['首页精选', '/']]
  if (route.name === 'checkout' && !store.purchase) parents.push(['购物车', '/cart'])
  if (order.value) {
    parents.push(['我的订单', '/orders'], ['订单详情', { name: 'order', params: { id: order.value.id } }])
  }
  return parents
})

const payResults = {
  pending: { title: '正在确认支付结果', text: '已返回商城，正在查询支付渠道的结果。' },
  success: { title: '支付成功', text: '这笔订单已付款，可以在订单详情查看发货进度。' },
  failed: { title: '本次支付未成功', text: '订单已保留，可以返回收银台重新付款。' },
}

function checkout() {
  if (route.name === 'cart') {
    store.purchase = null
    router.push('/checkout')
    return
  }
  if (addressLoading.value || addressError.value || !store.user) return
  if (!address.value) {
    router.push({ name: 'address', query: { next: '/checkout' } })
    return
  }
  const value = store.submit(address.value)
  if (value) router.push('/payment/' + value.id)
}

function pay(state) {
  if (state === 'success') order.value.status = '待发货'
  router.push({ name: 'result', params: { id: order.value.id }, query: { state } })
}
</script>

<template>
  <Breadcrumbs :parents="breadcrumbs" :current="titles[route.name]" />

  <div class="between page-title">
    <h1>{{ titles[route.name] }}</h1>
    <ol class="steps">
      <li
        v-for="(name, index) in steps"
        :key="name"
        :class="{ current: index <= currentStep }"
        :aria-current="index === currentStep ? 'step' : undefined"
      >
        <span>{{ index + 1 }}</span>{{ name }}
      </li>
    </ol>
  </div>

  <!-- 购物车 / 确认订单 -->
  <template v-if="['cart', 'checkout'].includes(route.name)">
    <div v-if="!lines.length" class="panel empty basket-empty">
      <h2>{{ route.name === 'cart' ? '购物车里还没有商品' : '请选择要结算的商品' }}</h2>
      <p>遇到喜欢的商品，可以先加入购物车。</p>
      <RouterLink class="btn" to="/products">去逛逛 →</RouterLink>
    </div>

    <div v-else class="split">
      <div class="stack">
        <section v-if="route.name === 'checkout'" class="panel stack">
          <div class="between">
            <h3>收货地址</h3>
            <RouterLink :to="{ name: 'address', query: { next: '/checkout' } }">新增地址　›</RouterLink>
          </div>
          <hr>
          <p v-if="addressLoading" role="status">正在加载收货地址…</p>
          <div v-else-if="addressError">
            <p role="alert">{{ addressError }}</p>
            <button class="btn outline" @click="loadAddresses">重试</button>
          </div>
          <template v-else-if="address">
            <b>{{ address.name }}　{{ address.phone }}</b>
            <p>{{ address.region }}　{{ address.street }}</p>
            <label v-if="store.addresses.length > 1">
              切换地址
              <select v-model="addressId">
                <option :value="null">默认地址</option>
                <option v-for="item in store.addresses" :key="item.id" :value="item.id">
                  {{ item.region }} {{ item.street }}
                </option>
              </select>
            </label>
          </template>
          <p v-else>请添加收货地址。</p>
        </section>

        <section class="panel basket-lines">
          <h3 v-if="route.name === 'checkout'">核对商品</h3>
          <label v-else>
            <input
              type="checkbox"
              :checked="store.selected.length === store.cart.length"
              @change="store.cart.forEach(item => (item.selected = $event.target.checked))"
            >
            全选
          </label>

          <div v-for="line in lines" :key="line.id" class="line-item" :class="{ 'editable-line': route.name === 'cart' }">
            <input
              v-if="route.name === 'cart'"
              v-model="line.selected"
              type="checkbox"
              :aria-label="'选中' + line.name"
            >
            <img :src="line.image" :alt="line.name">
            <div class="grow">
              <b>{{ line.name }}</b><br>
              <small>{{ line.category }}</small>
            </div>
            <input
              v-if="route.name === 'cart'"
              v-model.number="line.quantity"
              type="number"
              min="1"
              :max="Math.min(99, line.stock ?? 99)"
              :aria-label="line.name + '数量'"
              @change="line.quantity = Math.min(99, line.stock ?? 99, Math.max(1, Number(line.quantity) || 1))"
            >
            <span v-else>× {{ line.quantity }}</span>
            <strong>¥{{ (line.price * line.quantity).toLocaleString() }}</strong>
            <button
              v-if="route.name === 'cart'"
              class="text-button"
              @click="store.cart = store.cart.filter(item => item.id !== line.id)"
            >
              移除
            </button>
          </div>

          <p v-if="route.name === 'checkout'" class="ruled">配送方式　普通快递</p>
          <small v-else>已选 {{ selected.length }} 件，共 {{ store.cart.length }} 件商品</small>
        </section>
      </div>

      <aside class="summary stack checkout-receipt">
        <h3>{{ route.name === 'cart' ? '订单摘要' : '结算明细' }}</h3>
        <div class="between">
          <span>商品金额</span>
          <b>¥{{ total.toLocaleString() }}</b>
        </div>
        <div class="between">
          <span>运费</span>
          <b>¥0</b>
        </div>
        <hr>
        <div class="between">
          <b>合计</b>
          <strong class="price">¥{{ total.toLocaleString() }}</strong>
        </div>
        <button class="btn wide" :disabled="!selected.length || addressLoading || !!addressError" @click="checkout">
          {{ route.name === 'cart' ? '去结算（' + selected.length + '）' : '提交订单' }}
        </button>
        <small>{{ route.name === 'cart' ? '仅结算已勾选的商品' : '提交后前往沙箱收银台付款' }}</small>
      </aside>
    </div>
  </template>

  <!-- 订单不存在 -->
  <div v-else-if="!order" class="panel empty">
    <h2>未找到演示订单</h2>
    <RouterLink to="/orders" class="btn">查看我的订单</RouterLink>
  </div>

  <!-- 收银台 -->
  <div v-else-if="route.name === 'payment'" class="split">
    <section class="panel stack">
      <h3>选择支付方式</h3>
      <div class="panel tinted">
        <b>第三方沙箱支付</b>
        <p>选择一种演示结果，查看商城支付回跳页面。</p>
      </div>
      <div class="actions">
        <button class="btn" @click="pay('success')">模拟支付成功</button>
        <button class="btn outline" @click="pay('pending')">模拟确认中</button>
        <button class="btn outline" @click="pay('failed')">模拟支付失败</button>
      </div>
    </section>
    <aside class="summary stack">
      <h3>应付金额</h3>
      <strong class="price">¥{{ order.total.toLocaleString() }}</strong>
      <p>订单号　{{ order.id }}</p>
    </aside>
  </div>

  <!-- 支付结果 -->
  <section v-else class="split panel result" :class="status">
    <div class="stack">
      <h2>{{ payResults[status].title }}</h2>
      <p>{{ payResults[status].text }}</p>
      <div class="actions">
        <button v-if="status === 'pending'" class="btn" @click="pay('success')">模拟确认成功</button>
        <RouterLink
          v-if="status === 'failed'"
          class="btn"
          :to="'/payment/' + order.id"
        >
          返回收银台
        </RouterLink>
        <RouterLink
          :class="['btn', status === 'success' ? '' : 'outline']"
          :to="'/orders/' + order.id"
        >
          查看订单详情
        </RouterLink>
      </div>
    </div>
    <aside class="panel stack">
      <p>订单金额</p>
      <strong class="price">¥{{ order.total.toLocaleString() }}</strong>
      <hr>
      <div class="between">
        <span>订单号</span>{{ order.id }}
      </div>
      <div class="between">
        <span>订单状态</span>{{ status === 'pending' ? '确认中' : order.status }}
      </div>
    </aside>
  </section>
</template>
