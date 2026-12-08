import { adminCategoryRequest } from './adminApi.js'

async function list(page, size, keyword = '') {
  const query = new URLSearchParams({ page, size })
  if (keyword.trim()) query.set('keyword', keyword.trim())
  return adminCategoryRequest('?' + query)
}

export const categoryRepository = {
  list,
  async options() {
    const items = new Map()
    for (let page = 1; ; page++) {
      const result = await list(page, 100)
      for (const item of result.items) items.set(item.id, item)
      if (page * result.size >= result.total || !result.items.length) {
        return [...items.values()].sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
      }
    }
  },
  create: name => adminCategoryRequest('', 'POST', { name }),
  edit: (item, name) => adminCategoryRequest('/' + item.id, 'PUT', { name, version: item.version }),
  remove: item => adminCategoryRequest('/' + item.id + '?version=' + item.version, 'DELETE'),
}
