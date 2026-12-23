import type {Item} from './api'

export function daysBetween(start:string|null,end:string){
  if(!start||!end)return null
  return (Date.parse(end)-Date.parse(start))/86400000
}
export function serviceText(bought:string|null,retired:string|null,day:string){
  const days=daysBetween(bought,retired||day)
  if(days===null||days<0||!Number.isFinite(days))return retired?'已退役':'在役'
  return (retired?'已退役 · 共服役 ':'已服役 ')+days+' 天'
}
export function lifeDetails(item:Item,day:string){
  const parts=[serviceText(item.purchasedOn,item.retiredOn,day)]
  if(item.purchasedOn)parts.push('购于 '+item.purchasedOn)
  if(item.priceFen!=null)parts.push('¥'+(item.priceFen/100).toFixed(2))
  if(item.warrantyUntil)parts.push((item.warrantyUntil<day?'已过保 ':'保修至 ')+item.warrantyUntil)
  if(item.retiredOn)parts.push(item.retiredOn+' 退役'+(item.retireReason?' · '+item.retireReason:''))
  return parts.join(' / ')
}
