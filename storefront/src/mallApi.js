let context = new AbortController()
let csrfRequest

export function resetMallRequests() {
  context.abort()
  context = new AbortController()
  csrfRequest = undefined
}

export async function mall(path, { method = 'GET', body, headers: extraHeaders, signal = context.signal } = {}) {
  const headers = { ...extraHeaders }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    const { headerName, token } = await mallCsrf()
    headers[headerName] = token
  }
  const response = await fetch('/api/mall' + path, {
    method, headers, credentials: 'same-origin', signal,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (response.status === 204) {
    signal?.throwIfAborted()
    return
  }
  const result = await response.json().catch(() => null)
  signal?.throwIfAborted()
  if (!response.ok || !result?.success) {
    throw Object.assign(new Error(result?.message || '商城服务暂时不可用。'), {
      status: response.status, code: result?.code,
    })
  }
  return result.data
}

export function clearCsrf() {
  csrfRequest = undefined
}

export function mallCsrf() {
  if (!csrfRequest) {
    const request = mall('/auth/csrf').catch(error => {
      if (csrfRequest === request) clearCsrf()
      throw error
    })
    csrfRequest = request
  }
  return csrfRequest
}

export function mallError(error, fallback) {
  if (error.code === 'FORBIDDEN') return '当前账号无权执行此操作。'
  if (error.code === 'INVALID_CSRF_TOKEN') return '安全令牌已更新，请重试。'
  return error.status && error.status < 500 && error.code ? error.message : fallback
}

