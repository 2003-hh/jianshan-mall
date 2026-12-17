<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AccountSidebar from '../AccountSidebar.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import { useStore } from '../store'
import { returnTarget } from '../navigation'
import { orderStatuses } from '../orderApi.js'
import { mallError } from '../mallApi'

const route = useRoute()
const router = useRouter()
const store = useStore()

const auth = computed(() => ['login', 'register'].includes(route.name))
const register = computed(() => route.name === 'register')
const credentials = reactive({ name: '', password: '', confirmation: '' })
const form = reactive({})
const error = reactive({ text: '' })
const busy = ref(false)
const loading = ref(false)
const loadError = ref('')
const addressMissing = ref(false)
const createdAccount = ref(false)
let loadVersion = 0
onBeforeUnmount(() => { loadVersion++ })

const resume = computed(() => returnTarget(router, route.query.next) || '/account')
const loginPrompt = computed(() => {
  const destination = router.resolve(resume.value).name
  if (destination === 'orders') return '登录后查看我的订单。'
  if (destination === 'product') return '登录后继续购买这件商品。'
  return '登录后继续购物或查看你的订单。'
})
const titles = { account: '个人中心', addresses: '收货地址', address: '编辑收货地址' }
const title = computed(() =>
  route.name === 'address' && !route.params.id ? '新增收货地址' : titles[route.name]
)
const accountParents = computed(() => {
  if (route.name === 'account') return [['首页精选', '/']]
  const parents = [['我的账户', '/account']]
  if (route.name === 'address') parents.push(['收货地址', '/addresses'])
  return parents
})

watch(
  () => route.fullPath,
  () => {
    error.text = ''
    createdAccount.value = false
    Object.assign(form, { name: '', phone: '', region: '', street: '', primary: false })
    credentials.password = ''
    credentials.confirmation = ''
    void loadAddressPage()
  },
  { immediate: true }
)

async function loadAddressPage() {
  const version = ++loadVersion
  const id = route.params.id
  const list = route.name === 'addresses'
  const detail = route.name === 'address' && id
  loading.value = Boolean(list || detail)
  loadError.value = ''
  addressMissing.value = false
  if (!loading.value) return
  try {
    if (list) await store.loadAddresses()
    else {
      const address = await store.privateRequest('/addresses/' + encodeURIComponent(id))
      if (version === loadVersion) Object.assign(form, address)
    }
  } catch (failure) {
    if (version !== loadVersion || failure.name === 'AbortError') return
    if (detail && failure.status === 404) addressMissing.value = true
    else loadError.value = mallError(failure, '收货地址暂时无法加载，请重试。')
  } finally {
    if (version === loadVersion) loading.value = false
  }
}

async function signIn() {
  if (busy.value || store.user) return
  const username = credentials.name.trim()
  if (!username) {
    error.text = '请输入用户名'
    return
  }
  if (new TextEncoder().encode(credentials.password).length > 72) {
    error.text = '密码不能超过 72 个 UTF-8 字节。'
    return
  }
  if (register.value && !createdAccount.value && credentials.password !== credentials.confirmation) {
    error.text = '两次输入的密码不一致'
    return
  }
  error.text = ''
  const source = route.fullPath
  const destination = router.resolve(resume.value)
  if (destination.name !== 'product' || destination.params.id !== store.pendingPurchase?.productId) {
    store.pendingPurchase = null
  }
  busy.value = true
  try {
    await store.signIn({ username, password: credentials.password }, register.value && !createdAccount.value)
    if (route.fullPath === source) await router.replace(destination.fullPath)
  } catch (failure) {
    if (failure.accountCreated) {
      createdAccount.value = true
      error.text = '账号已创建，请继续登录。'
    } else if (failure.code === 'INVALID_CREDENTIALS') {
      error.text = '用户名或密码错误，或账号已停用。'
    } else {
      error.text = mallError(failure, '暂时无法完成登录，请重试。')
    }
  } finally {
    busy.value = false
  }
}

async function retrySession() {
  if (busy.value) return
  busy.value = true
  try {
    if (await store.checkSession(true)) await router.replace(resume.value)
    else error.text = '当前没有有效会话，请登录。'
  } catch (failure) {
    error.text = mallError(failure, '暂时无法检查会话，请重试。')
  } finally {
    busy.value = false
  }
}

function cancelSignIn() {
  store.pendingPurchase = null
  router.replace(returnTarget(router, route.query.back, true) || '/')
}

async function signOut() {
  if (busy.value) return
  busy.value = true
  error.text = ''
  try {
    await store.signOut()
    await router.replace('/')
  } catch (failure) {
    error.text = mallError(failure, '暂时无法退出登录，请重试。')
  } finally {
    busy.value = false
  }
}

const saleReturn = computed(() => {
  const next = returnTarget(router, route.query.next, true)
  return next && router.resolve(next).name === 'seckill' ? next : null
})
const addressList = computed(() => saleReturn.value ? { path:'/addresses', query:{ next:saleReturn.value } } : '/addresses')
const checkoutReturn = computed(() => {
  const target = returnTarget(router, route.query.next)
  if (!target) return null
  const location = router.resolve(target)
  return location.name === 'checkout' ? location : null
})

async function save() {
  if (busy.value || loading.value || loadError.value || addressMissing.value) return
  const body = { name: form.name.trim(), phone: form.phone.trim(), region: form.region.trim(), street: form.street.trim() }
  if (Object.values(body).some(value => !value)) {
    error.text = '请填写完整的收件信息'
    return
  }
  const source = route.fullPath
  const id = route.params.id
  const checkout = checkoutReturn.value
  busy.value = true
  error.text = ''
  try {
    const address = await store.privateRequest(id ? '/addresses/' + encodeURIComponent(id) : '/addresses', {
      method: id ? 'PUT' : 'POST',
      body: id ? body : { ...body, primary: form.primary },
    })
    if (route.fullPath === source) {
      await router.replace(checkout ? { name: 'checkout', query: { ...checkout.query, addressId: address.id } } : saleReturn.value && address.primary ? saleReturn.value : addressList.value)
    }
  } catch (failure) {
    if (route.fullPath !== source || failure.name === 'AbortError') return
    if (failure.status === 404) addressMissing.value = true
    else error.text = mallError(failure, id ? '暂时无法确认地址是否保存，请重试。' : '暂时无法确认是否新增成功，请先到地址列表核对。')
  } finally {
    busy.value = false
  }
}

async function updateAddress(id, remove) {
  if (busy.value || loading.value) return
  busy.value = true
  error.text = ''
  try {
    await store.privateRequest(`/addresses/${id}${remove ? '' : '/default'}`, { method: remove ? 'DELETE' : 'PUT' })
    await loadAddressPage()
    if (!remove && saleReturn.value && store.addresses.some(a => a.primary)) await router.replace(saleReturn.value)
  } catch (failure) {
    if (failure.name === 'AbortError') return
    if (failure.status === 404) await loadAddressPage()
    error.text = mallError(failure, '暂时无法确认修改结果，请刷新列表核对。')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <!-- 登录 / 注册 -->
  <div v-if="auth" class="auth">
    <figure>
      <img
        :src="register ? '/products/automatic-espresso-machine.png' : '/products/noise-cancelling-earbuds.png'"
        alt="本期精选商品"
      >
      <figcaption>
        <b>{{ register ? '咖啡工坊全自动咖啡机' : '降噪蓝牙耳机' }}</b><br>
        <small>本期精选</small>
      </figcaption>
    </figure>

    <form class="stack" @submit.prevent="signIn">
      <h1>{{ register ? '创建账户' : '登录见山商城' }}</h1>
      <p>{{ loginPrompt }}</p>
      <p v-if="route.query.retry === '1'" role="status">暂时无法检查会话。<button type="button" class="text-button" :disabled="busy" @click="retrySession">重试</button></p>

      <label>
        用户名
        <input
          v-model="credentials.name"
          required
          maxlength="30"
          :readonly="createdAccount"
          autocomplete="username"
          placeholder="输入用户名"
        >
      </label>
      <label>
        密码
        <input
          v-model="credentials.password"
          type="password"
          :autocomplete="register ? 'new-password' : 'current-password'"
          required
          maxlength="64"
          placeholder="输入密码"
        >
      </label>
      <label v-if="register && !createdAccount">
        确认密码
        <input
          v-model="credentials.confirmation"
          type="password"
          autocomplete="new-password"
          required
          maxlength="64"
          placeholder="再次输入密码"
        >
      </label>

      <p v-if="error.text" role="alert">{{ error.text }}</p>
      <button class="btn wide" :disabled="busy">{{ register && !createdAccount ? '注册并登录' : '登录' }}</button>
      <p>
        {{ register ? '已有账户？' : '还没有账户？' }}
        <RouterLink :to="{ name: register ? 'login' : 'register', query: route.query }">
          {{ register ? '去登录' : '创建账户' }} →
        </RouterLink>
      </p>
      <button class="text-button" type="button" :disabled="busy" @click="cancelSignIn">取消并返回商城</button>
    </form>
  </div>

  <!-- 个人中心 / 地址管理 -->
  <template v-else>
    <Breadcrumbs :parents="accountParents" :current="title" />
    <h1 class="page-title">{{ title }}</h1>

    <div class="account-layout">
      <AccountSidebar />

      <!-- 个人中心 -->
      <div v-if="route.name === 'account'" class="stack">
        <section class="panel tinted between">
          <div>
            <h2>{{ store.user?.nickname || store.user?.username }}</h2>
            <p>我的购物账户</p>
          </div>
          <button class="btn outline" :disabled="busy" @click="signOut">退出登录</button>
        </section>
        <p v-if="error.text" role="alert">{{ error.text }}</p>

        <section class="panel stack">
          <div class="between">
            <h3>我的订单</h3>
            <RouterLink to="/orders">全部订单　→</RouterLink>
          </div>
          <hr>
          <div class="spec-row">
            <RouterLink
              v-for="state in ['PENDING_PAYMENT', 'PAID_PENDING_SHIPMENT', 'SHIPPED', 'COMPLETED']"
              :key="state"
              :to="{ name: 'orders', query: { status: state } }"
            >
              {{ orderStatuses[state] }}
            </RouterLink>
          </div>
        </section>

      </div>

      <!-- 地址列表 -->
      <p v-else-if="loading" class="panel" role="status">正在加载收货地址…</p>
      <section v-else-if="loadError" class="panel stack">
        <p role="alert">{{ loadError }}</p>
        <button class="btn outline" @click="loadAddressPage">重试</button>
      </section>
      <div v-else-if="route.name === 'addresses'" class="stack">
        <div class="between">
          <h3>常用地址</h3>
          <RouterLink class="btn" :to="{path:'/addresses/edit',query:saleReturn ? {next:saleReturn} : {}}">＋ 新增收货地址</RouterLink>
        </div>
        <p v-if="error.text" role="alert">{{ error.text }}</p>
        <RouterLink v-if="saleReturn" :to="saleReturn">← 返回秒杀活动</RouterLink>
        <div v-if="!store.addresses.length" class="panel">还没有收货地址。</div>
        <section v-for="item in store.addresses" :key="item.id" class="panel address-card between">
          <div>
            <h3>{{ item.name }}　<small>{{ item.phone }}</small></h3>
            <p>{{ item.region }}　{{ item.street }}</p>
            <span v-if="item.primary" class="badge">默认地址</span>
          </div>
          <div class="actions">
            <RouterLink class="btn outline" :to="'/addresses/edit/' + item.id">编辑</RouterLink>
            <button
              v-if="!item.primary"
              class="btn outline"
              :disabled="busy"
              @click="updateAddress(item.id, false)"
            >
              设为默认
            </button>
            <button
              class="text-button"
              :disabled="busy"
              @click="updateAddress(item.id, true)"
            >
              删除
            </button>
          </div>
        </section>
      </div>

      <!-- 新增 / 编辑地址 -->
      <section v-else-if="addressMissing" class="panel empty">
        <h2>未找到地址或地址不可查看</h2>
        <RouterLink class="btn outline" to="/addresses">返回收货地址</RouterLink>
      </section>
      <form v-else class="panel stack" @submit.prevent="save">
        <h3>收件信息</h3>
        <hr>
        <div class="fields">
          <label>
            收件人
            <input v-model="form.name" required maxlength="64">
          </label>
          <label>
            联系电话
            <input v-model="form.phone" type="tel" required maxlength="32">
          </label>
        </div>
        <label>
          所在地区
          <input v-model="form.region" required maxlength="128" placeholder="省 / 市 / 区">
        </label>
        <label>
          详细地址
          <input v-model="form.street" required maxlength="255">
        </label>
        <label v-if="!route.params.id" class="inline">
          <input v-model="form.primary" type="checkbox"> 设为默认收货地址
        </label>
        <p v-if="error.text" role="alert">{{ error.text }}</p>
        <div class="actions">
          <button class="btn" :disabled="busy">保存地址</button>
          <RouterLink
            :to="checkoutReturn?.fullPath || addressList"
            class="btn outline"
          >
            取消
          </RouterLink>
        </div>
      </form>
    </div>
  </template>
</template>
