<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { activityRequest } from './adminApi.js'
import SeckillDraft from './SeckillDraft.vue'

const emit = defineEmits(['access-error'])
const labels = { DRAFT:'草稿', PUBLISHING:'发布中', SCHEDULED:'待开始', ONGOING:'进行中', ENDED:'已结束', CANCELLED:'已取消' }
const actions = {
  publish: ['发布活动', '发布后将按商品清单划拨库存，不能再修改活动配置。'],
  cancel: ['取消活动', '取消后将归还全部活动库存。'],
  end: ['提前结束', '结束后将停止活动，未占用库存将归还普通库存。'],
  delete: ['删除草稿', '删除后无法恢复。草稿未占用库存。'],
}
const messages = {
  ACTIVITY_CONFLICT:'商品与其他已发布或发布中的活动时间重叠，请调整时间或商品。',
  STATE_CONFLICT:'活动状态已变化，请刷新后查看。', PRODUCT_UNAVAILABLE:'存在不可用商品，请检查上架状态与价格。',
  ACTIVITY_NOT_FOUND:'活动不存在，请返回列表刷新。', INVALID_CSRF_TOKEN:'安全令牌已过期，请重试。',
  SESSION_CHECK_UNAVAILABLE:'暂时无法验证会话，请稍后重试。',
}
const keyword = ref('')
const status = ref('')
const page = ref(1)
const result = ref({items:[],total:0})
const last = computed(() => Math.max(1, Math.ceil(result.value.total / 10)))
const detail = ref(null)
const draft = ref(null)
const dialog = ref(null)
const command = ref('')
const busy = ref(false)
const error = ref('')
const title = computed(() => draft.value ? (draft.value.id ? '编辑草稿' : '新建秒杀活动') : detail.value ? '活动详情' : '秒杀管理')
const dateText = time => new Date(time).toLocaleString('zh-CN',{hour12:false})
const sum = (row, key) => row.items.reduce((count,item) => count + Number(item[key] || 0),0)
function progress(row) {
  if (row.status === 'DRAFT') return row.failureReason ? '划拨失败 · ' + row.failureReason : '未划拨'
  if (row.status === 'PUBLISHING') return '正在核对整批划拨结果'
  if (['ENDED','CANCELLED'].includes(row.status)) return '待归还 ' + sum(row,'pendingReturnStock') + ' · 已归还 ' + sum(row,'returnedStock')
  return '活动可售 ' + sum(row,'availableStock') + ' 件'
}

let active = true
let timer
let retries = 0
let generation = 0
function stopRefresh() {
  clearTimeout(timer)
  generation++
}
onBeforeUnmount(() => { active = false; stopRefresh() })
onMounted(() => list())
function report(e) {
  if ([401,403].includes(e.status) && e.code !== 'INVALID_CSRF_TOKEN') emit('access-error', e)
  else error.value = messages[e.code] || (e.status ? e.message : '请求中断，请刷新确认结果后再操作。')
}
async function run(task) {
  if (busy.value) return
  stopRefresh()
  busy.value = true
  error.value = ''
  try { await task() }
  catch (e) { if (active) report(e) }
  finally { busy.value = false }
}
async function readPage(target) {
  const params = new URLSearchParams({page: target, size:10})
  if (keyword.value.trim()) params.set('keyword',keyword.value.trim())
  if (status.value) params.set('status',status.value)
  const data = await activityRequest('?' + params)
  const max = Math.max(1, Math.ceil(data.total / 10))
  if (target > max) return readPage(max)
  result.value = data
  page.value = target
}
function list(target = page.value) {
  if (busy.value) return
  draft.value = detail.value = null
  return run(() => readPage(target))
}
function show(row, reset = true) {
  detail.value = row
  draft.value = null
  if (reset) retries = 0
  if (!active || retries >= 10 || !(row.status === 'PUBLISHING' || sum(row,'pendingReturnStock'))) return
  const version = generation
  timer = setTimeout(async () => {
    retries++
    try {
      const updated = await activityRequest('/' + row.id)
      if (version === generation) show(updated, false)
    } catch (e) { if (version === generation) report(e) }
  }, 3000)
}
function open(id) {
  return run(async () => show(await activityRequest('/' + id)))
}
function edit(copy = false) {
  stopRefresh()
  error.value = ''
  const row = detail.value
  if (!copy) {
    draft.value = row || {}
    return
  }
  const { name, description, startTime, endTime, paymentTimeoutMinutes, items } = row
  draft.value = {
    name: (name + ' 副本').slice(0,100), description, startTime, endTime, paymentTimeoutMinutes,
    items: items.map(({ productId, productName, seckillPrice, totalStock }) => ({ productId, productName, seckillPrice, totalStock })),
  }
}
function save(body) {
  const id = draft.value.id
  return run(async () => show(await activityRequest(id ? '/' + id : '', id ? 'PUT' : 'POST', body)))
}
function confirmAction(key) {
  command.value = key
  nextTick(() => dialog.value?.showModal())
}
function execute() {
  const path = '/' + detail.value.id
  dialog.value.close()
  return run(async () => {
    try {
      if (command.value === 'delete') {
        await activityRequest(path, 'DELETE')
        detail.value = null
        await readPage(page.value)
      } else show(await activityRequest(path + '/' + command.value, 'POST'))
    } catch (e) {
      if (e.code === 'STATE_CONFLICT') show(await activityRequest(path))
      throw e
    }
  })
}
</script>

<template>
  <div class="workspace events">
    <div class="page-head">
      <div><h1>{{ title }}</h1><p>营销管理 · 每人每场每种商品限购 1 件</p></div>
      <button v-if="!detail && !draft" class="primary" :disabled="busy" @click="edit()">＋ 新建活动</button>
      <button v-else :disabled="busy" @click="list()">返回活动列表</button>
    </div>
    <SeckillDraft v-if="draft" :source="draft" :busy="busy" :error="error" @save="save"
      @cancel="detail ? open(detail.id) : list()" @access-error="emit('access-error',$event)" />
    <template v-else>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <section v-if="!detail" class="catalog">
        <form class="list-head bar" @submit.prevent="list(1)">
          <label>活动名称<input v-model="keyword" placeholder="搜索活动名称"></label>
          <label>状态<select v-model="status" :disabled="busy" @change="list(1)"><option value="">全部状态</option><option v-for="(name,key) in labels" :key="key" :value="key">{{ name }}</option></select></label>
          <button class="primary" :disabled="busy">{{ busy ? '读取中…' : '查询' }}</button>
        </form>
        <table v-if="result.items.length">
          <thead><tr><th>活动名称</th><th>活动时间</th><th>状态</th><th>商品及配额</th><th>库存进度</th><th>操作</th></tr></thead>
          <tbody><tr v-for="row in result.items" :key="row.id">
            <th scope="row"><b>{{ row.name }}</b></th>
            <td data-label="活动时间">{{ dateText(row.startTime) }}<br>{{ dateText(row.endTime) }}</td>
            <td data-label="状态"><span class="badge" :class="{active:row.status==='ONGOING'}">{{ labels[row.status] }}</span></td>
            <td data-label="商品及配额">{{ row.items.length }} 种 · {{ sum(row,'totalStock') }} 件</td>
            <td data-label="库存进度" :class="{error:row.failureReason}">{{ progress(row) }}</td>
            <td class="actions"><button :disabled="busy" @click="open(row.id)">查看详情</button></td>
          </tr></tbody>
        </table>
        <p v-else-if="!busy && !error" class="empty">暂无匹配的活动。</p>
        <footer class="list-pagination"><span>共 {{ result.total }} 场活动</span>
          <div class="page-buttons">
            <button :disabled="busy || page<=1" @click="list(page-1)">上一页</button>
            第 {{ page }} / {{ last }} 页
            <button :disabled="busy || page>=last" @click="list(page+1)">下一页</button>
          </div>
        </footer>
      </section>
      <section v-else class="catalog">
        <div class="list-head info">
          <h2>{{ detail.name }}　<span class="badge active">{{ labels[detail.status] }}</span></h2>
          <p v-if="detail.description">{{ detail.description }}</p>
          <p>{{ dateText(detail.startTime) }} 至 {{ dateText(detail.endTime) }} · 付款期限 {{ detail.paymentTimeoutMinutes }} 分钟</p>
          <p v-if="detail.failureReason && detail.status !== 'DRAFT'" class="error">{{ detail.failureReason }}</p>
          <strong role="status" :class="{error:detail.failureReason}">{{ progress(detail) }}</strong>
          <fieldset class="bar" :disabled="busy">
            <button @click="open(detail.id)">刷新进度</button>
            <button @click="edit(true)">复制为草稿</button>
            <template v-if="detail.status==='DRAFT'">
              <button @click="edit()">编辑草稿</button>
              <button @click="confirmAction('delete')">删除草稿</button>
              <button class="primary" @click="confirmAction('publish')">发布活动</button>
            </template>
            <button v-if="detail.status==='SCHEDULED'" @click="confirmAction('cancel')">取消活动</button>
            <button v-if="detail.status==='ONGOING'" @click="confirmAction('end')">提前结束</button>
          </fieldset>
        </div>
        <table>
          <thead><tr><th>商品</th><th>秒杀价</th><th>划拨配额</th><th>活动可售</th><th>待归还</th><th>已归还</th></tr></thead>
          <tbody><tr v-for="item in detail.items" :key="item.productId">
            <th scope="row">{{ item.productName || '商品 #' + item.productId }}</th>
            <td data-label="秒杀价">¥{{ item.seckillPrice }}</td>
            <td data-label="划拨配额">{{ item.totalStock }}</td>
            <td data-label="活动可售">{{ item.availableStock }}</td>
            <td data-label="待归还">{{ item.pendingReturnStock }}</td>
            <td data-label="已归还">{{ item.returnedStock }}</td>
          </tr></tbody>
        </table>
      </section>
    </template>
    <dialog ref="dialog" aria-labelledby="action-title">
      <div v-if="command && detail" class="editor">
        <header><h2 id="action-title">{{ actions[command][0] }}？</h2></header>
        <p>「{{ detail.name }}」共 {{ detail.items.length }} 种商品，配额 {{ sum(detail,'totalStock') }} 件。</p>
        <p>{{ actions[command][1] }}</p>
        <footer><button autofocus @click="dialog.close()">返回</button><button class="primary" :disabled="busy" @click="execute">确认{{ actions[command][0] }}</button></footer>
      </div>
    </dialog>
  </div>
</template>

<style scoped>
.events { overflow-wrap:anywhere; font-variant-numeric:tabular-nums }
.page-head,.bar { display:flex; flex-wrap:wrap; gap:12px; align-items:end }
.bar label:first-child { flex:1 1 220px }
.bar label { min-width:120px }
fieldset { border:0; margin:0; padding:0; min-width:0 }
.info { display:grid; gap:12px; background:linear-gradient(110deg,#e8efe5,var(--white)) }
.info p:not(.error) { font-size:14px;color:var(--muted) }
</style>
