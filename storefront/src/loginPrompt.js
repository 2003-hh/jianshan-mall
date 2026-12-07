import { shallowRef } from 'vue'

export const loginPrompt = shallowRef(null)

export function requestLogin(options) {
  loginPrompt.value = { trigger: document.activeElement, ...options }
}
