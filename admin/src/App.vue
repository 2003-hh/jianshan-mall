<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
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
const categories = computed(() => [...new Set(products.value.map(item => item.category))].sort((a, b) => a.localeCompare(b, 'zh-CN')))
const activeCount = computed(() => products.value.filter(item => item.active).length)
const soldOut = computed(() => products.value.filter(item => item.active && !item.stock).length)
const rows = computed(() => products.value.filter(item => {
  const query = keyword.value.trim().toLowerCase()
  return (!query || [item.name, item.code].some(value => value.toLowerCase().includes(query)))
    && (!category.value || item.category === category.value)
    && (!status.value || (status.value === 'active') === item.active)
}))
const title = computed(() => ({ create: '新建商品', edit: '编辑商品', stock: '库存盘点', status: panel.value?.item?.active ? '下架商品' : '上架商品' })[panel.value?.mode])

function refresh() {
  error.value = ''
  try { products.value = productRepository.list() }
  catch { error.value = '无法读取本地演示数据，请检查浏览器存储权限。' }
}
onMounted(() => { refresh(); window.addEventListener('storage', refresh) })
onUnmounted(() => window.removeEventListener('storage', refresh))

async function open(mode, item) {
  panel.value = { mode, item }
  formError.value = ''
  form.value = item ? { ...item } : { code: '', name: '', category: '', imageUrl: '', description: '', price: '', stock: '0' }
  await nextTick()
  dialog.value.showModal()
}

function save() {
  const { mode, item } = panel.value
  const data = form.value
  try {
    if (mode === 'create') productRepository.create(data)
    if (mode === 'edit') productRepository.edit(item, data)
    if (mode === 'stock') productRepository.setStock(item, data.stock)
    if (mode === 'status') productRepository.setStatus(item, !item.active)
    refresh()
    notice.value = { create: '商品已创建，当前为下架状态。', edit: '商品资料已保存。', stock: '盘点完成，库存已更新。', status: item?.active ? '商品已下架。' : '商品已上架。' }[mode]
    dialog.value.close()
  } catch (failure) {
    formError.value = failure.message
  }
}

function clearFilters() {
  keyword.value = ''
  category.value = ''
  status.value = ''
}

function money(price) {
  const [yuan, cents] = price.split('.')
  return '¥' + yuan.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + '.' + cents
}
</script>

<template>
  <div class="layout">
    <aside class="sidebar">
      <div class="brand"><span class="mark" aria-hidden="true">山</span><div><b>见山商城</b><small>商家管理</small></div></div>
      <nav aria-label="工作台">
        <span class="nav-label">日常经营</span>
        <a href="./" aria-current="page"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m12 3 8 4.5v9L12 21l-8-4.5v-9L12 3Zm0 9 8-4.5M12 12 4 7.5M12 12v9M8 5.2l8 4.5"/></svg>商品管理</a>
      </nav>
      <div class="demo"><span></span>本地演示环境</div>
    </aside>
    <main>
      <header class="topline"><span>工作台 <b>/</b> 商品管理</span><span class="mode">演示模式</span></header>
      <div class="workspace">
        <div class="page-head">
          <div><h1>商品管理</h1><p>维护商品资料、在售状态和实物库存。</p></div>
          <button class="primary add" type="button" @click="open('create')"><span aria-hidden="true">＋</span> 新建商品</button>
        </div>
        <dl class="summary">
          <div><dt>全部商品</dt><dd>{{ products.length }}</dd></div>
          <div><dt>已上架</dt><dd>{{ activeCount }}</dd></div>
          <div><dt>已下架</dt><dd>{{ products.length - activeCount }}</dd></div>
          <div><dt>在售商品缺货</dt><dd>{{ soldOut }}</dd></div>
        </dl>
        <p v-if="error" role="alert" class="error">{{ error }} <button @click="refresh">重试</button></p>
        <section class="catalog" aria-labelledby="list-title">
          <div class="list-head">
            <h2 id="list-title">商品列表</h2>
            <div class="filters">
              <label><span>搜索商品</span><input v-model="keyword" type="search" placeholder="输入名称或编码"></label>
              <label><span>分类</span><select v-model="category" aria-label="分类"><option value="">全部分类</option><option v-for="name in categories" :key="name">{{ name }}</option></select></label>
              <label><span>状态</span><select v-model="status" aria-label="状态"><option value="">全部状态</option><option value="active">已上架</option><option value="inactive">已下架</option></select></label>
              <button class="reset" type="button" :disabled="!keyword && !category && !status" @click="clearFilters">清除筛选</button>
            </div>
          </div>
          <table v-if="rows.length">
            <thead><tr><th scope="col">商品 / 编码</th><th scope="col">分类</th><th scope="col">售价</th><th scope="col">库存</th><th scope="col">状态</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="item in rows" :key="item.id">
                <th scope="row"><span class="product"><img :src="item.imageUrl" alt="" referrerpolicy="no-referrer" @error="$event.target.style.visibility = 'hidden'" @load="$event.target.style.visibility = ''"><span><b>{{ item.name }}</b><small>{{ item.code }}</small></span></span></th>
                <td data-label="分类">{{ item.category }}</td>
                <td data-label="售价" class="price">{{ money(item.price) }}</td>
                <td data-label="库存" class="stock" :class="{ zero: !item.stock }">{{ item.stock }}<small v-if="!item.stock"> · 缺货</small></td>
                <td data-label="状态"><span class="badge" :class="{ active: item.active }">{{ item.active ? '已上架' : '已下架' }}</span></td>
                <td class="actions"><button @click="open('edit', item)">编辑</button><button @click="open('stock', item)">盘点</button><button @click="open('status', item)">{{ item.active ? '下架' : '上架' }}</button></td>
              </tr>
            </tbody>
          </table>
          <div v-else class="empty">没有符合条件的商品。</div>
          <footer>显示 {{ rows.length }} 件商品 <span>·</span> 演示变更仅保存于此浏览器</footer>
        </section>
      </div>
    </main>
    <Transition><div v-if="notice" class="notice" role="status"><span>{{ notice }}</span><button aria-label="关闭提示" @click="notice = ''">×</button></div></Transition>
    <dialog ref="dialog" aria-labelledby="dialog-title" @click.self="$event.target.close()">
      <form v-if="panel" class="editor" @submit.prevent="save">
        <header><div><h2 id="dialog-title">{{ title }}</h2><p v-if="panel.item">{{ panel.item.name }} · {{ panel.item.code }}</p><p v-else>保存后为下架状态，可在列表中上架。</p></div><button type="button" class="close" aria-label="关闭" @click="dialog.close()">×</button></header>
        <div v-if="panel.mode === 'create' || panel.mode === 'edit'" class="fields">
          <label>商品编码<input v-model="form.code" required maxlength="255" :readonly="panel.mode === 'edit'"></label>
          <label>商品名称<input v-model="form.name" required maxlength="255"></label>
          <label>分类<input v-model="form.category" required maxlength="255" list="categories"><datalist id="categories"><option v-for="name in categories" :key="name" :value="name"></option></datalist></label>
          <label>售价（元）<input v-model="form.price" required inputmode="decimal" maxlength="39"></label>
          <label v-if="panel.mode === 'create'">初始库存<input v-model="form.stock" type="number" required min="0" max="2147483647" step="1"></label>
          <label>示例图片<select aria-label="示例图片" :value="demoImages.some(item => item.path === form.imageUrl) ? form.imageUrl : ''" @change="form.imageUrl = $event.target.value"><option value="">选择示例图片</option><option v-for="image in demoImages" :key="image.path" :value="image.path">{{ image.name }}</option></select></label>
          <label class="wide">主图地址<input v-model="form.imageUrl" required maxlength="2048" placeholder="https://… 或 /products/…"></label>
          <label class="wide">商品介绍<textarea v-model="form.description" rows="3" maxlength="5000"></textarea></label>
        </div>
        <div v-else-if="panel.mode === 'stock'" class="fields">
          <label class="wide">盘点后的库存<input v-model="form.stock" type="number" required min="0" max="2147483647" step="1"><small>当前库存 {{ panel.item.stock }} 件。提交值将替换当前库存。</small></label>
        </div>
        <p v-else>{{ panel.item.active ? '下架后商品将从公开目录隐藏。' : panel.item.stock ? '确认将这件商品标记为已上架？' : '当前库存为 0，上架后为缺货状态。' }}</p>
        <p v-if="formError" class="error" role="alert">{{ formError }}</p>
        <footer><button type="button" @click="dialog.close()">取消</button><button class="primary" type="submit">{{ panel.mode === 'status' ? '确认' + title.slice(0, 2) : '保存' }}</button></footer>
      </form>
    </dialog>
  </div>
</template>

