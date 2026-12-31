import { adminProductRequest } from './adminApi.js'

export const demoImages = [
  ['星河 X1 5G 智能手机', 'qc-x1'],
  ['星河 Pad S 学习平板', 'qc-pad-s'],
  ['星河 Pencil 2 智能手写笔', 'qc-pencil-2'],
  ['声境 Air Pro 主动降噪耳机', 'qc-air-pro'],
  ['声境 Air Lite 蓝牙耳机', 'qc-air-lite'],
  ['声境 Mini 便携蓝牙音箱', 'qc-mini'],
  ['拾光 Action 4K 运动相机', 'qc-action'],
  ['键域 K98 定制机械键盘', 'qc-k98'],
  ['键域 K75 双模机械键盘', 'qc-k75'],
  ['键域 M3 静音无线鼠标', 'qc-m3'],
  ['键域 Vision 27 电竞显示器', 'qc-vision'],
  ['键域 Dock 7 多功能扩展坞', 'qc-dock'],
  ['速能 GaN 65W 快充充电器', 'qc-gan'],
  ['速能 Power 20000 移动电源', 'qc-power'],
  ['速能 Flash 128GB 高速U盘', 'qc-flash'],
  ['星河 Watch Pro 智能运动手表', 'qc-watch'],
  ['星河 Band 6 智能运动手环', 'qc-band'],
  ['青橙生活高速负离子吹风机', 'qc-dryer'],
  ['青橙生活 LED 阅读台灯', 'qc-lamp'],
  ['青橙生活 USB 桌面小风扇', 'qc-fan'],
].map(([name, image]) => ({ name, path: '/products/' + image + '.webp' }))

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
