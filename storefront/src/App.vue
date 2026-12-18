<script setup>
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStore } from './store.js'
import SaleBell from './SaleBell.vue'
import LoginPrompt from './LoginPrompt.vue'
import { privateReminder } from './router.js'

const route = useRoute()
const router = useRouter()
const store = useStore()
watch(() => store.sessionState, state => {
  if (state === 'guest' && route.meta.requiresAuth) router.replace(privateReminder(route, route, true))
})

watch(() => store.user?.userId, id => {
  if (id && route.name !== 'cart') void store.loadCart().catch(() => {})
}, { immediate: true })

const search = ref('')

watch(
  () => route.query.q,
  value => {
    search.value = typeof value === 'string' ? value : ''
  },
  { immediate: true }
)
</script>

<template>
  <header class="mast" :class="{ 'inner-mast': route.name !== 'home' }">
    <div class="wrap top">
      <RouterLink class="brand" to="/">
        <span class="mark" aria-hidden="true"></span>见山商城
      </RouterLink>

      <nav class="site-nav" aria-label="主导航">
        <RouterLink to="/">首页精选</RouterLink>
        <RouterLink to="/products">全部商品</RouterLink>
        <RouterLink to="/orders">我的订单</RouterLink>
        <RouterLink to="/seckill">限时秒杀</RouterLink>
      </nav>

      <form
        class="search"
        role="search"
        @submit.prevent="router.push({ name: 'catalog', query: search.trim() ? { q: search.trim() } : {} })"
      >
        <input v-model="search" aria-label="搜索商品" placeholder="搜索商品">
        <button aria-label="提交搜索">搜索</button>
      </form>

      <SaleBell v-if="store.user && store.user.roleCode !== 'ADMIN'" :key="store.user.userId" />
      <RouterLink to="/cart">购物车<span v-if="store.user && store.cartCount"> {{ store.cartCount }}</span></RouterLink>
      <RouterLink to="/account">我的账户</RouterLink>
    </div>
  </header>

  <main tabindex="-1" :class="route.name === 'home' ? 'home-main' : 'wrap'">
    <RouterView v-if="!route.meta.requiresAuth || store.user" />
  </main>

  <LoginPrompt />

  <footer class="wrap foot">
    <RouterLink to="/">见山商城</RouterLink>
    <div>
      <RouterLink :to="{ name: 'order-support' }">联系客服</RouterLink>
      <RouterLink to="/after-sales">配送与售后</RouterLink>
    </div>
  </footer>
</template>
