<script setup>
import { computed, ref } from 'vue'
import { DialogRoot, DialogPortal, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose } from 'reka-ui'
import { useRoute, useRouter } from 'vue-router'
import { loginPrompt } from './loginPrompt.js'
import { returnTarget } from './navigation.js'
import { useStore } from './store.js'

const route = useRoute()
const router = useRouter()
const store = useStore()
const primary = ref(null)
let restoreFocus
const busy = ref(false)
const prompt = computed(() => loginPrompt.value?.source === route.fullPath && route.name ? loginPrompt.value : null)

function dismiss(open) {
  if (open || !prompt.value) return
  restoreFocus = prompt.value.trigger
  loginPrompt.value = null
}

function onCloseFocus(event) {
  event.preventDefault()
  if (!restoreFocus) return
  const target = restoreFocus.isConnected && restoreFocus !== document.body ? restoreFocus : document.querySelector('main')
  restoreFocus = null
  target?.focus({ preventScroll: true })
}
function enter(name) {
  const { purchase, source, next } = prompt.value
  const target = returnTarget(router, next)
  const back = returnTarget(router, source, true) || '/'
  if (purchase && target) store.pendingPurchase = { ...purchase, expiresAt: Date.now() + 600000 }
  loginPrompt.value = null
  router.push({ name, query: { next: target, back } })
}

async function retry() {
  const original = prompt.value
  busy.value = true
  try {
    const user = await store.checkSession(true)
    if (prompt.value !== original) return
    if (!user) loginPrompt.value = { ...original, offline: false }
    else {
      loginPrompt.value = null
      if (original.resume) original.resume()
      else router.push(original.next)
    }
  } catch { /* Keep the retry action available. */ }
  finally { busy.value = false }
}

</script>

<template>
  <DialogRoot :open="!!prompt" @update:open="dismiss">
    <DialogPortal>
      <DialogOverlay class="session-overlay" />
      <DialogContent class="session-dialog" @open-auto-focus.prevent="primary?.focus()" @close-auto-focus="onCloseFocus">
        <template v-if="prompt">
          <DialogClose class="dismiss" aria-label="关闭登录提醒">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true"><path d="m3 3 10 10M13 3 3 13" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/></svg>
          </DialogClose>
          <DialogTitle class="title">{{ prompt.offline ? '暂时无法确认登录状态' : prompt.title }}</DialogTitle>
          <DialogDescription class="detail">{{ prompt.offline ? '请检查网络连接后重试。' : prompt.detail || '登录见山商城，继续刚才的操作。' }}</DialogDescription>
          <div class="choices">
            <button ref="primary" class="primary" :disabled="prompt.offline && busy" @click="prompt.offline ? retry() : enter('login')">{{ prompt.offline ? (busy ? '正在重试…' : '重试') : '去登录' }}</button>
            <DialogClose class="secondary">继续浏览</DialogClose>
          </div>
          <button v-if="!prompt.offline" class="register" @click="enter('register')">注册账号</button>
        </template>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>

<style scoped>
.session-overlay { position: fixed; inset: 0; z-index: 1000; background: rgb(22 45 36 / 28%); }
.session-dialog {
  position: fixed; z-index: 1001; top: 50%; left: 50%; translate: -50% -50%;
  width: min(400px, calc(100% - 32px)); max-height: 90dvh; overflow: auto; box-sizing: border-box;
  padding: 28px; border: 0; border-radius: 16px; background: #faf9f4; color: #183b30;
  box-shadow: 0 3px 8px rgb(24 45 37 / 8%), 0 18px 48px rgb(24 45 37 / 16%);
}
.title { margin: 0 30px 8px 0; font-size: 23px; line-height: 1.35; }
.detail { margin: 0 0 24px; color: #536258; font-size: 15px; line-height: 1.55; overflow-wrap: anywhere; }
.session-dialog button { appearance: none; border: 0; padding: 0; font: inherit; cursor: pointer; background: transparent; color: inherit; }
.session-dialog button:focus-visible { outline: 2px solid #35684e; outline-offset: 3px; }
.choices { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.choices button { min-height: 44px; border-radius: 8px; font-weight: 500; }
.choices .primary { background: #183b30; color: white; }
.choices .secondary { background: #e8ece2; color: #244638; }
.session-dialog .dismiss { position: absolute; right: 8px; top: 8px; display: grid; place-items: center; width: 44px; height: 44px; border-radius: 50%; }
.dismiss:hover { background: #ebeee6; }
.session-dialog .register { margin-top: 12px; padding-block: 4px; font-size: 14px; text-decoration: underline; text-decoration-color: #889b8c; text-underline-offset: 4px; }
@media (prefers-reduced-motion: no-preference) {
  .session-dialog[data-state="open"] { animation: arrive 180ms ease-out; }
  @keyframes arrive { from { opacity: 0; transform: translateY(6px); } }
}
@media (max-width: 640px) {
  .session-dialog { inset: auto 0 0; translate: none; width: 100%; border-radius: 18px 18px 0 0; padding: 28px 22px calc(24px + env(safe-area-inset-bottom)); box-shadow: 0 -3px 8px rgb(24 45 37 / 6%), 0 -14px 42px rgb(24 45 37 / 12%); }
}
</style>
