const reasons = {
  VERSION_CONFLICT: '购物车已更新，请核对后重试。',
  CART_QUANTITY_LIMIT: '同一商品最多可加入 99 件。',
  CART_ITEM_NOT_FOUND: '这件商品已从购物车移除。',
  SOLD_OUT: '商品已售罄。',
  INSUFFICIENT_STOCK: '库存不足，请调整数量。',
  PRODUCT_OFF_SHELF: '商品已下架。',
  PRODUCT_DELETED: '商品已删除。',
  PRODUCT_NOT_FOUND: '商品已不存在。',
  PRODUCT_UNAVAILABLE: '商品暂不可购买。',
  EMPTY_SELECTION: '请先勾选要结算的商品。',
  ITEMS_UNAVAILABLE: '有已选商品无法结算，请返回购物车调整，或重新选择购买数量。',
  ADDRESS_REQUIRED: '请添加收货地址。',
  ADDRESS_NOT_FOUND: '收货地址已不可用，请重新选择。',
  INVALID_CSRF_TOKEN: '安全令牌已更新，请重试。',
  FORBIDDEN: '当前账号无法执行此操作。',
}

export const tradeReason = (code, fallback) => reasons[code] || fallback
export const tradeError = (error, fallback) => tradeReason(error.code, error.status === 400 ? error.message : fallback)
