<script setup>
import { computed, ref, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import emblaCarouselVue from 'embla-carousel-vue'
import ProductCard from '../ProductCard.vue'
import Breadcrumbs from '../Breadcrumbs.vue'
import HomeGrainient from '../HomeGrainient.vue'
import SpotlightCard from '../vendor/vue-bits/SpotlightCard.vue'
import ShinyText from '../vendor/vue-bits/ShinyText.vue'
import { requestLogin } from '../loginPrompt.js'
import { useStore } from '../store'

const route = useRoute()
const router = useRouter()
const store = useStore()

const products = [
  ['noise-cancelling-earbuds', '降噪蓝牙耳机', '影音数码', 599],
  ['galaxy-x1-phone', '星河 X1 5G 手机', '手机平板', 2499],
  ['eye-care-tablet', '云课堂护眼平板', '手机平板', 1899],
  ['portable-bluetooth-speaker', '便携式蓝牙音箱', '影音数码', 299],
  ['custom-mechanical-keyboard', '定制机械键盘', '桌面办公', 899],
  ['gan-fast-charger', '65W GaN 快充充电器', '桌面办公', 199],
  ['automatic-espresso-machine', '咖啡工坊全自动咖啡机', '生活家电', 1599],
  ['robot-vacuum-pro', '智能扫拖机器人 Pro', '生活家电', 2999],
  ['commuter-light-earbuds', '通勤轻量蓝牙耳机', '影音数码', 199],
].map(([id, name, category, price]) => ({
  id,
  name,
  category,
  price,
  image: '/products/' + id + '.png',
}))

const categories = ['全部分类', '影音数码', '手机平板', '桌面办公', '生活家电', '智能穿戴']
const category = computed(() => categories.includes(route.query.category) ? route.query.category : categories[0])
const sort = ref('')
const low = ref(null)
const high = ref(null)
const bounds = ref([])
const filtersOpen = ref(false)
const priceError = ref(false)
const quantity = ref(1)
const message = ref('')
const checkingPurchase = ref(false)
const page = ref(1)

const query = computed(() => String(route.query.q || '').trim())
const product = computed(() => products.find(item => item.id === route.params.id))
const featured = [products[1], products[3], products[4], products[6]]
const coffeeMachine = featured[3]
const selectionProducts = featured.slice(0, 3)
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
const homeCoffee = useTemplateRef('homeCoffee')
const homeSelection = useTemplateRef('homeSelection')
const photoDialog = useTemplateRef('photoDialog')
const categoryPhotos = new Map(products.map(item => [item.category, item.image]))

watch(homeCoffee, async (section, _, onCleanup) => {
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
    gsap.fromTo('.coffee-image', { y: -7, scale: 1.08 }, {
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
    const steamTrigger = ScrollTrigger.create({
      trigger: section,
      start: 'top 90%',
      end: 'bottom top',
      toggleClass: 'steam-in-view',
    })
    return () => {
      selectionTrigger.kill()
      steamTrigger.kill()
      selection.classList.remove('selection-in-view')
      section.classList.remove('steam-in-view')
    }
  })
}, { flush: 'post' })

const searchMatches = computed(() => products.filter(p =>
  (p.name + p.category).toLowerCase().includes(query.value.toLowerCase())
))
const priceHints = computed(() => {
  const prices = searchMatches.value.map(item => item.price)
  return prices.length ? [Math.min(...prices), Math.max(...prices)] : []
})
const activeFilters = computed(() => {
  const labels = []
  const [min, max] = bounds.value
  if (category.value !== categories[0]) labels.push(category.value)
  if (min != null && max != null) labels.push(`¥${min}–¥${max}`)
  else if (min != null) labels.push(`¥${min} 起`)
  else if (max != null) labels.push(`最高 ¥${max}`)
  return labels
})

const matches = computed(() => {
  const [min, max] = bounds.value
  const items = searchMatches.value.filter(p =>
    (category.value === categories[0] || category.value === p.category) &&
    (min == null || p.price >= min) &&
    (max == null || p.price <= max)
  )
  if (sort.value) {
    items.sort((a, b) => (a.price - b.price) * (sort.value === 'asc' ? 1 : -1))
  }
  return items
})

watch([category, sort, bounds, query], () => {
  page.value = 1
})

function selectCategory(name) {
  router.replace({
    name: 'catalog',
    query: { ...route.query, category: name === categories[0] ? undefined : name },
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
  selectCategory(categories[0])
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

function completePurchase(now, amount) {
  if (now) {
    store.purchase = { ...product.value, quantity: amount }
    router.push('/checkout')
  } else {
    store.add(product.value, amount)
    message.value = '已加入购物车'
  }
}

async function buy(now) {
  if (checkingPurchase.value) return
  const source = route.fullPath
  const item = product.value
  const amount = Math.min(99, Math.max(1, Math.trunc(Number(quantity.value)) || 1))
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
    if (user) completePurchase(now, amount)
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
    <section class="home-hero" data-enter>
      <HomeGrainient />
      <div class="wrap home-hero-inner">
        <div class="home-hero-copy">
          <h1><span>{{ products[0].name }}</span></h1>
          <p>40 dB 主动降噪，32 小时综合续航。</p>
          <strong class="price">¥{{ products[0].price.toLocaleString() }}</strong>
          <RouterLink class="btn" :to="'/products/' + products[0].id">看耳机详情</RouterLink>
        </div>
        <img :src="products[0].image" alt="白色降噪蓝牙耳机与充电盒" fetchpriority="high">
      </div>
    </section>

    <section ref="homeSelection" class="home-selection" aria-labelledby="home-selection-title">
      <div class="wrap">
        <div class="between home-selection-heading">
          <h2 id="home-selection-title"><ShinyText text="本期精选" trigger="view" color="#263c33" shine-color="#937649" :speed="0.9" /></h2>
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

    <section ref="homeCoffee" class="home-coffee">
      <div class="coffee-scene">
        <div class="coffee-frame">
          <div class="coffee-image">
            <img :src="coffeeMachine.image" :alt="coffeeMachine.name">
            <span class="coffee-steam" aria-hidden="true"><i></i><i></i><i></i></span>
          </div>
        </div>
      </div>
      <div class="wrap home-coffee-inner">
        <div class="home-coffee-copy">
          <h2>{{ coffeeMachine.name.replace('工坊', '工坊\n') }}</h2>
          <strong class="price">¥{{ coffeeMachine.price.toLocaleString() }}</strong>
          <RouterLink class="btn outline" :to="'/products/' + coffeeMachine.id">看咖啡机详情</RouterLink>
        </div>
      </div>
    </section>
  </template>

  <!-- 商品列表 / 搜索结果 -->
  <template v-else-if="route.name === 'catalog'">
    <div class="catalog-mast">
      <h1 class="catalog-title">{{ query ? '“' + query + '”的搜索结果' : '全部商品' }}</h1>
    </div>

    <div v-if="query && !searchMatches.length" class="tinted panel empty">
      <h2>没有找到「{{ query }}」</h2>
      <p>可以换个关键词，或浏览全部商品。</p>
      <RouterLink class="btn" to="/products">浏览全部商品　→</RouterLink>
    </div>

    <div v-else class="catalog-layout">
      <div class="catalog-tools">
        <p class="catalog-count" role="status">{{ matches.length }} 件商品</p>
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
        <button
          v-for="name in categories"
          :key="name"
          :class="{ active: category === name }"
          :aria-pressed="category === name"
          @click="selectCategory(name)"
        >
          <img v-if="categoryPhotos.has(name)" class="category-photo" :src="categoryPhotos.get(name)" alt="">
          <span v-else class="category-symbol" aria-hidden="true">{{ name === categories[0] ? '▦' : '◷' }}</span>
          {{ name }}
        </button>
        <hr>
        <form @submit.prevent="applyFilters">
          <p>价格区间</p>
          <div class="range">
            <label>
              最低价
              <input v-model.number="low" type="number" min="0" :placeholder="String(priceHints[0])">
            </label>
            <label>
              最高价
              <input v-model.number="high" type="number" min="0" :placeholder="String(priceHints[1])">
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

        <div class="cards catalog-grid" :class="{ results: query && matches.length <= 2 }">
          <ProductCard
            v-for="p in matches.slice((page - 1) * 8, page * 8)"
            :key="p.id"
            :product="p"
          />
        </div>

        <p v-if="!matches.length" class="panel">当前筛选条件下没有商品。</p>

        <div v-if="matches.length > 8" class="end">
          <button v-if="page > 1" class="btn outline" @click="page--">上一页</button>
          <span>{{ page }} / {{ Math.ceil(matches.length / 8) }}</span>
          <button v-if="page * 8 < matches.length" class="btn outline" @click="page++">下一页 →</button>
        </div>
      </div>
    </div>

    <template v-if="query && !searchMatches.length">
      <h2 class="shelf">继续逛逛</h2>
      <div class="cards">
        <ProductCard v-for="p in featured" :key="p.id" :product="p" />
      </div>
    </template>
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
        <p v-if="product === products[0]">适合通勤、差旅和开放办公场景。</p>
        <strong class="price">¥{{ product.price.toLocaleString() }}</strong>

        <div v-if="product === products[0]" class="spec">
          <small>主要规格</small>
          <div>
            <b>40 dB 主动降噪</b>
            <b>32 小时续航</b>
            <b>双设备连接</b>
          </div>
        </div>

        <form class="stack" @submit.prevent="buy(true)">
          <label>
            购买数量
            <input v-model.number="quantity" type="number" min="1" max="99" required>
          </label>
          <div class="actions">
            <button type="button" class="btn secondary" :disabled="checkingPurchase" @click="buy(false)">加入购物车</button>
            <button class="btn" :disabled="checkingPurchase">立即购买</button>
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
      <div v-if="product === products[0]">
        <p><b>主动降噪</b><br>40 dB 主动降噪，适合通勤与办公。</p>
        <p><b>续航与连接</b><br>32 小时综合续航，支持双设备连接。</p>
        <p><b>退货条件</b><br>配件齐全且不影响二次销售时支持 7 天无理由退货。</p>
      </div>
      <p v-else>{{ product.category }} · {{ product.name }}</p>
    </section>
  </template>

  <!-- 商品不存在 -->
  <div v-else class="panel empty">
    <h1>未找到该商品</h1>
    <RouterLink class="btn" to="/products">浏览全部商品</RouterLink>
  </div>
</template>
