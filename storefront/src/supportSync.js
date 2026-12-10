import { onBeforeUnmount, onMounted, ref } from 'vue'

export function useSupportEvents(path, refresh) {
  const connection = ref('connecting')
  let socket, retry, queued, fallback
  let stopped = false
  let failures = 0

  function sync() {
    if (queued || stopped) return
    queued = setTimeout(() => {
      queued = undefined
      void refresh()
    }, 100)
  }

  function connect() {
    if (stopped || socket || !navigator.onLine) return
    const url = new URL(path, location.origin)
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    socket = new WebSocket(url)
    socket.onopen = () => {
      failures = 0
      connection.value = 'online'
      sync()
    }
    socket.onmessage = sync
    socket.onclose = () => {
      socket = undefined
      connection.value = 'offline'
      if (!stopped) retry = setTimeout(connect, Math.min(15000, 1000 * 2 ** Math.min(failures++, 4)))
    }
  }

  function resume() {
    connect()
    sync()
  }

  function pause() {
    connection.value = 'offline'
    socket?.close()
  }

  onMounted(() => {
    connect()
    fallback = setInterval(() => { if (!document.hidden && connection.value !== 'online') sync() }, 10000)
    window.addEventListener('online', resume)
    window.addEventListener('offline', pause)
    window.addEventListener('focus', resume)
  })
  onBeforeUnmount(() => {
    stopped = true
    clearTimeout(retry)
    clearTimeout(queued)
    clearInterval(fallback)
    window.removeEventListener('online', resume)
    window.removeEventListener('offline', pause)
    window.removeEventListener('focus', resume)
    socket?.close()
  })
  return connection
}

export function useConversationHistory(request) {
  const messages = ref([])
  const older = ref(false)
  let generation = 0

  function reset() {
    generation++
    messages.value = []
    older.value = false
  }

  async function read(id, backwards = false) {
    if (!id) return
    const current = generation
    let cursor = backwards ? messages.value[0]?.seq : messages.value.at(-1)?.seq
    const initial = !cursor
    let more = false
    let batch = []
    do {
      const query = new URLSearchParams({ size: 30 })
      if (cursor) query.set(backwards ? 'beforeSeq' : 'afterSeq', cursor)
      const result = await request('/conversations/' + id + '/messages?' + query)
      if (generation !== current) return
      const items = result.items ?? []
      batch = batch.concat(items)
      more = result.hasMore === true
      const next = Math.max(...items.map(item => Number(item.seq)))
      if (!items.length || next <= (Number(cursor) || 0)) break
      cursor = next
    } while (!initial && !backwards && more)
    messages.value = [...new Map([...messages.value, ...batch].map(item => [String(item.seq), item])).values()]
      .sort((a, b) => Number(a.seq) - Number(b.seq))
    if (initial || backwards) older.value = more
    return messages.value.at(-1)?.seq
  }
  return { messages, older, reset, read }
}
