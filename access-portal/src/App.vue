<script setup lang="ts">
import {computed,defineAsyncComponent,onMounted,ref,watch} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {Grid,SwitchButton,Setting,Search,ArrowDown,ArrowRight,Refresh,Close,Lock,User,Check,Expand,Fold,Bell,Files,Document,Monitor,List} from '@element-plus/icons-vue'
import WorkspaceHome from './WorkspaceHome.vue'
import {arrangeProducts,filterPages,localDay,resolvePages,type WorkTab as Tab} from './workbench'
import {trusted} from '../../access-sdk-web'
import {useAccess,login,request,type Product} from './store'
const Admin=defineAsyncComponent(()=>import('./Admin.vue'))
const store=useAccess()
const tabs=ref<Tab[]>([]),active=ref('home'),query=ref(''),popup=ref(''),prefs=ref(false),error=ref('')
const frames=new Map<string,HTMLIFrameElement>()
const signedOut=new URLSearchParams(location.search).has('signed-out')
const find=(key:string)=>store.products.find(p=>p.instance_key===key)
const current=computed(()=>tabs.value.find(t=>t.id===active.value))
const now=ref(new Date()),width=ref(innerWidth),drawer=ref(false)
const homeRef=ref<InstanceType<typeof WorkspaceHome>>()
const pages=computed(()=>resolvePages(store.products,store.menus))
const currentProduct=computed(()=>current.value&&find(current.value.instance))
const localPages=computed(()=>pages.value.filter(m=>m.instance_key===current.value?.instance))
const alerts=computed(()=>store.prefs.items.filter(t=>!t.done&&t.day<=localDay(now.value)).length+tabs.value.filter(t=>t.dirty).length)
const results=computed(()=>filterPages(pages.value,query.value))
const lastVisit=new Map<string,string>()
const showPanel=computed({get:()=>!!popup.value,set:v=>{if(!v)popup.value=''}})
const top=computed(()=>{
  const room=width.value-(store.me?.admin?96:0)
  const count=room<680?0:room<860?1:room<1150?2:Math.max(2,Math.floor((room-840)/145))
  return arrangeProducts(store.products,current.value?.instance,count)
})
function catalog(search=false){
  query.value=''
  popup.value=search?'搜索应用或菜单':'全部系统'
}
function focusSearch(){if(popup.value==='搜索应用或菜单')document.querySelector<HTMLInputElement>('.searchbox input')?.focus()}
function shortcut(e:KeyboardEvent){
  if(popup.value||prefs.value||drawer.value||document.querySelector('[role="dialog"][aria-modal="true"]:not([aria-hidden="true"])')?.getClientRects().length||e.isComposing||e.target instanceof HTMLElement&&e.target.closest('input,textarea,[contenteditable]'))return
  if(e.key==='/'||((e.metaKey||e.ctrlKey)&&e.key==='k')){e.preventDefault();catalog(true)}
}
function openPage(key:string){
  const m=pages.value.find(p=>p.key===key)
  if(m)open(m.product,m.path)
}
function switchProduct(p:Product){
  const list=pages.value.filter(m=>m.instance_key===p.instance_key)
  const target=list.find(m=>m.key===lastVisit.get(p.instance_key)&&tabs.value.some(t=>t.id===m.key))
    ??list.find(m=>m.path===p.entry)??list[0]
  if(target)open(p,target.path)
  else ElMessage.warning('该应用暂无授权页面')
}
function select(id:string){
  if(id==='admin'&&!store.me?.admin)return
  const tab=tabs.value.find(t=>t.id===id)
  if(tab)lastVisit.set(tab.instance,id)
  else if(id!=='home'&&id!=='admin')return
  popup.value='';drawer.value=false
  active.value=id
  const slug=id==='home'?'':id
  if(location.hash.slice(1)!==slug)history.pushState(null,'','/portal/'+(slug?'#'+slug:''))
}
function open(p:Product,path=p.entry){
  const menu=store.menus.find(m=>m.instance_key===p.instance_key && m.path===path)
  if(!menu){ElMessage.warning('该入口尚未授权');return}
  const id=p.instance_key+':'+menu.code
  if(!tabs.value.some(t=>t.id===id)){
    if(tabs.value.length>=8){ElMessage.info('最多保留 8 个页面，请先关闭一个');return}
    tabs.value.push({id,name:path===p.entry?p.name:menu.name,instance:p.instance_key,url:'/p/'+p.instance_key+path,dirty:false,generation:0})
  }
  select(id)
  store.prefs.recent=[p.instance_key,...store.prefs.recent.filter(i=>i!==p.instance_key)].slice(0,5)
  store.save()
}
function deep(){
  const slug=location.hash.slice(1)
  if(slug==='admin'&&store.me?.admin){select('admin');return}
  const menu=store.menus.find(m=>m.instance_key+':'+m.code===slug)
  const p=menu && find(menu.instance_key)
  if(p&&menu)open(p,menu.path)
  else select('home')
}
async function confirmDirty(list:Tab[]){
  if(!list.some(t=>t.dirty))return true
  return ElMessageBox.confirm('页面中有未保存的修改，继续会丢失这些内容。','确认离开',{confirmButtonText:'继续',cancelButtonText:'返回',type:'warning'}).then(()=>true).catch(()=>false)
}
async function closeTabs(list:Tab[]){
  if(!await confirmDirty(list))return
  tabs.value=tabs.value.filter(t=>!list.includes(t))
  if(!tabs.value.length)popup.value=''
  if(list.some(t=>t.id===active.value))select(tabs.value.at(-1)?.id||'home')
}
async function reloadTab(t:Tab){
  if(await confirmDirty([t])){t.generation++;t.dirty=false;popup.value=''}
}
async function profile(key:string){
  if(key==='tasks'){homeRef.value?.show('all');return}
  if(key==='prefs'){prefs.value=true;return}
  if(await confirmDirty(tabs.value))await store.logout(key==='lock')
}
function receive(event:MessageEvent){
  const t=tabs.value.find(v=>trusted(event,frames.get(v.id)?.contentWindow??null,v.instance))
  if(!t)return
  const {type,value,dirty}=event.data
  if(type==='access.dirty')t.dirty=dirty===true
  if(type==='access.title'&&typeof value==='string')t.name=value.slice(0,36)
  if(type==='access.open'&&typeof value==='string'&&find(t.instance))open(find(t.instance)!,value)
}
watch(()=>store.prefs.dark,v=>document.documentElement.classList.toggle('dark',v),{immediate:true})
watch(()=>store.prefs.skin,v=>document.documentElement.dataset.skin=String(v),{immediate:true})
async function sync(){
  await store.refresh()
  tabs.value=tabs.value.filter(t=>pages.value.some(m=>m.key===t.id&&'/p/'+m.instance_key+m.path===t.url))
  if(!tabs.value.length&&popup.value==='已打开页面')popup.value=''
  if((active.value==='admin'&&!store.me?.admin)||(!current.value&&!['admin','home'].includes(active.value)))select('home')
}
let last=Date.now(),reported=last,poll=0,syncing=false
async function pollAccess(){
  if(syncing||document.hidden)return
  syncing=true
  try{
    // 只在用户有实际操作后续期。后台轮询不会无限延长会话。
    if(last-reported>=60000){
      await request('/auth/session')
      reported=last
    }
    await sync()
    error.value=''
  } catch(e){
    error.value=(e as Error).message
  } finally {
    syncing=false
  }
}
onMounted(async()=>{
  if(signedOut)return
  try{
    await store.load()
    if(store.me?.site)document.title=store.me.site
    deep()
    window.addEventListener('resize',()=>{width.value=innerWidth;if(width.value>760)drawer.value=false})
    window.addEventListener('keydown',shortcut)
    window.addEventListener('hashchange',deep)
    window.addEventListener('message',receive)
    window.addEventListener('beforeunload',e=>{if(tabs.value.some(t=>t.dirty)){e.preventDefault();e.returnValue=true}})
    for(const ev of ['pointerdown','keydown','focus'])window.addEventListener(ev,()=>{last=Date.now()})
    poll=window.setInterval(()=>{
      if(Date.now()-last>1800000){clearInterval(poll);store.logout(true);return}
      now.value=new Date()
      void pollAccess()
    },5000)
  }catch(e){error.value=(e as Error).message}
})
</script>
<template>
<div class="center" v-if="signedOut||!store.me">
  <i class="brand-mark"></i><h2>{{error|| (signedOut?'已退出统一工作台':'正在进入工作台')}}</h2>
  <el-button v-if="signedOut||error" type="primary" @click="login(true)">重新登录</el-button>
</div>
<div class="layout" v-else :class="{compact:store.prefs.compact}">
<header class="mast">
  <button class="brand" @click="select('home')" :aria-label="store.me.site" :title="store.me.site"><i class="brand-mark" aria-hidden="true"></i><span>{{store.me.site}}<small>ACCESS SUITE</small></span></button>
  <nav aria-label="系统导航">
    <button class="portal-home" :aria-current="active==='home'?'page':undefined" :class="{here:active==='home'}" @click="select('home')">我的首页</button>
    <button class="product-nav" v-for="p in top" :key="p.id" :class="{here:current?.instance===p.instance_key}" :title="p.name" @click="switchProduct(p)"><span>{{p.name}}</span></button>
    <button v-if="store.me.admin" :aria-current="active==='admin'?'page':undefined" :class="{here:active==='admin'}" @click="select('admin')">平台管理</button>
    <button class="allSystems" @click="catalog()" aria-label="全部系统"><el-icon><Grid/></el-icon><span>全部系统</span></button>
  </nav>
  <div class="grow"></div>
  <button class="search-trigger" aria-label="搜索应用或菜单" @click="catalog(true)"><el-icon><Search/></el-icon><span>搜索应用或菜单</span><kbd>/</kbd></button>
  <button v-if="tabs.length" class="icon opened-btn" @click="popup='已打开页面'" aria-label="已打开页面" title="已打开页面"><el-icon><Files/></el-icon><b>{{tabs.length}}</b></button>
  <button class="icon remind" @click="homeRef?.alerts()" aria-label="工作提醒" title="工作提醒"><el-icon><Bell/></el-icon><b v-if="alerts">{{alerts}}</b></button>
  <el-dropdown @command="profile" trigger="click">
  <button class="account" aria-label="账户菜单"><b class="avatar">{{store.user?.display_name[0]}}</b><span>{{store.user?.display_name}}</span><el-icon><ArrowDown/></el-icon></button>
  <template #dropdown><el-dropdown-menu>
    <el-dropdown-item command="tasks" :icon="List">我的待办</el-dropdown-item>
    <el-dropdown-item command="prefs" :icon="User">个人与偏好</el-dropdown-item>
    <el-dropdown-item command="lock" :icon="Lock">锁定工作台</el-dropdown-item>
    <el-dropdown-item command="logout" divided :icon="SwitchButton">退出登录</el-dropdown-item>
  </el-dropdown-menu></template></el-dropdown>
</header>
<div v-if="error" role="status" class="warn">授权更新失败，正在重试 · {{error}}</div>
<Admin v-if="store.me.admin&&active==='admin'" @changed="sync"/>
<div v-show="active==='home'" class="homeWrap">
  <WorkspaceHome ref="homeRef" :pages="pages" :tabs="tabs" :now="now" @page="openPage" @product="switchProduct" @select="select" @catalog="catalog()" @admin="select('admin')"/>
</div>
<div class="workspace business" v-show="current">
  <aside v-if="currentProduct">
    <h2 :title="currentProduct.name"><el-icon><Monitor/></el-icon><span>{{currentProduct.name}}</span></h2>
    <button class="side sub" v-for="(m,i) in localPages" :key="m.key" :title="m.name" :aria-label="m.name" :class="{chosen:m.key===active}" @click="openPage(m.key)">
      <el-icon><component :is="i===0?Grid:Document"/></el-icon><span>{{m.name}}</span><i v-if="tabs.some(t=>t.id===m.key&&t.dirty)" class="dot"></i>
    </button>
    <button class="side fold" @click="store.prefs.compact=!store.prefs.compact;store.save()" :aria-label="store.prefs.compact?'展开侧栏':'折叠侧栏'">
      <el-icon><component :is="store.prefs.compact?Expand:Fold"/></el-icon><span>收起侧栏</span></button>
  </aside>
  <main>
    <button class="mobileTrigger" @click="drawer=true"><el-icon><Expand/></el-icon>{{currentProduct?.name}} · {{localPages.find(m=>m.key===active)?.name}}</button>
  <iframe v-for="t in tabs" v-show="t.id===active" :key="t.id+'-'+t.generation" :ref="(el:any)=>{if(el)frames.set(t.id,el);else frames.delete(t.id)}" :src="t.url" :title="t.name" allow="clipboard-read; clipboard-write; microphone"></iframe>
  </main>
</div>
<el-drawer v-model="drawer" direction="ltr" size="min(300px,86vw)" :title="currentProduct?.name" destroy-on-close>
  <button class="side sub" v-for="m in localPages" :key="m.key" :class="{chosen:m.key===active}" @click="openPage(m.key)"><el-icon><Document/></el-icon>{{m.name}}</button>
</el-drawer>
<el-dialog v-model="showPanel" width="560" :title="popup" destroy-on-close @opened="focusSearch">
  <template v-if="popup==='已打开页面'">
    <div class="tabs">
      <div v-for="t in tabs" :key="t.id" class="tab" :class="{selected:active===t.id}">
        <button @click="select(t.id)"><i v-if="t.dirty" class="dot"></i>{{t.name}}<small v-if="t.dirty">未保存</small></button>
        <button aria-label="刷新页面" @click="reloadTab(t)"><el-icon><Refresh/></el-icon></button>
        <button class="close" @click="closeTabs([t])" :aria-label="'关闭'+t.name"><el-icon><Close/></el-icon></button>
      </div>
    </div>
    <div class="batch"><el-button v-if="current" :disabled="tabs.length<2" @click="closeTabs(tabs.filter(t=>t.id!==active))">关闭其他页</el-button><el-button @click="closeTabs([...tabs])">关闭全部页面</el-button></div>
  </template>
  <template v-else>
  <label class="field-label" for="catalog-query">应用或菜单名称</label>
  <el-input id="catalog-query" class="searchbox" v-model="query" clearable placeholder="输入名称，按 Enter 打开首个结果" :prefix-icon="Search" size="large" @keydown.enter.prevent="results[0]&&openPage(results[0].key)"/>
    <div class="catalog-results">
      <button class="dialogRow" v-for="m in results" :key="m.key" @click="openPage(m.key)"><el-icon><Document/></el-icon><span>{{m.name}}<small>{{m.product.name}} · {{m.instance_key}}</small></span><el-icon><ArrowRight/></el-icon></button>
      <button v-if="store.me.admin&&'平台管理'.includes(query.trim())" class="dialogRow" @click="select('admin')"><el-icon><Setting/></el-icon>平台管理</button>
      <p v-else-if="!results.length">{{query?'没有匹配的页面':'暂无授权页面，请联系管理员。'}}</p>
    </div>
  </template>
</el-dialog>
<el-dialog v-model="prefs" title="个人与偏好" width="400" @closed="store.save()">
 <div class="profileSummary"><b class="avatar">{{store.user?.display_name[0]}}</b><div><h3>{{store.user?.display_name}}</h3><p>{{store.user?.username}} · {{store.user?.email||'未设置邮箱'}}</p></div></div>
 <div class="sectiontitle preference-row"><div><label id="dark-label">深色模式</label><small>使用深色背景，减少屏幕亮度</small></div><el-switch v-model="store.prefs.dark" aria-labelledby="dark-label"/></div>
 <div class="sectiontitle preference-row"><div><label id="compact-label">收起侧栏</label><small>为应用内容留出更多空间</small></div><el-switch v-model="store.prefs.compact" aria-labelledby="compact-label"/></div>
 <template #footer><el-button type="primary" :icon="Check" @click="prefs=false">完成</el-button></template>
</el-dialog>
</div>
</template>
