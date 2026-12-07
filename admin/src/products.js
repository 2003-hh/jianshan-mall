const key = 'jianshan-merchant-products-v1'
const examples = [
  ['JS-1001', '降噪蓝牙耳机', '影音数码', 'noise-cancelling-earbuds', '599.00', 36, true],
  ['JS-1002', '星河 X1 5G 手机', '手机平板', 'galaxy-x1-phone', '2499.00', 18, true],
  ['JS-1003', '便携蓝牙音箱', '影音数码', 'portable-bluetooth-speaker', '329.00', 12, true],
  ['JS-1004', '全自动意式咖啡机', '家用电器', 'automatic-espresso-machine', '1899.00', 0, true],
  ['JS-1005', '客制化机械键盘', '电脑办公', 'custom-mechanical-keyboard', '699.00', 24, false],
  ['JS-1006', '护眼学习平板', '手机平板', 'eye-care-tablet', '1599.00', 8, true],
]

export const demoImages = examples.map(([, name, , image]) => ({ name, path: '/products/' + image + '.png' }))

function read() {
  const saved = localStorage.getItem(key)
  return saved ? JSON.parse(saved) : examples.map(([code, name, category, image, price, stock, active], i) => ({
    id: String(i + 1), code, name, category, imageUrl: '/products/' + image + '.png',
    price, stock, active, description: '', version: 0,
  }))
}

function getImage(value) {
  const url = value.trim()
  if (/^\/products\/[\w.-]+$/.test(url)) return url
  try {
    if (['http:', 'https:'].includes(new URL(url).protocol)) return url
  } catch { /* Use the same validation feedback below. */ }
  throw new Error('请选择示例主图，或填写有效的 HTTP(S) 图片地址。')
}

function details(form) {
  const name = form.name.trim()
  const category = form.category.trim()
  const description = form.description.trim()
  const value = String(form.price).trim()
  if (!name || !category) throw new Error('请填写商品名称和分类。')
  if (!/^\d{1,36}(\.\d{1,2})?$/.test(value) || !/[1-9]/.test(value)) throw new Error('售价须大于 0，最多两位小数。')
  const [yuan, cents = ''] = value.split('.')
  const price = yuan.replace(/^0+(?=\d)/, '') + '.' + cents.padEnd(2, '0')
  return { name, category, description, price, imageUrl: getImage(form.imageUrl) }
}

function stockValue(value) {
  const stock = Number(value)
  if (!/^\d+$/.test(String(value).trim()) || stock > 2147483647) throw new Error('库存须为 0 到 2147483647 之间的整数。')
  return stock
}

function update(id, version, change) {
  const products = read()
  const index = products.findIndex(item => item.id === id)
  const current = products[index]
  if (!current || current.version !== version) throw new Error('商品已在其他页面更新，请关闭后重新打开。')
  products[index] = { ...current, ...change(current), version: version + 1 }
  localStorage.setItem(key, JSON.stringify(products))
}

export const productRepository = {
  list: read,
  create(form) {
    const products = read()
    const code = form.code.trim()
    if (!code) throw new Error('请填写商品编码。')
    if (products.some(item => item.code.toLowerCase() === code.toLowerCase())) throw new Error('商品编码已存在。')
    const product = { ...details(form), id: crypto.randomUUID(), code, stock: stockValue(form.stock), active: false, version: 0 }
    localStorage.setItem(key, JSON.stringify([product, ...products]))
  },
  edit(item, form) {
    update(item.id, item.version, () => details(form))
  },
  setStock(item, value) {
    update(item.id, item.version, () => ({ stock: stockValue(value) }))
  },
  setStatus(item, active) {
    update(item.id, item.version, current => {
      if (active) {
        if (!current.code.trim()) throw new Error('请补全商品编码。')
        details(current)
        stockValue(current.stock)
      }
      return { active }
    })
  },
}
