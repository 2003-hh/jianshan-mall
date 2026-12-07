import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router.js'
import { restorePurchaseIntent } from './navigation.js'
import { useStore } from './store.js'
import './style.css'

const pinia = createPinia()
restorePurchaseIntent(useStore(pinia))
createApp(App).use(pinia).use(router).mount('#app')
