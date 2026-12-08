<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { categoryRepository } from './categories.js'

const emit = defineEmits(['access-error'])
const items = ref([])
const keyword = ref('')
const page = ref(1)
const size = 10
const total = ref(0)
const last = computed(() => Math.max(1, Math.ceil(total.value / size)))
const offset = computed(() => (page.value - 1) * size)
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const formError = ref('')
const notice = ref('')
const dialog = ref(null)
const operation = ref(null)
const name = ref('')
const heading = computed(() => ({ create: '新建分类', edit: '编辑分类', remove: '删除分类' })[operation.value?.mode])
let request = 0
let timer

function accessError(failure) {
  if (failure.status !== 401 && (failure.status !== 403 || failure.code === 'INVALID_CSRF_TOKEN')) return false
  emit('access-error', failure)
  return true
}

async function refresh() {
  const id = ++request
  clearTimeout(timer)
  loading.value = true
  error.value = ''
  try {
    const result = await categoryRepository.list(page.value, size, keyword.value)
    if (id !== request) return
    total.value = result.total
    if (page.value > last.value) {
      page.value = last.value
      if (total.value) return await refresh()
    }
    items.value = result.items
  } catch (failure) {
    if (id === request && !accessError(failure)) error.value = '无法读取商品分类，请重试。'
  } finally {
    if (id === request) loading.value = false
  }
}

watch(keyword, () => {
  page.value = 1
  clearTimeout(timer)
  request++
  loading.value = true
  timer = setTimeout(refresh, 240)
})
onMounted(refresh)
onBeforeUnmount(() => { clearTimeout(timer); request++ })

function turn(target) {
  page.value = target
  void refresh()
}

async function open(mode, item) {
  operation.value = { mode, item }
  name.value = item?.name || ''
  formError.value = ''
  await nextTick()
  dialog.value.showModal()
}

async function save() {
  if (busy.value) return
  const { mode, item } = operation.value
  busy.value = true
  formError.value = ''
  try {
    if (mode === 'create') await categoryRepository.create(name.value.trim())
    if (mode === 'edit') await categoryRepository.edit(item, name.value.trim())
    if (mode === 'remove') await categoryRepository.remove(item)
    notice.value = { create: '分类已创建。', edit: '分类名称已更新。', remove: '分类已删除。' }[mode]
    dialog.value.close()
    await refresh()
  } catch (failure) {
    if (accessError(failure)) return
    if (['CATEGORY_NOT_FOUND', 'VERSION_CONFLICT'].includes(failure.code)) {
      dialog.value.close()
      await refresh()
      error.value = failure.code === 'CATEGORY_NOT_FOUND' ? '分类已不存在。' : '分类已更新，请核对后重新操作。'
    } else {
      formError.value = {
        CATEGORY_NAME_TAKEN: '该分类名称已存在。',
        CATEGORY_IN_USE: '该分类仍被商品引用，无法删除。',
        INVALID_CSRF_TOKEN: '安全令牌已清除，请重新提交。',
      }[failure.code] || failure.message || '操作失败，请重试。'
    }
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="workspace">
    <div class="page-head">
      <div><h1>商品分类</h1><p>维护分类名称，查看已有商品引用。</p></div>
      <button class="primary add" type="button" @click="open('create')">＋ 新建分类</button>
    </div>
    <section class="catalog" aria-labelledby="category-list">
      <div class="list-head">
        <h2 id="category-list">分类列表</h2>
        <div class="category-search"><label>搜索分类<input v-model="keyword" type="search" maxlength="255" placeholder="输入分类名称"></label></div>
      </div>
      <p v-if="error" class="empty" role="alert">{{ error }} <button type="button" @click="refresh">刷新</button></p>
      <p v-else-if="loading" class="empty" role="status">正在加载分类…</p>
      <table v-else-if="items.length">
        <thead><tr><th scope="col">分类名称</th><th scope="col">引用商品数</th><th scope="col">操作</th></tr></thead>
        <tbody>
          <tr v-for="item in items" :key="item.id">
            <th scope="row">{{ item.name }}</th>
            <td data-label="引用商品数">{{ item.productCount }}</td>
            <td class="actions"><button @click="open('edit', item)">编辑</button><button @click="open('remove', item)">删除</button></td>
          </tr>
        </tbody>
      </table>
      <p v-else class="empty">没有符合条件的分类。</p>
      <footer v-if="!loading && !error" class="list-pagination">
        <span role="status">{{ total ? `显示第 ${offset + 1}–${offset + items.length} 项，共 ${total} 项` : '共 0 项匹配分类' }}</span>
        <div v-if="total" class="page-buttons" role="group" aria-label="分类分页">
          <button type="button" :disabled="page === 1" @click="turn(page - 1)">上一页</button>
          <span>第 {{ page }} / {{ last }} 页</span>
          <button type="button" :disabled="page === last" @click="turn(page + 1)">下一页</button>
        </div>
      </footer>
    </section>
    <div v-if="notice" class="notice" role="status"><span>{{ notice }}</span><button aria-label="关闭提示" @click="notice = ''">×</button></div>
    <dialog ref="dialog" aria-labelledby="category-operation" @cancel="busy && $event.preventDefault()">
      <form v-if="operation" class="editor" @submit.prevent="save">
        <header><h2 id="category-operation">{{ heading }}</h2><button type="button" class="close" aria-label="关闭" :disabled="busy" @click="dialog.close()">×</button></header>
        <p v-if="operation.mode === 'remove'">确定删除「{{ operation.item.name }}」？有商品引用的分类无法删除。</p>
        <label v-else>分类名称<input v-model="name" required maxlength="255"></label>
        <p v-if="formError" class="error" role="alert">{{ formError }}</p>
        <footer><button type="button" :disabled="busy" @click="dialog.close()">取消</button><button type="submit" class="primary" :disabled="busy">{{ operation.mode === 'remove' ? '确认删除' : '保存' }}</button></footer>
      </form>
    </dialog>
  </div>
</template>
