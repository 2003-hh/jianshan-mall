<script setup>
import { computed, ref, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import emblaCarouselVue from 'embla-carousel-vue'
import ProductCard from '../ProductCard.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import HomeGrainient from '../HomeGrainient.vue'
import SpotlightCard from '../vendor/vue-bits/SpotlightCard.vue'
import ShinyText from '../vendor/vue-bits/ShinyText.vue'
import { tradeError } from '../tradeUi.js'
import { requestLogin } from '../loginPrompt.js'
import { catalog, catalogCategories, catalogItem, legacyProductId } from '../catalogApi.js'
import { useStore } from '../store'

const route = useRoute()
const router = useRouter()
const store = useStore()

const allCategories = '全部分类'
const categories = ref([allCategories])
const category = computed(() => typeof route.query.category === 'string' ? route.query.category : allCategories)
const sort = ref('')
const low = ref(null)
const high = ref(null)
const bounds = ref([])
const filtersOpen = ref(false)
const priceError = ref(false)
const quantity = ref(1)
const message = ref('')
const checkingPurchase = ref(false)
const adding = ref(false)
const page = ref(1)

const query = computed(() => String(route.query.q || '').trim())
const product = ref(null)
const matches = ref([])
const total = ref(0)
const loading = ref(true)
const error = ref('')
const categoryError = ref(false)
const refresh = ref(0)
const highlights = ref({})
const hero = computed(() => highlights.value[1])
const selectionProducts = computed(() => [7, 3, 5].map(id => highlights.value[id]).filter(Boolean))
const studyTablet = computed(() => highlights.value[8])
const purchaseMax = computed(() => Math.min(99, product.value?.stock || 0))
const [featuredViewport, featuredCarousel] = emblaCarouselVue({
  active: false,
  align: 'start',
  breakpoints: {
    '(max-width: 650px)': { active: true },
    '(prefers-reduced-motion: reduce)': { duration: 0 },
  },
})
const featuredIndex = ref(0)

watch(featuredCarousel, (carousel, _, onCleanup) => {
  if (!carousel) return
  const updateIndex = () => { featuredIndex.value = carousel.selectedScrollSnap() }
  updateIndex()
  carousel.on('select', updateIndex).on('reInit', updateIndex)
  onCleanup(() => carousel.off('select', updateIndex).off('reInit', updateIndex))
})
const homeStudy = useTemplateRef('homeStudy')
const homeSelection = useTemplateRef('homeSelection')
const photoDialog = useTemplateRef('photoDialog')
const categoryPhotos = computed(() => new Map(matches.value.map(item => [item.category, item.image])))

watch(homeStudy, async (section, _, onCleanup) => {
  if (!section) return
  let cancelled = false
  let motion
  onCleanup(() => {
    cancelled = true
    motion?.revert()
  })

  const [{ gsap }, { ScrollTrigger }] = await Promise.all([import('gsap'), import('gsap/ScrollTrigger')])
  if (cancelled) return
  gsap.registerPlugin(ScrollTrigger)
  motion = gsap.matchMedia()
  motion.add('(prefers-reduced-motion: no-preference)', () => {
    gsap.fromTo('.study-image', { y: -7, scale: 1.08 }, {
      y: 7,
      scale: 1.08,
      ease: 'none',
      scrollTrigger: {
        trigger: section,
        start: 'top bottom',
        end: 'bottom bottom',
        scrub: true,
      },
    })
  }, section)
  motion.add('(min-width: 881px) and (hover: hover) and (prefers-reduced-motion: no-preference)', () => {
    const selection = homeSelection.value
    const selectionTrigger = ScrollTrigger.create({
      trigger: selection,
      start: 'top 82%',
      end: 'bottom top',
      toggleClass: 'selection-in-view',
    })
    return () => {
      selectionTrigger.kill()
      selection.classList.remove('selection-in-view')
    }
  })
}, { flush: 'post' })

const activeFilters = computed(() => {
  const labels = []
  const [min, max] = bounds.value
  if (category.value !== allCategories) labels.push(category.value)
  if (min != null && max != null) labels.push(`¥${min}–¥${max}`)
  else if (min != null) labels.push(`¥${min} 起`)
  else if (max != null) labels.push(`最高 ¥${max}`)
  return labels
})

watch([category, sort, bounds, query], () => { page.value = 1 }, { flush: 'sync' })

watch([() => route.name, refresh], async ([name], _, onCleanup) => {
  if (name !== 'catalog') return
  let current = true
  onCleanup(() => { current = false })
  categoryError.value = false
  try {
    const items = await catalogCategories()
    if (current) categories.value = [allCategories, ...items]
  } catch {
    if (current) categoryError.value = true
  }
}, { immediate: true })

watch([() => route.name, () => route.params.id, query, category, sort, bounds, page, refresh],
  async ([name, id, keyword, group, order, [min, max], number], _, onCleanup) => {
    let current = true
    onCleanup(() => { current = false })
    product.value = null
    error.value = ''
    loading.value = true
    try {
      if (name === 'home') {
        const items = await Promise.all([1, 7, 3, 5, 8].map(catalogItem))
        if (current) highlights.value = Object.fromEntries(items.filter(Boolean).map(item => [item.id, item]))
      } else if (name === 'catalog') {
        const result = await catalog({ keyword, category: group === allCategories ? '' : group,
          minPrice: min, maxPrice: max, sort: order === 'asc' ? 'priceAsc' : order === 'desc' ? 'priceDesc' : 'idAsc',
          page: number, size: 8 })
        if (current) {
          matches.value = result.items
          total.value = result.total
          if (!result.items.length && number > 1) page.value = Math.max(1, Math.ceil(result.total / 8))
        }
      } else if (name === 'product') {
        const resolved = legacyProductId(id)
        if (resolved && resolved !== id) {
          await router.replace({ name: 'product', params: { id: resolved }, query: route.query, hash: route.hash })
        } else if (resolved) {
          const item = await catalogItem(resolved)
          if (current) product.value = item
        }
      }
    } catch {
      if (current) error.value = '商品暂时无法载入，请重试。'
    } finally {
      if (current) loading.value = false
    }
  }, { immediate: true })

function selectCategory(name) {
  router.replace({
    name: 'catalog',
    query: { ...route.query, category: name === allCategories ? undefined : name },
  })
}

function clearPriceFilters() {
  bounds.value = []
  low.value = null
  high.value = null
  priceError.value = false
}

function clearFilters() {
  clearPriceFilters()
  selectCategory(allCategories)
}

function applyFilters() {
  const min = low.value === '' ? null : low.value
  const max = high.value === '' ? null : high.value
  priceError.value = min != null && max != null && min > max
  if (priceError.value) return
  bounds.value = [min, max]
  filtersOpen.value = false
}

watch([query, () => route.name], ([, name]) => {
  if (name !== 'catalog') return
  clearPriceFilters()
  filtersOpen.value = false
})

watch(() => route.params.id, () => {
  photoDialog.value?.close()
  quantity.value = 1
  message.value = ''
})

async function completePurchase(now, amount) {
  const item = product.value
  if (!item?.purchasable || amount > purchaseMax.value) {
    message.value = '当前库存不足，请重新选择购买数量。'
    return
  }
  if (now) {
    await router.push({ name: 'checkout', query: { mode: 'BUY_NOW', productId: item.id, quantity: amount } })
    return
  }
  if (adding.value) return
  adding.value = true
  message.value = ''
  const source = route.fullPath
  try {
    await store.addToCart(item.id, amount)
    if (route.fullPath === source) message.value = '已加入购物车'
  } catch (error) {
    if (error.name !== 'AbortError' && route.fullPath === source) message.value = tradeError(error, '暂时无法确认加购结果，请先查看购物车。')
  } finally {
    adding.value = false
  }
}

async function buy(now) {
  if (checkingPurchase.value || adding.value) return
  const source = route.fullPath
  const item = product.value
  const amount = Math.max(1, Math.trunc(Number(quantity.value)) || 1)
  if (!item?.purchasable || amount > purchaseMax.value) return
  checkingPurchase.value = true
  const trigger = document.activeElement
  const prompt = offline => requestLogin({
    source, next: source, offline, trigger,
    title: now ? '登录后继续结算' : '登录后加入购物车',
    detail: item.name + ' × ' + amount,
    purchase: { action: now ? 'buy' : 'add', productId: item.id, quantity: amount },
    resume: () => completePurchase(now, amount),
  })
  try {
    const user = await store.checkSession(true)
    if (route.fullPath !== source) return
    if (user) await completePurchase(now, amount)
    else prompt(false)
  } catch (error) {
    if (error.name !== 'AbortError' && route.fullPath === source) prompt(true)
  } finally {
    checkingPurchase.value = false
  }
}

watch([product, () => store.user], ([item, user]) => {
  if (!item || !user) return
  const pending = store.takePendingPurchase(item.id)
  if (!pending) return
  if (pending.expiresAt <= Date.now()) {
    message.value = '刚才的购买操作已过期，请重新选择数量。'
    return
  }
  quantity.value = pending.quantity
  completePurchase(pending.action === 'buy', pending.quantity)
}, { immediate: true, flush: 'post' })
</script>

<template>
  <!-- 首页精选 -->
  <template v-if="route.name === 'home'">
    <div v-if="loading || error || !hero" class="wrap panel">
      <p v-if="loading" role="status">正在载入首页商品…</p>
      <template v-else-if="error"><p role="alert">{{ error }}</p><button class="btn outline" @click="refresh++">重试</button></template>
      <RouterLink v-else class="btn" to="/products">浏览全部商品</RouterLink>
    </div>
    <section v-else class="home-hero" data-enter>
      <HomeGrainient />
      <div class="wrap home-hero-inner">
        <div class="home-hero-copy">
          <span class="campus-label">青橙优选 · 自习装备</span>
          <h1><span>{{ hero.name }}</span></h1>
          <p>{{ hero.description }}</p>
          <strong class="price">¥{{ hero.price.toLocaleString() }}</strong>
          <RouterLink class="btn" :to="'/products/' + hero.id">看耳机详情</RouterLink>
        </div>
        <img src="/products/qc-library.webp" :alt="hero.name" fetchpriority="high">
      </div>
    </section>

    <RouterLink to="/seckill" class="sale-entry">
      <span class="wrap">
        <b>限时秒杀</b>
        <span>校园限量发售 · 预约开抢提醒</span>
        <strong>浏览活动　→</strong>
      </span>
    </RouterLink>

    <section v-if="selectionProducts.length && !loading && !error" ref="homeSelection" class="home-selection" aria-labelledby="home-selection-title">
      <div class="wrap">
        <div class="between home-selection-heading">
          <h2 id="home-selection-title"><ShinyText text="校园精选" trigger="view" color="#263c33" shine-color="#937649" :speed="0.9" /></h2>
          <RouterLink to="/products">浏览全部商品　→</RouterLink>
        </div>
        <div id="featured-viewport" ref="featuredViewport" class="featured-viewport">
          <div class="cards home-selection-grid">
            <SpotlightCard
              v-for="p in selectionProducts"
              :key="p.id"
              class-name="home-spotlight"
              theme="light"
              spotlight-color="rgba(164, 136, 77, 0.34)"
              :intensity="0.84"
              :spotlight-size="280"
              :grain="0"
              :flare="false"
            >
              <ProductCard :product="p" :detail-arrow="p !== selectionProducts[0]" />
            </SpotlightCard>
          </div>
        </div>
        <div class="featured-pagination" role="group" aria-label="切换精选商品">
          <button
            v-for="(p, index) in selectionProducts"
            :key="p.id"
            type="button"
            :aria-label="'查看' + p.name"
            :aria-current="index === featuredIndex ? 'true' : undefined"
            aria-controls="featured-viewport"
            @click="featuredCarousel?.scrollTo(index)"
          />
        </div>
      </div>
    </section>

    <section v-if="studyTablet && !loading && !error" ref="homeStudy" class="home-study">
      <div class="study-scene">
        <div class="study-frame">
          <div class="study-image">
            <img src="/products/qc-classroom.webp" loading="lazy" :alt="studyTablet.name">
          </div>
        </div>
      </div>
      <div class="wrap home-study-inner">
        <div class="home-study-copy">
          <h2>{{ studyTablet.name }}</h2>
          <strong class="price">¥{{ studyTablet.price.toLocaleString() }}</strong>
          <RouterLink class="btn outline" :to="'/products/' + studyTablet.id">看平板详情</RouterLink>
        </div>
      </div>
    </section>
    <nav v-if="!loading && !error" class="wrap campus-scenes" aria-label="按校园场景选购">
      <RouterLink :to="{ path: '/products', query: { category: '手机平板' } }">
        <img src="/products/qc-campus.webp" loading="lazy" width="1024" height="576" alt="">
        <span>课堂笔记 · 手机平板 →</span>
      </RouterLink>
      <RouterLink :to="{ path: '/products', query: { category: '电脑外设' } }">
        <img src="/products/qc-dorm.webp" loading="lazy" width="1024" height="576" alt="">
        <span>宿舍桌搭 · 电脑外设 →</span>
      </RouterLink>
    </nav>
  </template>

  <!-- 商品列表 / 搜索结果 -->
  <template v-else-if="route.name === 'catalog'">
    <div class="catalog-mast">
      <h1 class="catalog-title">{{ query ? '“' + query + '”的搜索结果' : '全部商品' }}</h1>
    </div>

    <div class="catalog-layout">
      <div class="catalog-tools">
        <p class="catalog-count" role="status">{{ loading ? '正在加载…' : error ? '加载失败' : total + ' 件商品' }}</p>
        <button
          type="button"
          class="btn outline catalog-filter-toggle"
          aria-controls="catalog-filters"
          :aria-expanded="filtersOpen"
          @click="filtersOpen = !filtersOpen"
        >{{ filtersOpen ? '收起筛选' : '筛选' }}</button>
        <select v-model="sort" aria-label="商品排序">
          <option value="">排序</option>
          <option value="asc">价格从低到高</option>
          <option value="desc">价格从高到低</option>
        </select>
      </div>

      <aside id="catalog-filters" class="panel filter catalog-filters" :class="{ 'is-open': filtersOpen }">
        <h3>筛选商品</h3>
        <hr>
        <p>商品分类</p>
        <button v-if="categoryError" type="button" @click="refresh++">分类加载失败，重试</button>
        <button
          v-for="name in categories"
          :key="name"
          :class="{ active: category === name }"
          :aria-pressed="category === name"
          @click="selectCategory(name)"
        >
          <img v-if="categoryPhotos.has(name)" class="category-photo" :src="categoryPhotos.get(name)" alt="">
          <span v-else class="category-symbol" aria-hidden="true">{{ name === allCategories ? '▦' : '◷' }}</span>
          {{ name }}
        </button>
        <hr>
        <form @submit.prevent="applyFilters">
          <p>价格区间</p>
          <div class="range">
            <label>
              最低价
              <input v-model.number="low" type="number" min="0" step="0.01" placeholder="不限">
            </label>
            <label>
              最高价
              <input v-model.number="high" type="number" min="0" step="0.01" placeholder="不限">
            </label>
          </div>
          <p v-if="priceError" role="alert">最高价不能低于最低价。</p>
          <button class="btn outline">应用筛选</button>
        </form>
      </aside>

      <div class="catalog-results">
        <div v-if="activeFilters.length" class="catalog-applied" aria-label="已应用的筛选">
          <span v-for="label in activeFilters" :key="label" class="badge">{{ label }}</span>
          <button type="button" class="text-button" @click="clearFilters">清除筛选</button>
        </div>

        <p v-if="loading" role="status">正在加载商品…</p>
        <div v-else-if="error" class="panel" role="alert">{{ error }} <button class="btn outline" @click="refresh++">重试</button></div>
        <div v-else class="cards catalog-grid" :class="{ results: query && matches.length <= 2 }">
          <ProductCard
            v-for="p in matches"
            :key="p.id"
            :product="p"
          />
        </div>

        <p v-if="!loading && !error && !matches.length" class="panel">当前筛选条件下没有商品。</p>

        <div v-if="!loading && !error && total > 8" class="end">
          <button v-if="page > 1" class="btn outline" @click="page--">上一页</button>
          <span>{{ page }} / {{ Math.ceil(total / 8) }}</span>
          <button v-if="page * 8 < total" class="btn outline" @click="page++">下一页 →</button>
        </div>
      </div>
    </div>

  </template>

  <!-- 商品详情 -->
  <template v-else-if="product">
    <Breadcrumbs
      :parents="[
        ['全部商品', '/products'],
        [product.category, { name: 'catalog', query: { category: product.category } }],
      ]"
      :current="product.name"
    />

    <div class="detail">
      <button type="button" class="detail-photo" :aria-label="'放大查看' + product.name" @click="photoDialog.showModal()">
        <img :src="product.image" :alt="product.name">
        <span aria-hidden="true">＋</span>
      </button>
      <dialog ref="photoDialog" class="photo-dialog" :aria-label="product.name + '大图'" @click.self="photoDialog.close()">
        <img :src="product.image" :alt="product.name">
        <button type="button" autofocus class="close-photo" aria-label="关闭大图" @click="photoDialog.close()">×</button>
      </dialog>
      <section class="product-info">
        <small>{{ product.category }}</small>
        <h1>{{ product.name }}</h1>
        <p v-if="product.description">{{ product.description }}</p>
        <strong class="price">¥{{ product.price.toLocaleString() }}</strong>

        <p v-if="!product.purchasable" role="status">暂时售罄</p>
        <form v-if="product.purchasable" class="stack" @submit.prevent="buy(true)">
          <label>
            购买数量
            <input v-model.number="quantity" type="number" min="1" :max="purchaseMax" required>
          </label>
          <div class="actions">
            <button type="button" class="btn secondary" :disabled="checkingPurchase || adding" @click="buy(false)">加入购物车</button>
            <button class="btn" :disabled="checkingPurchase || adding">立即购买</button>
          </div>
        </form>
        <div class="add-feedback">
          <output aria-live="polite">{{ message }}</output>
          <RouterLink v-if="message === '已加入购物车'" to="/cart">查看购物车 →</RouterLink>
        </div>
      </section>
    </div>

    <section class="spec shelf">
      <h2>商品信息</h2>
      <p>{{ product.highlights || product.description || product.category }}</p>
    </section>
  </template>

  <!-- 商品不存在 -->
  <div v-else class="panel empty">
    <p v-if="loading" role="status">正在加载商品…</p>
    <template v-else-if="error"><p role="alert">{{ error }}</p><button class="btn outline" @click="refresh++">重试</button></template>
    <h1 v-else>未找到该商品</h1>
    <RouterLink class="btn" to="/products">浏览全部商品</RouterLink>
  </div>
</template>

<style scoped>
.sale-entry { display:block; background:#213f35; color:#fffdf4 }
.sale-entry .wrap { display:flex; align-items:center; gap:24px; padding-block:22px }
.sale-entry b { font:700 24px var(--serif); letter-spacing:.05em }
.sale-entry .wrap span { color:#d6dfd4; border-left:1px solid #687f73; padding-left:24px; font-size:14px }
.sale-entry strong { margin-left:auto; color:#f3dfb8; font-weight:500 }
.sale-entry:hover { text-decoration:none; background:#294b40 }
@media(max-width:600px){.sale-entry .wrap span{display:none}.sale-entry b{font-size:20px}.sale-entry .wrap{padding-block:16px}}
</style>
