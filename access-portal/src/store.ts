import {readPreferences} from './workbench'
import {defineStore} from 'pinia'
import {computed,ref} from 'vue'
import {ElMessage} from 'element-plus'
export interface Product {id:string;instance_key:string;product_key:string;name:string;entry:string;version:string;product_name:string}
export interface Menu {instance_key:string;name:string;path:string;code:string}
export type Preference = ReturnType<typeof readPreferences>
export interface Personal {site:string;admin:boolean;user:{username:string;display_name:string;email:string;id:string};revision:number;permissionsUntil:string|null;preferences:Partial<Preference>}
export const portal='/api/portal/v1/'
export const iam='/api/iam/v1/'
let csrf=''
export function login(reauth=false){
  const next='/portal/'+location.hash
  location.replace('/auth/login?next='+encodeURIComponent(next)+(reauth?'&reauth=true':''))
}
export async function request<T=any>(path:string, method='GET',data?:unknown):Promise<T>{
  const response=await fetch(path,{method,headers:{'X-Access-Csrf':csrf,...(data===undefined?{}:{'Content-Type':'application/json'})},body:data===undefined?undefined:JSON.stringify(data)})
  const raw=await response.text()
  const json=raw && response.headers.get('content-type')?.includes('json')?JSON.parse(raw):null
  if(!response.ok){
    if(response.status===401){login();throw Error('正在重新登录')}
    const msg=json?.message || ({403:'无操作权限',409:'数据重复或已变更',400:'请检查输入内容'} as Record<number,string>)[response.status] || '服务暂时不可用'
    throw Error(msg+' · '+(response.headers.get('X-Request-Id')||'').slice(0,8))
  }
  return json
}
export const useAccess=defineStore('access',()=>{
  const me=ref<Personal>(),products=ref<Product[]>([]),menus=ref<Menu[]>([])
  const prefs=ref<Preference>(readPreferences(null))
  const user=computed(()=>me.value?.user)
  let saveQueue=Promise.resolve()
  function save(){
    const data=JSON.parse(JSON.stringify(prefs.value))
    if(JSON.stringify(data).length>16000){ ElMessage.error('偏好空间不足，请清理已完成事项');return Promise.resolve(false) }
    const sent=saveQueue.then(()=>request(portal+'preferences','PUT',data)).then(()=>true).catch(e=>{ElMessage.error(e.message);return false})
    saveQueue=sent.then(()=>{})
    return sent
  }
  async function refresh(force=false){
    const next=await request<Personal>(portal+'me')
    if(me.value && next.user.id!==me.value.user.id){location.replace('/portal/');return}
    if(!force && me.value?.revision===next.revision && me.value?.permissionsUntil===next.permissionsUntil)return
    const [p,m]=await Promise.all([request<Product[]>(portal+'products'),request<Menu[]>(portal+'menus')])
    products.value=Array.isArray(p)?p:[]
    menus.value=Array.isArray(m)?m:[]
    if(!me.value)prefs.value=readPreferences(next.preferences)
    me.value=next
  }
  async function load(){
    csrf=(await request('/auth/session')).csrf
    await refresh(true)
  }
  async function logout(lock=false){
    await saveQueue
    await request('/auth/logout','POST')
    if(!lock)location.replace('/portal/?signed-out')
    else login(true)
  }
  return {me,products,menus,user,prefs,save,load,refresh,logout}
})
