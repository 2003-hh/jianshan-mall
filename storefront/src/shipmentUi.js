export const carrierNames = { SF: '顺丰速运', STO: '申通快递' }
export const shipmentStages = {
  WAITING_PICKUP: '等待揽收', PICKED_UP: '已揽收', IN_TRANSIT: '运输中',
  OUT_FOR_DELIVERY: '派送中', SIGNED: '已签收',
}
export const localOrderTime = value => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : ''
