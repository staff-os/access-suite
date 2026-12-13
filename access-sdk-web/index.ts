export type Signal = 'access.dirty' | 'access.title' | 'access.open' | 'access.ready'
export function send(type:Signal, value?:string | boolean){
  const instance=location.pathname.split('/')[2]
  if(window.parent===window || !instance) return
  window.parent.postMessage({type,instance,value,dirty:type==='access.dirty' && value===true},location.origin)
}
export function trusted(event:MessageEvent, child:Window|null, instance:string) {
  return !!child && event.origin===location.origin && child===event.source && event.data?.instance===instance
}
export async function write(path:string,method:string,body:unknown) {
  const base='/p/'+location.pathname.split('/')[2]+'/'
  const url=new URL(path,location.href)
  if(url.origin!==location.origin || !url.pathname.startsWith(base))throw Error('不允许跨实例写入')
  const session=await fetch('/auth/session')
  if(!session.ok) throw Error('请重新登录')
  const {csrf}=await session.json()
  return fetch(url,{method,headers:{'X-Access-Csrf':csrf,'Content-Type':'application/json'},body:JSON.stringify(body)})
}
