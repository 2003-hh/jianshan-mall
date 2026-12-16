let csrfRequest
const authPath = '/api/mall/auth'

async function request(path, method = 'GET', body) {
  const headers = {}
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    const { headerName, token } = await csrf()
    headers[headerName] = token
  }
  const response = await fetch(path, {
    method, headers, credentials: 'same-origin',
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (response.status === 204) return
  const data = await response.json().catch(() => null)
  if (!response.ok || !data?.success) {
    if (response.status === 401 || data?.code === 'INVALID_CSRF_TOKEN') csrfRequest = undefined
    throw Object.assign(new Error(data?.message || '服务暂时不可用，请重试。'), { status: response.status, code: data?.code })
  }
  return data.data
}

function csrf() {
  if (!csrfRequest) {
    csrfRequest = request(authPath + '/csrf').catch(error => {
      csrfRequest = undefined
      throw error
    })
  }
  return csrfRequest
}

export const auth = {
  me: () => request(authPath + '/me'),
  async login(body) {
    await request(authPath + '/login', 'POST', body)
    csrfRequest = undefined
    return request(authPath + '/me')
  },
  prepareWrite: csrf,
  async logout() {
    await request(authPath + '/logout', 'POST')
    csrfRequest = undefined
  },
}
export const adminProductRequest = (suffix = '', method, body) => request('/api/admin/products' + suffix, method, body)
export const adminCategoryRequest = (suffix = '', method, body) => request('/api/admin/product-categories' + suffix, method, body)

export const adminOrderRequest = (suffix = '', method, body) => request('/api/admin/orders' + suffix, method, body)

export const adminSupport = (path, method, body) => request('/api/admin/support' + path, method, body)
export const adminRefund = (path = '', method, body) => request('/api/admin/after-sales' + path, method, body)

export const activityRequest = (suffix = '', method, body) =>
  request('/api/admin/seckill/activities' + suffix, method, body)
