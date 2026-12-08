<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStore } from '../store'
import Breadcrumbs from '../Breadcrumbs.vue'
import { mallError } from '../mallApi'
import { tradeError, tradeReason } from '../tradeUi.js'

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

const page = ref(1)
const loading = ref(true)
const busy = ref(false)
const requestError = ref('')
const feedback = ref('')
const preview = ref(null)
const addressLoading = ref(false)
const addressError = ref('')
let requestId = 0
let addressRequest = 0

const isCart = computed(() => route.name === 'cart')
const buyNow = computed(() => route.query.mode === 'BUY_NOW')
const lines = computed(() => isCart.value ? store.cartPage?.items ?? [] : preview.value?.items ?? [])
const summary = computed(() => store.cartPage?.summary)
const lastPage = computed(() => Math.max(1, Math.ceil((store.cartPage?.total ?? 0) / 10)))
const allSelected = computed(() => summary.value?.totalQuantity > 0 && summary.value.selectedQuantity === summary.value.totalQuantity)
const order = computed(() => store.orders.find(item => item.id === route.params.id))
const address = computed(() => preview.value?.address)
const addressTarget = computed(() => ({ name: 'address', query: { next: route.fullPath } }))

async function loadTrade() {
  const id = ++requestId
  loading.value = true
  requestError.value = ''
  preview.value = null
  try {
    if (isCart.value) {
      const result = await store.loadCart(page.value)
      if (id !== requestId || !result) return
      if (page.value > lastPage.value) {
        page.value = lastPage.value
        if (result.total) return await loadTrade()
      }
    } else if (route.name === 'checkout') {
      const body = { mode: buyNow.value ? 'BUY_NOW' : 'CART' }
      if (buyNow.value) {
        body.productId = Number(route.query.productId)
        body.quantity = Number(route.query.quantity)
        if (!Number.isSafeInteger(body.productId) || body.productId <= 0 ||
            !Number.isInteger(body.quantity) || body.quantity < 1 || body.quantity > 99) {
          requestError.value = '购买信息不完整，请回商品页重新选择。'
          return
        }
      }
      if (route.query.addressId) body.addressId = Number(route.query.addressId)
      const data = await store.privateRequest('/checkout/preview', { method: 'POST', body })
      if (id === requestId) preview.value = data
    }
  } catch (error) {
    if (id === requestId && error.name !== 'AbortError') requestError.value = tradeError(error, '暂时无法加载，请重试。')
  } finally {
    if (id === requestId) loading.value = false
  }
}

async function loadAddresses() {
  const id = ++addressRequest
  if (route.name !== 'checkout') return
  addressLoading.value = true
  addressError.value = ''
  try {
    await store.loadAddresses()
  } catch (error) {
    if (id === addressRequest && error.name !== 'AbortError') addressError.value = mallError(error, '暂时无法加载收货地址，请重试。')
  } finally {
    if (id === addressRequest) addressLoading.value = false
  }
}

watch(() => route.name, () => {
  page.value = 1
  feedback.value = ''
  void loadAddresses()
}, { immediate: true })
watch([() => route.name, () => route.name === 'checkout' ? route.fullPath : '', () => store.user?.userId], loadTrade, { immediate: true })

function switchAddress(value) {
  return router.replace({ name: 'checkout', query: { ...route.query, addressId: value || undefined } })
}

function turnPage(target) {
  if (busy.value || loading.value || target < 1 || target > lastPage.value) return
  page.value = target
  void loadTrade()
}

async function mutate(action, matchesGoal) {
  if (busy.value || loading.value) return
  busy.value = true
  feedback.value = ''
  try {
    await action()
  } catch (error) {
    if (error.code === 'VERSION_CONFLICT' && matchesGoal) {
      try {
        if ((await store.cartLine(matchesGoal.productId))?.quantity !== matchesGoal.quantity) feedback.value = tradeError(error)
      } catch { feedback.value = tradeError(error) }
    } else if (error.name !== 'AbortError') feedback.value = tradeError(error, '暂时无法确认修改结果，请核对购物车。')
  } finally {
    if (isCart.value && store.user) await loadTrade()
    busy.value = false
  }
}

function selectLine(line, selected) {
  return mutate(() => store.privateRequest('/cart/selection', {
    method: 'PATCH', body: line ? { scope: 'ITEM', id: line.id, version: line.version, selected } : { scope: 'ALL', selected },
  }))
}

function changeQuantity(line, event) {
  const input = event.target
  const quantity = Number(input.value)
  input.value = line.quantity
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > Math.min(99, line.stock ?? 0)) {
    feedback.value = '请填写库存范围内的整数数量。'
    return
  }
  if (quantity !== line.quantity) {
    return mutate(() => store.putCartLine(line.productId, quantity, line), {
      productId: line.productId, quantity,
    })
  }
}

function removeLine(line) {
  return mutate(() => store.privateRequest('/cart/items/' + line.id + '?version=' + line.version, { method: 'DELETE' }))
}

const status = computed(() => {
  if (order.value?.status === '待发货') return 'success'
  return route.query.state === 'failed' ? 'failed' : 'pending'
})
const currentStep = computed(() =>
  route.name === 'result' ? (status.value === 'success' ? 3 : 2) : stepIndexes[route.name]
)
const breadcrumbs = computed(() => {
  const parents = [['首页精选', '/']]
  if (route.name === 'checkout' && !buyNow.value) parents.push(['购物车', '/cart'])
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
    <p v-if="loading && isCart" class="panel" role="status">正在加载购物车…</p>
    <div v-else-if="isCart && requestError" class="panel" role="alert">
      {{ requestError }} <button class="btn outline" @click="loadTrade">重试</button>
    </div>
    <div v-else-if="isCart && !lines.length" class="panel empty basket-empty">
      <h2>购物车里还没有商品</h2>
      <RouterLink class="btn" to="/products">去逛逛 →</RouterLink>
    </div>

    <div v-else class="split">
      <div class="stack">
        <section v-if="!isCart" class="panel stack">
          <div class="between">
            <h3>收货地址</h3>
            <RouterLink :to="addressTarget">新增地址　›</RouterLink>
          </div>
          <hr>
          <p v-if="addressLoading" role="status">正在加载收货地址…</p>
          <div v-else-if="addressError">
            <p role="alert">{{ addressError }}</p>
            <button class="btn outline" @click="loadAddresses">重试</button>
          </div>
          <template v-else>
            <template v-if="address">
              <b>{{ address.name }}　{{ address.phone }}</b>
              <p>{{ address.region }}　{{ address.street }}</p>
            </template>
            <label v-if="store.addresses.length">
              切换地址
              <select :value="route.query.addressId || ''" @change="switchAddress($event.target.value)">
                <option value="">默认地址</option>
                <option v-for="item in store.addresses" :key="item.id" :value="String(item.id)">
                  {{ item.region }} {{ item.street }}
                </option>
              </select>
            </label>
            <p v-else-if="!loading">请添加收货地址。</p>
          </template>
        </section>

        <section class="panel basket-lines">
          <template v-if="isCart">
            <label>
              <input type="checkbox" :checked="allSelected" :disabled="busy" @change="selectLine(null, $event.target.checked)">
              全选
            </label>
            <button v-if="summary?.selectedQuantity && !allSelected" class="text-button" :disabled="busy" @click="selectLine(null, false)">取消全部勾选</button>
            <p v-if="feedback" role="status">{{ feedback }}</p>
          </template>
          <template v-else>
            <h3>核对商品</h3>
            <p v-if="loading" role="status">正在核对商品和金额…</p>
            <div v-else-if="requestError" role="alert">
              {{ requestError }}
              <button v-if="route.query.addressId" class="btn outline" @click="switchAddress('')">使用默认地址</button>
              <button class="btn outline" @click="loadTrade">重试</button>
            </div>
          </template>

          <div v-for="line in lines" :key="line.id ?? line.productId" class="line-item" :class="{ 'editable-line': isCart }">
            <input v-if="isCart" type="checkbox" :checked="line.selected"
              :disabled="busy || (!line.purchasable && !line.selected)"
              :aria-label="'选中' + (line.name || '商品 ' + line.productId)"
              @change="selectLine(line, $event.target.checked)">
            <img v-if="line.imageUrl" :src="line.imageUrl" :alt="line.name || ''">
            <div v-else aria-hidden="true"></div>
            <div class="grow">
              <b>{{ line.name || '商品 ' + line.productId }}</b><br>
              <small v-if="!line.purchasable">{{ tradeReason(line.unavailableReason, '商品暂不可结算。') }}</small>
              <small v-else-if="line.unitPrice">单价 ¥{{ line.unitPrice }}</small>
            </div>
            <input v-if="isCart" :value="line.quantity" type="number" min="1"
              :max="Math.min(99, line.stock || 1)" :disabled="busy || !line.stock || (!line.purchasable && line.unavailableReason !== 'INSUFFICIENT_STOCK')"
              :aria-label="(line.name || '商品 ' + line.productId) + '数量'" @change="changeQuantity(line, $event)">
            <span v-else>× {{ line.quantity }}</span>
            <strong>{{ line.lineSubtotal != null ? '¥' + line.lineSubtotal : '—' }}</strong>
            <button v-if="isCart" class="text-button" :disabled="busy" @click="removeLine(line)">移除</button>
          </div>

          <template v-if="isCart">
            <small>整车已选 {{ summary?.selectedQuantity ?? 0 }} 件，共 {{ summary?.totalQuantity ?? 0 }} 件商品</small>
            <div v-if="lastPage > 1" class="between ruled" aria-label="购物车分页">
              <button class="btn outline" :disabled="page === 1 || busy" @click="turnPage(page - 1)">上一页</button>
              <span>第 {{ page }} / {{ lastPage }} 页</span>
              <button class="btn outline" :disabled="page === lastPage || busy" @click="turnPage(page + 1)">下一页</button>
            </div>
          </template>
          <p v-else-if="preview?.items.length" class="ruled">配送方式　普通快递</p>
        </section>
      </div>

      <aside class="summary stack checkout-receipt">
        <h3>{{ isCart ? '订单摘要' : '结算明细' }}</h3>
        <div class="between">
          <span>商品金额</span>
          <b>{{ isCart ? '¥' + (summary?.selectedSubtotal ?? '0.00') : preview ? '¥' + preview.subtotal : '—' }}</b>
        </div>
        <template v-if="!isCart">
          <div class="between"><span>运费</span><b>{{ preview ? '¥' + preview.freight : '—' }}</b></div>
          <hr>
          <div class="between"><b>合计</b><strong class="price">{{ preview ? '¥' + preview.payable : '—' }}</strong></div>
          <ul v-if="preview?.blockers.length">
            <li v-for="code in preview.blockers" :key="code">{{ tradeReason(code, code) }}</li>
          </ul>
          <button class="btn wide" disabled>提交订单</button>
          <small>{{ preview?.canSubmit ? '预览核对通过。' : '' }} 当前仅支持结算预览，正式下单尚未开放。</small>
        </template>
        <template v-else>
          <button class="btn wide" :disabled="!summary?.selectedQuantity || busy" @click="router.push({ name: 'checkout' })">
            去结算（{{ summary?.selectedQuantity ?? 0 }}）
          </button>
          <small>已选可结算 {{ summary?.purchasableSelectedQuantity ?? 0 }} 件，运费在结算时核对。</small>
        </template>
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
