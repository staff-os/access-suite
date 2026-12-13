import type { Menu, Product } from './store'

export const sectionNames = { apps:'我的应用', plan:'工作日程', pages:'常用页面', focus:'继续工作', tasks:'我的待办', metrics:'工作概览' }
export type Section = keyof typeof sectionNames
export const sections = Object.keys(sectionNames) as Section[]
export const themes = ['企业蓝','雾灰','纯白']
export type PersonalItem = { id:string; title:string; day:string; time:string; link:string; done:boolean; important:boolean }
export type Page = Menu & { key:string; product:Product }
export type WorkTab = { id:string;name:string;instance:string;url:string;dirty:boolean;generation:number }

export function resolvePages(products:Product[], menus:Menu[]):Page[] {
  const instances = new Map(products.map(p=>[p.instance_key,p]))
  return menus.flatMap(m=>{
    const product = instances.get(m.instance_key)
    return product ? [{...m,product,key:m.instance_key+':'+m.code}] : []
  })
}

// 菜单名称、路径和图标从本轮授权目录解析，偏好里只保留引用。
export function homePages(pages:Page[], pinned?:string[]) {
  if (pinned) return pinned.map(k=>pages.find(p=>p.key===k)).filter((p):p is Page=>!!p).slice(0,8)
  return [...pages.filter(m=>m.path===m.product.entry),...pages.filter(m=>m.path!==m.product.entry)].slice(0,6)
}

export function localDay(date:Date) {
  return [date.getFullYear(), String(date.getMonth()+1).padStart(2,'0'), String(date.getDate()).padStart(2,'0')].join('-')
}

export function shiftDay(day:string, n:number) {
  const d = new Date(day+'T12:00:00')
  d.setDate(d.getDate()+n)
  return localDay(d)
}

export function weekOf(day:string) {
  const start = new Date(day+'T12:00:00').getDay()
  return Array.from('日一二三四五六',(label,i)=>({label, day:shiftDay(day,i-start)}))
}

function ids(v:unknown):string[] {
  return Array.isArray(v)?[...new Set(v.filter((s):s is string=>typeof s==='string'))]:[]
}

export function readPreferences(value:unknown) {
  const v=(value && typeof value==='object'?value:{}) as Record<string,unknown>
  const visible=ids(v.sections).filter((s):s is Section=>sections.includes(s as Section))
  const items:PersonalItem[]=Array.isArray(v.items)?v.items.filter(t=>t&&
    ['id','title','day','time','link'].every(k=>typeof t[k]==='string')&&
    /^\d{4}-\d{2}-\d{2}$/.test(t.day)&&/^\d{2}:\d{2}$/.test(t.time)&&
    typeof t.done==='boolean'&&typeof t.important==='boolean'):[]
  return {
    favorites:ids(v.favorites),recent:ids(v.recent).slice(0,5),dark:v.dark===true,compact:v.compact===true,
    skin:v.skin===1||v.skin===2?Number(v.skin):0,sections:visible.length?visible:[...sections],
    pinned:Array.isArray(v.pinned)?ids(v.pinned).slice(0,8):undefined,items
  }
}

export function filterPages(pages:Page[], text:string) {
  const term=text.trim().toLowerCase()
  return pages.filter(p=>[p.name,p.product.name,p.product.product_name,p.instance_key].some(s=>s.toLowerCase().includes(term)))
}

export function arrangeProducts(available:Product[],current:string|undefined,limit:number) {
  const picked=available.slice(0,limit)
  const active=available.find(p=>p.instance_key===current)
  if(active && limit>0 && !picked.includes(active))picked[limit-1]=active
  return picked
}
