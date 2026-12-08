import { mall } from './mallApi.js'

const oldIds = {
  'noise-cancelling-earbuds': '1', 'gan-fast-charger': '2', 'portable-bluetooth-speaker': '3',
  'commuter-light-earbuds': '4', 'custom-mechanical-keyboard': '5', 'galaxy-x1-phone': '7',
  'eye-care-tablet': '8', 'robot-vacuum-pro': '9', 'automatic-espresso-machine': '13',
}

export function legacyProductId(value) {
  return /^\d+$/.test(value) ? value : Object.hasOwn(oldIds, value) ? oldIds[value] : null
}

function toProduct(item) {
  return { ...item, id: String(item.id), image: item.imageUrl }
}

export async function catalog(filters) {
  const query = new URLSearchParams(Object.entries(filters).filter(([, value]) => value != null && value !== ''))
  const data = await mall('/products?' + query, { signal: null })
  return { ...data, items: data.items.map(toProduct) }
}

export function catalogCategories() {
  return mall('/product-categories', { signal: null })
}

export async function catalogItem(id) {
  try { return toProduct(await mall('/products/' + id, { signal: null })) }
  catch (error) {
    if (error.status === 404) return null
    throw error
  }
}
