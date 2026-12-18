import { ref } from 'vue'

export const inboxVersion = ref(0)
export const unreadVersion = ref(0)
export const subscriptionPath = (activity, product) =>
  '/seckill/activities/' + activity + '/products/' + product + '/subscription'

export async function markRead(store, note) {
  if (note.read) return
  await store.privateRequest('/seckill/notifications/' + encodeURIComponent(note.id) + '/read', { method:'PUT' })
  note.read = true
  unreadVersion.value++
}
