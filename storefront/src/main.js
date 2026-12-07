import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router.js'
import { restoreDemoState } from './demoAuth.js'
import { useStore } from './store.js'
import './style.css'

const pinia = createPinia()
restoreDemoState(useStore(pinia))
createApp(App).use(pinia).use(router).mount('#app')
