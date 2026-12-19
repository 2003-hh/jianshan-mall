<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import SeckillManager from './SeckillManager.vue'
import SupportSession from './SupportSession.vue'
import SupportDesk from './SupportDesk.vue'
import RefundManager from './RefundManager.vue'
import OrderManager from './OrderManager.vue'
import CategoryManager from './CategoryManager.vue'
import { categoryRepository } from './categories.js'
import { auth } from './adminApi.js'
import { demoImages, productRepository } from './products.js'

const products = ref([])
const keyword = ref('')
const category = ref('')
const status = ref('')
const error = ref('')
const notice = ref('')
const formError = ref('')
const panel = ref(null)
const dialog = ref(null)
const form = ref({})
const pageSize = 10
const page = ref(1)
const total = ref(0)
const stats = ref(null)
const categories = ref([])
const categoryError = ref('')
const categoryLoading = ref(false)
let categoryRequest = 0
function currentView() {
  if (location.hash === '#seckill') return 'seckill'
  if (location.hash === '#support') return 'support'
  if (location.hash === '#refunds' || location.hash.startsWith('#refunds/')) return 'refunds'
  if (location.hash === '#categories') return 'categories'
  if (location.hash === '#orders' || location.hash.startsWith('#orders/')) return 'orders'
  return 'products'
}
const currentPage = ref(currentView())
const sectionNames = { seckill: '秒杀管理', products: '商品管理', categories: '商品分类', orders: '订单管理', support: '客服消息', refunds: '退款审核' }

function navigate() {
  currentPage.value = currentView()
}
onMounted(() => window.addEventListener('hashchange', navigate))
onUnmounted(() => window.removeEventListener('hashchange', navigate))
const listError = ref('')
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))
const firstRow = computed(() => (page.value - 1) * pageSize + 1)
let listRequest = 0
let filterTimer
const title = computed(() => ({ create: '新建商品', edit: '编辑商品', stock: '库存盘点', remove: '删除商品', status: panel.value?.item?.active ? '下架商品' : '上架商品' })[panel.value?.mode])

const user = ref(null)
const booting = ref(true)
const busy = ref(false)
const loading = ref(false)
const conflict = ref(false)
const authError = ref('')
const credentials = ref({ username: '', password: '' })

function accessFailure(failure) {
  if (failure.status !== 401 && (failure.status !== 403 || failure.code === 'INVALID_CSRF_TOKEN')) return false
  user.value = null
  resetList()
  notice.value = ''
  dialog.value?.close()
  authError.value = failure.status === 401 ? '请重新登录管理员账号。' : '当前账号没有商品管理权限。'
  return true
}

function resetList() {
  clearTimeout(filterTimer)
  listRequest++
  page.value = 1
  products.value = []
  total.value = 0
  stats.value = null
  categoryRequest++
  categories.value = []
  listError.value = ''
  loading.value = false
}

async function refresh() {
  clearTimeout(filterTimer)
  const request = ++listRequest
  listError.value = ''
  loading.value = true
  try {
    const result = await productRepository.list({
      page: page.value, size: pageSize, keyword: keyword.value.trim(), categoryId: category.value,
      active: status.value ? status.value === 'active' : null,
    })
    if (request !== listRequest) return
    total.value = result.total
    stats.value = result.stats
    if (page.value > lastPage.value) {
      page.value = lastPage.value
      if (result.total) return await refresh()
    }
    products.value = result.items
  } catch (failure) {
    if (request === listRequest && !accessFailure(failure)) listError.value = '无法读取商品，请重试。'
  } finally {
    if (request === listRequest) loading.value = false
  }
}

async function loadCategories() {
  const request = ++categoryRequest
  categoryLoading.value = true
  categoryError.value = ''
  try {
    const items = await categoryRepository.options()
    if (request !== categoryRequest) return
    categories.value = items
    if (category.value && !items.some(item => item.id === category.value)) category.value = ''
  } catch (failure) {
    if (request === categoryRequest && !accessFailure(failure)) categoryError.value = '无法加载分类选项。'
  } finally {
    if (request === categoryRequest) categoryLoading.value = false
  }
}

async function loadProducts() {
  await Promise.all([refresh(), loadCategories()])
}

watch(currentPage, view => {
  if (view === 'products' && user.value) void loadProducts()
})

watch([keyword, category, status], ([query], [previousQuery]) => {
  if (!user.value) return
  page.value = 1
  clearTimeout(filterTimer)
  listRequest++
  listError.value = ''
  loading.value = true
  if (query !== previousQuery) filterTimer = setTimeout(refresh, 240)
  else void refresh()
})

function turnPage(target) {
  if (loading.value || target < 1 || target > lastPage.value) return
  page.value = target
  void refresh()
}

async function resume(login = false) {
  if (busy.value) return
  busy.value = true
  authError.value = ''
  try {
    const account = login ? await auth.login(credentials.value) : await auth.me()
    if (login) await auth.prepareWrite()
    if (account.roleCode !== 'ADMIN') {
      authError.value = '当前账号没有商品管理权限，请使用管理员账号。'
      return
    }
    user.value = account
    if (currentPage.value === 'products') await loadProducts()
  } catch (failure) {
    if (login && failure.status === 401) authError.value = '用户名或密码不正确。'
    else if (failure.status !== 401) authError.value = failure.message || '暂时无法连接登录服务。'
  } finally {
    credentials.value.password = ''
    booting.value = false
    busy.value = false
  }
}
onMounted(() => resume())

async function logout() {
  if (busy.value) return
  busy.value = true
  try {
    await auth.logout()
    user.value = null
    resetList()
    notice.value = ''
  } catch (failure) {
    if (!accessFailure(failure)) error.value = failure.code === 'INVALID_CSRF_TOKEN' ? '安全令牌已清除，请重新点击退出。' : '退出失败，请重试。'
  } finally { busy.value = false }
}

function setForm(mode, item) {
  panel.value = { mode, item }
  formError.value = ''
  conflict.value = false
  form.value = item ? { ...item, description: item.description ?? '', highlights: item.highlights ?? '' }
    : { code: '', name: '', categoryId: '', imageUrl: '', description: '', highlights: '', price: '', stock: '0' }
}

async function open(mode, item) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    setForm(mode, item ? await productRepository.get(item.id) : null)
    await nextTick()
    dialog.value.showModal()
  } catch (failure) {
    if (!accessFailure(failure)) error.value = failure.message
  } finally { busy.value = false }
}

async function reloadForm() {
  if (busy.value) return
  busy.value = true
  try {
    const { item, mode } = panel.value
    setForm(mode, await productRepository.get(item.id))
  } catch (failure) {
    if (!accessFailure(failure)) formError.value = failure.message
  } finally { busy.value = false }
}

async function save() {
  if (busy.value || conflict.value) return
  const { mode, item } = panel.value
  const data = form.value
  busy.value = true
  formError.value = ''
  try {
    if (mode === 'create') await productRepository.create(data)
    if (mode === 'edit') await productRepository.edit(item, data)
    if (mode === 'stock') await productRepository.setStock(item, data.stock)
    if (mode === 'status') await productRepository.setStatus(item, !item.active)
    if (mode === 'remove') await productRepository.remove(item)
    notice.value = { create: '商品已创建，当前为下架状态。', edit: '商品资料已保存。', stock: '盘点完成，库存已更新。', remove: '商品已删除。', status: item?.active ? '商品已下架。' : '商品已上架。' }[mode]
    dialog.value.close()
    await refresh()
  } catch (failure) {
    if (accessFailure(failure)) return
    if (failure.code === 'PRODUCT_IN_SECKILL') {
      formError.value = '商品正在参与秒杀，请先取消或结束相关活动。'
      return
    }
    if (mode === 'remove' && [404, 409].includes(failure.status)) {
      dialog.value.close()
      await refresh()
      error.value = failure.code === 'PRODUCT_STILL_ACTIVE' ? '商品已上架，请先下架再删除。'
        : failure.status === 404 ? '商品已不存在。' : '商品已被更新，请核对后重新发起删除。'
      return
    }
    if (failure.code === 'CATEGORY_NOT_FOUND') await loadCategories()
    conflict.value = failure.status === 409 && mode !== 'create'
    formError.value = conflict.value
      ? '商品已被更新。重新读取会替换当前表单内容，请核对后再提交。'
      : failure.code === 'INVALID_CSRF_TOKEN' ? '安全令牌已清除，请重新提交。' : failure.message
  } finally { busy.value = false }
}

function clearFilters() {
  keyword.value = ''
  category.value = ''
  status.value = ''
}

function onCategoryError(failure) {
  accessFailure(failure)
}

function money(price) {
  if (price == null) return '—'
  const [yuan, cents = '00'] = String(price).split('.')
  return '¥' + yuan.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + '.' + cents
}
</script>

<template>
  <main v-if="!user" class="login-page">
    <form class="login-panel" @submit.prevent="resume(true)">
      <div class="brand"><span class="mark" aria-hidden="true">山</span><b>见山商城</b></div>
      <h1>商家登录</h1>
      <p v-if="booting" role="status">正在检查登录状态…</p>
      <template v-else>
        <label>用户名<input v-model.trim="credentials.username" autocomplete="username" required maxlength="30"></label>
        <label>密码<input v-model="credentials.password" type="password" autocomplete="current-password" required maxlength="64"></label>
        <p v-if="authError" class="error" role="alert">{{ authError }}</p>
        <button type="submit" class="primary" :disabled="busy">{{ busy ? '正在登录…' : '登录' }}</button>
      </template>
    </form>
  </main>
  <div v-else class="layout">
    <aside class="sidebar">
      <div class="brand"><span class="mark" aria-hidden="true">山</span><div><b>见山商城</b><small>商家管理</small></div></div>
      <nav aria-label="工作台">
        <span class="nav-label">日常经营</span>
        <a href="#products" :aria-current="currentPage === 'products' ? 'page' : undefined"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m12 3 8 4.5v9L12 21l-8-4.5v-9L12 3Zm0 9 8-4.5M12 12 4 7.5M12 12v9M8 5.2l8 4.5"/></svg>商品管理</a>
        <a href="#categories" :aria-current="currentPage === 'categories' ? 'page' : undefined"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="3" width="7" height="7" rx="2"/><rect x="14" y="3" width="7" height="7" rx="2"/><rect x="3" y="14" width="7" height="7" rx="2"/><circle cx="17.5" cy="17.5" r="3.5"/></svg>商品分类</a>
        <a href="#orders" :aria-current="currentPage === 'orders' ? 'page' : undefined"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="5" y="5" width="14" height="17" rx="2"/><rect x="9" y="2" width="6" height="5" rx="1.5"/><path d="M9 12h6m-6 5h4"/></svg>订单管理</a>
        <a href="#refunds" :aria-current="currentPage === 'refunds' ? 'page' : undefined"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 10a9 9 0 1 1 1 7M3 4v6h6M10 8l3 4 3-4m-6 5h6m-6 3h6m-3-4v6"/></svg>退款审核</a>
        <span class="nav-label">客户服务</span>
        <a href="#support" :aria-current="currentPage === 'support' ? 'page' : undefined"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 14v-3a9 9 0 0 1 18 0v5a5 5 0 0 1-5 5h-3"/><rect x="3" y="11" width="4" height="7" rx="2"/><rect x="17" y="11" width="4" height="7" rx="2"/><path d="M9 13q3 3 6 0"/></svg>客服消息</a>
        <span class="nav-label">营销管理</span>
        <a href="#seckill" :aria-current="currentPage === 'seckill' ? 'page' : undefined"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M14 2 4 14h7l-1 8 10-12h-7z"/></svg>秒杀管理</a>
      </nav>
      
    </aside>
    <main>
      <header class="topline"><span>工作台 <b>/</b> {{ sectionNames[currentPage] }}</span><button type="button" :disabled="busy" @click="logout">退出登录</button></header>
      <SupportSession :key="user.userId" v-slot="{ connection, revision }">
        <SupportDesk v-if="currentPage === 'support'" :user-id="user.userId" :connection="connection"
          :revision="revision" @access-error="onCategoryError" />
      </SupportSession>
      <RefundManager v-if="currentPage === 'refunds'" @access-error="onCategoryError" />
      <OrderManager v-else-if="currentPage === 'orders'" @access-error="onCategoryError" />
      <SeckillManager v-else-if="currentPage === 'seckill'" @access-error="onCategoryError" />
      <CategoryManager v-else-if="currentPage === 'categories'" @access-error="onCategoryError" />
      <div v-else-if="currentPage === 'products'" class="workspace">
        <div class="page-head">
          <div><h1>商品管理</h1><p>维护商品资料、在售状态和实物库存。</p></div>
          <button class="primary add" type="button" @click="open('create')"><span aria-hidden="true">＋</span> 新建商品</button>
        </div>
        <dl class="summary">
          <div><dt>全部商品</dt><dd>{{ stats?.total ?? '—' }}</dd></div>
          <div><dt>已上架</dt><dd>{{ stats?.active ?? '—' }}</dd></div>
          <div><dt>已下架</dt><dd>{{ stats?.inactive ?? '—' }}</dd></div>
          <div><dt>在售商品缺货</dt><dd>{{ stats?.soldOut ?? '—' }}</dd></div>
        </dl>
        <p v-if="error" role="alert" class="error">{{ error }} <button @click="refresh">重试</button></p>
        <section class="catalog" aria-labelledby="list-title">
          <div class="list-head">
            <h2 id="list-title">商品列表</h2>
            <div class="filters">
              <label><span>搜索商品</span><input v-model="keyword" type="search" placeholder="输入名称或编码"></label>
              <label><span>分类</span><select v-model="category" aria-label="分类" :disabled="categoryLoading"><option value="">全部分类</option><option v-for="item in categories" :key="item.id" :value="item.id">{{ item.name }}</option></select></label>
              <label><span>状态</span><select v-model="status" aria-label="状态"><option value="">全部状态</option><option value="active">已上架</option><option value="inactive">已下架</option></select></label>
              <button class="reset" type="button" :disabled="!keyword && !category && !status" @click="clearFilters">清除筛选</button>
            </div>
          </div>
          <p v-if="categoryError" class="empty" role="alert">{{ categoryError }} <button @click="loadCategories">重试分类</button></p>
          <p v-if="loading" class="empty" role="status">正在加载商品…</p>
          <p v-else-if="listError" class="empty" role="alert">{{ listError }} <button @click="refresh">重试</button></p>
          <table v-else-if="products.length">
            <thead><tr><th scope="col">商品 / 编码</th><th scope="col">分类</th><th scope="col">售价</th><th scope="col">库存</th><th scope="col">状态</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="item in products" :key="item.id">
                <th scope="row"><span class="product"><img :src="item.imageUrl" alt="" referrerpolicy="no-referrer" @error="$event.target.style.visibility = 'hidden'" @load="$event.target.style.visibility = ''"><span><b>{{ item.name }}</b><small>{{ item.code }}</small></span></span></th>
                <td data-label="分类">{{ item.category }}</td>
                <td data-label="售价" class="price">{{ money(item.price) }}</td>
                <td data-label="库存" class="stock" :class="{ zero: !item.stock }">{{ item.stock }}<small v-if="!item.stock"> · 缺货</small></td>
                <td data-label="状态"><span class="badge" :class="{ active: item.active }">{{ item.active ? '已上架' : '已下架' }}</span></td>
                <td class="actions"><button @click="open('edit', item)">编辑</button><button @click="open('stock', item)">盘点</button><button @click="open('status', item)">{{ item.active ? '下架' : '上架' }}</button><button :disabled="item.active" :title="item.active ? '请先下架商品' : undefined" @click="open('remove', item)">删除</button></td>
              </tr>
            </tbody>
          </table>
          <div v-else class="empty">没有符合条件的商品。</div>
          <footer v-if="!loading && !listError" class="list-pagination">
            <span role="status">{{ total ? `显示第 ${firstRow}–${firstRow + products.length - 1} 件，共 ${total} 件` : '共 0 件匹配商品' }}</span>
            <div v-if="total" class="page-buttons" role="group" aria-label="商品分页">
              <button type="button" :disabled="page === 1" @click="turnPage(page - 1)">上一页</button>
              <span>第 {{ page }} / {{ lastPage }} 页</span>
              <button type="button" :disabled="page === lastPage" @click="turnPage(page + 1)">下一页</button>
            </div>
          </footer>
        </section>
      </div>
    </main>
    <Transition><div v-if="notice" class="notice" role="status"><span>{{ notice }}</span><button aria-label="关闭提示" @click="notice = ''">×</button></div></Transition>
    <dialog v-if="currentPage === 'products'" ref="dialog" aria-labelledby="dialog-title" @cancel="busy && $event.preventDefault()" @click.self="!busy && $event.target.close()">
      <form v-if="panel" class="editor" @submit.prevent="save">
        <header><div><h2 id="dialog-title">{{ title }}</h2><p v-if="panel.item">{{ panel.item.name }} · {{ panel.item.code }}</p><p v-else>保存后为下架状态，可在列表中上架。</p></div><button type="button" class="close" aria-label="关闭" :disabled="busy" @click="dialog.close()">×</button></header>
        <div v-if="panel.mode === 'create' || panel.mode === 'edit'" class="fields">
          <label>商品编码<input v-model="form.code" required maxlength="255" :readonly="panel.mode === 'edit'"></label>
          <label>商品名称<input v-model="form.name" required maxlength="255"></label>
          <label>分类<select v-model="form.categoryId" aria-label="商品分类" required :disabled="categoryLoading || !!categoryError"><option value="" disabled>请选择分类</option><option v-for="item in categories" :key="item.id" :value="item.id">{{ item.name }}</option></select></label>
          <p v-if="categoryError" class="wide error" role="alert">{{ categoryError }} <button type="button" @click="loadCategories">重试分类</button></p>
          <label>售价（元）<input v-model="form.price" required inputmode="decimal" maxlength="39"></label>
          <label v-if="panel.mode === 'create'">初始库存<input v-model="form.stock" type="number" required min="0" max="2147483647" step="1"></label>
          <label>示例图片<select aria-label="示例图片" :value="demoImages.some(item => item.path === form.imageUrl) ? form.imageUrl : ''" @change="form.imageUrl = $event.target.value"><option value="">选择示例图片</option><option v-for="image in demoImages" :key="image.path" :value="image.path">{{ image.name }}</option></select></label>
          <label class="wide">主图地址<input v-model="form.imageUrl" required maxlength="255" placeholder="https://… 或 /products/…"></label>
          <label class="wide">商品介绍<textarea v-model="form.description" rows="3" maxlength="1000"></textarea></label>
          <label class="wide">商品卖点<textarea v-model="form.highlights" rows="2" maxlength="255"></textarea></label>
        </div>
        <div v-else-if="panel.mode === 'stock'" class="fields">
          <label class="wide">盘点后的库存<input v-model="form.stock" type="number" required min="0" max="2147483647" step="1"><small>当前库存 {{ panel.item.stock }} 件。提交值将替换当前库存。</small></label>
        </div>
        <p v-else-if="panel.mode === 'remove'">确定删除「{{ panel.item.name }}」（{{ panel.item.code }}）？删除后将从商品列表移除。</p>
        <p v-else>{{ panel.item.active ? '下架后商品将从公开目录隐藏。' : panel.item.stock ? '确认将这件商品标记为已上架？' : '当前库存为 0，上架后为缺货状态。' }}</p>
        <p v-if="formError" class="error" role="alert">{{ formError }}</p>
        <footer><button v-if="conflict" type="button" :disabled="busy" @click="reloadForm">重新读取</button><button type="button" :disabled="busy" @click="dialog.close()">取消</button><button class="primary" type="submit" :disabled="busy || conflict || (['create', 'edit'].includes(panel.mode) && (categoryLoading || !!categoryError))">{{ panel.mode === 'remove' ? '确认删除' : panel.mode === 'status' ? '确认' + title.slice(0, 2) : '保存' }}</button></footer>
      </form>
    </dialog>
  </div>
</template>

