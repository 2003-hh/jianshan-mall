import { adminProductRequest } from './adminApi.js'

export const demoImages = [
  ['降噪蓝牙耳机', 'noise-cancelling-earbuds'],
  ['星河 X1 5G 手机', 'galaxy-x1-phone'],
  ['便携式蓝牙音箱', 'portable-bluetooth-speaker'],
  ['咖啡工坊全自动咖啡机', 'automatic-espresso-machine'],
  ['定制机械键盘', 'custom-mechanical-keyboard'],
  ['云课堂护眼平板', 'eye-care-tablet'],
].map(([name, image]) => ({ name, path: '/products/' + image + '.png' }))

function details(form) {
  const price = String(form.price).trim()
  if (!/^\d{1,36}(\.\d{1,2})?$/.test(price) || !/[1-9]/.test(price)) throw new Error('售价须大于 0，最多两位小数。')
  return {
    name: form.name.trim(), categoryId: form.categoryId, price,
    imageUrl: form.imageUrl.trim(), description: form.description.trim(), highlights: form.highlights.trim(),
  }
}

export const productRepository = {
  list(filters) {
    const params = new URLSearchParams(Object.entries(filters).filter(([, value]) => value !== '' && value != null))
    return adminProductRequest('?' + params)
  },
  remove: item => adminProductRequest('/' + item.id + '?version=' + item.version, 'DELETE'),
  get: id => adminProductRequest('/' + id),
  create: form => adminProductRequest('', 'POST', { ...details(form), code: form.code.trim(), stock: Number(form.stock) }),
  edit: (item, form) => adminProductRequest('/' + item.id, 'PUT', { ...details(form), version: item.version }),
  setStock: (item, stock) => adminProductRequest('/' + item.id + '/stock', 'PUT', { stock: Number(stock), version: item.version }),
  setStatus: (item, active) => adminProductRequest('/' + item.id + '/status', 'PUT', { active, version: item.version }),
}
