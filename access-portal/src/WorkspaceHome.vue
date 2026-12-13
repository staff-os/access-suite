<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft,ArrowRight,ArrowDown,ArrowUp,TopRight,Calendar,Setting,Edit,Plus,Star,StarFilled,Clock,Check,Files,Flag,Grid,DataAnalysis,Cpu,Collection,Monitor,FolderOpened,Bell,Picture,Delete,Document } from '@element-plus/icons-vue'
import { useAccess,type Product } from './store'
import { homePages, localDay, shiftDay, weekOf, sectionNames, sections, themes, type PersonalItem, type Page, type Section, type WorkTab } from './workbench'

const props=defineProps<{pages:Page[];tabs:WorkTab[];now:Date}>()
const emit=defineEmits<{page:[key:string];product:[p:Product];select:[id:string];catalog:[];admin:[]}>()
const store=useAccess()
const menus=computed(()=>new Map(props.pages.map(p=>[p.key,p])))
const today=computed(()=>localDay(props.now))
const day=ref(today.value)
watch(today,(next,prev)=>{if(day.value===prev)day.value=next})
const week=computed(()=>weekOf(day.value))
const greeting=computed(()=>{const h=props.now.getHours();return h<6||h>=18?'晚上好':h<12?'上午好':'下午好'})
const items=computed(()=>[...store.prefs.items].sort((a,b)=>(a.day+a.time).localeCompare(b.day+b.time)))
const pending=computed(()=>items.value.filter(t=>!t.done))
const done=computed(()=>items.value.filter(t=>t.done))
const due=computed(()=>pending.value.filter(t=>t.day<=today.value))
const schedule=computed(()=>items.value.filter(t=>t.day===day.value))
const latest=computed(()=>store.prefs.recent.map(k=>store.products.find(p=>p.instance_key===k)).filter((p):p is Product=>!!p))
const pinned=computed(()=>homePages(props.pages,store.prefs.pinned))
const saved=computed(()=>store.products.filter(starred))
const appTab=ref(0),taskTab=ref(0),expanded=ref(false)
const products=computed(()=>[store.products,saved.value,latest.value][appTab.value])
const rows=computed(()=>[pending.value,due.value,done.value][taskTab.value])
const notice=computed(()=>props.tabs.find(t=>t.dirty)??[...props.tabs].reverse().find(t=>t.instance===latest.value[0]?.instance_key)??props.tabs.at(-1))
const focus=computed(()=>latest.value[0]??store.products[0])
const mode=ref(''),edit=ref<PersonalItem>(),busy=ref(false),draftSkin=ref(0)
const editedSections=ref<Section[]>([]),enabled=ref<Section[]>([]),links=ref<string[]>([])
const openDialog=computed({get:()=>!!mode.value,set:v=>{if(!v)mode.value=''}})
const titles:Record<string,string>={skin:'工作台外观',layout:'首页设置',pages:'编辑常用页面',item:'个人事项',all:'我的待办',alerts:'工作提醒'}
const icons=[Cpu,DataAnalysis,Files,Collection,Grid,Document,Monitor,FolderOpened]
const blocks=computed(()=>{
  const order=[...store.prefs.sections]
  const result=order.map(id=>({id,pair:false}))
  // 只对相邻且宽度互补的区块并排展示，定制顺序后不会产生空列。
  for(let i=0;i<order.length-1;i++){
    const a=order[i],b=order[i+1]
    if([[a,b],[b,a]].some(([left,right])=>['tasks','apps'].includes(left)&&right==='plan'||left==='pages'&&right==='focus')){
      result[i].pair=result[i+1].pair=true;i++
    }
  }
  return result
})
function pageLabel(m:Page){
  return props.pages.some(p=>p.key!==m.key&&p.name===m.name)?m.product.name+' · '+m.name:m.name
}
function starred(p:Product){return store.prefs.favorites.includes(p.instance_key)}
function favorite(p:Product){
  const key=p.instance_key
  store.prefs.favorites=starred(p)?store.prefs.favorites.filter(k=>k!==key):[key,...store.prefs.favorites]
  void store.save()
}
function show(name:string){
  if(name==='skin')draftSkin.value=store.prefs.skin
  if(name==='pages')links.value=pinned.value.map(m=>m.key)
  if(name==='layout'){
    enabled.value=[...store.prefs.sections]
    editedSections.value=[...enabled.value,...sections.filter(s=>!enabled.value.includes(s))]
  }
  mode.value=name
}
function alerts(){show('alerts')}
defineExpose({alerts,show})
function move(i:number,delta:number){
  const [s]=editedSections.value.splice(i,1)
  editedSections.value.splice(i+delta,0,s)
}
function start(item?:PersonalItem,date=today.value){
  edit.value=item?{...item}:{id:'',title:'',day:date,time:'09:00',link:'',done:false,important:false}
  show('item')
}
function visit(t:PersonalItem){
  if(t.link&&menus.value.has(t.link)){mode.value='';emit('page',t.link)}
  else start(t)
}
function changeItems(t:PersonalItem,remove=false){
  const remaining=store.prefs.items.filter(v=>v.id!==t.id)
  return remove?remaining:[...remaining,{...t,id:t.id||crypto.getRandomValues(new Uint32Array(4)).join('-'),title:t.title.trim()}]
}
async function persist(patch:Partial<typeof store.prefs>){
  if(busy.value)return
  busy.value=true
  const before={...store.prefs}
  Object.assign(store.prefs,patch)
  try{
    if(await store.save()){mode.value='';return}
    for(const key of Object.keys(patch))Object.assign(store.prefs,{[key]:before[key as keyof typeof before]})
  }finally{busy.value=false}
}
async function toggle(t:PersonalItem){await persist({items:changeItems({...t,done:!t.done})})}
async function erase(t:PersonalItem){
  if(await ElMessageBox.confirm('删除后将同时从日程和待办中移除。','删除个人事项',{confirmButtonText:'删除',cancelButtonText:'取消'}).then(()=>true).catch(()=>false)){
    await persist({items:changeItems(t,true)})
  }
}
function apply(){
  if(mode.value==='skin')return persist({skin:draftSkin.value})
  if(mode.value==='layout'){
    const selected=editedSections.value.filter(s=>enabled.value.includes(s))
    if(!selected.length)return ElMessage.warning('至少保留一个区块')
    return persist({sections:selected})
  }
  if(mode.value==='pages')return persist({pinned:links.value})
  const t=edit.value
  if(mode.value==='item'&&t){
    if(!t.title.trim()||!t.day||!t.time)return ElMessage.warning('请填写事项、日期和时间')
    if(t.link&&!menus.value.has(t.link))return ElMessage.warning('关联页面已不可用，请清除或重新选择')
    taskTab.value=t.done?2:0
    day.value=t.day
    return persist({items:changeItems(t)})
  }
}
function resume(){
  if(notice.value)emit('select',notice.value.id)
  else if(focus.value)emit('product',focus.value)
  else if(store.me?.admin)emit('admin')
  else emit('catalog')
}
const activeMenu=computed(()=>props.tabs.filter(t=>t.dirty))
</script>
<template>
<div class="home">
 <div class="canvas">
  <div class="salute">
   <div class="welcomeCopy">
    <div class="eyebrow">我的工作空间</div>
    <h1>{{greeting}}，{{store.user?.display_name}}</h1>
    <button class="brief" @click="show('all')"><span>还有 <b>{{pending.length}}</b> 项待办，今天有 <b>{{items.filter(t=>t.day===today).length}}</b> 项日程</span><el-icon><TopRight/></el-icon></button>
   </div>
   <div class="welcomeSide">
    <div class="dateline">{{now.toLocaleDateString('zh-CN',{year:'numeric',month:'long',day:'numeric'})}} · 星期{{'日一二三四五六'[now.getDay()]}}</div>
    <div class="welcomeActions">
     <button @click="show('skin')" aria-label="切换外观"><el-icon><Picture/></el-icon><span>外观</span></button>
     <button @click="show('layout')" aria-label="首页设置"><el-icon><Setting/></el-icon><span>首页设置</span></button>
     <button class="primary-action" @click="start()"><el-icon><Plus/></el-icon><span>新增事项</span></button>
    </div>
   </div>
  </div>
  <div class="homeGrid">
   <section v-for="{id,pair} in blocks" :key="id" class="zone" :class="['zone-'+id,{pair}]">
    <div class="zoneHead">
     <h2>{{id==='focus'&&!notice&&!latest.length?'工作台入口':sectionNames[id]}}</h2>
     <button class="zoneConfig" @click="show('layout')" :aria-label="sectionNames[id]+'布局'"><el-icon><ArrowDown/></el-icon></button>
     <div class="ztools" v-if="id==='tasks'">
      <button @click="show('all')">查看全部 <el-icon><TopRight/></el-icon></button>
     </div>
     <div class="ztools" v-if="id==='plan'">
      <span>{{new Date(day+'T12:00:00').toLocaleDateString('zh-CN',{year:'numeric',month:'long'})}}</span>
      <button @click="day=today" class="accent">今天</button>
      <button aria-label="上一周" @click="day=shiftDay(day,-7)"><el-icon><ArrowLeft/></el-icon></button>
      <button aria-label="下一周" @click="day=shiftDay(day,7)"><el-icon><ArrowRight/></el-icon></button>
     </div>
     <div class="ztools" v-if="id==='apps'"><button @click="emit('catalog')">全部系统 <el-icon><Grid/></el-icon></button></div>
     <div class="ztools" v-if="id==='pages'"><button @click="show('pages')"><el-icon><Edit/></el-icon>编辑</button></div>
    </div>
    <template v-if="id==='tasks'">
     <div class="queueNav">
      <button v-for="(label,i) in ['任务','到期提醒','已完成']" :key="label" :aria-pressed="taskTab===i" :class="{on:taskTab===i}" @click="taskTab=i;expanded=false">{{label}} <b>{{[pending,due,done][i].length}}</b></button>
     </div>
     <div class="workRows">
      <div v-for="t in rows.slice(0,expanded?rows.length:4)" :key="t.id" class="workRow">
       <button class="taskMain" @click="visit(t)">
        <i class="workIcon" :class="{urgent:t.important}"><el-icon><component :is="t.done?Check:t.important?Flag:Files"/></el-icon></i>
        <span><strong>{{t.title}}</strong><small>{{menus.get(t.link)?.product.name|| (t.link?'关联页面不可用':'个人事项')}} · {{t.day.slice(5)}} {{t.time}}</small></span>
       </button>
       <button @click="start(t)" class="tinyEdit" :aria-label="'编辑'+t.title"><el-icon><Edit/></el-icon></button>
       <button @click="toggle(t)" :disabled="busy" class="doTask">{{t.done?'恢复':'完成'}}</button>
      </div>
      <button class="expandAll" v-if="rows.length>4" @click="expanded=!expanded">{{expanded?'收起':'展开其余 '+(rows.length-4)+' 项'}}</button>
      <div class="zero" v-if="!rows.length"><el-icon><component :is="taskTab===1?Bell:Check"/></el-icon>
       <b>{{['暂无待处理任务','暂无到期提醒','暂无已完成事项'][taskTab]}}</b>
       <button @click="start()" class="accent"><el-icon><Plus/></el-icon>添加个人事项</button>
      </div>
     </div>
    </template>
    <template v-if="id==='plan'">
     <div class="workWeek">
      <button v-for="d in week" :key="d.day" :class="{hasEvent:items.some(t=>t.day===d.day)}" :aria-label="d.day" :aria-pressed="d.day===day" @click="day=d.day">
       <span>{{d.label}}</span><strong>{{Number(d.day.slice(-2))}}</strong>
      </button>
     </div>
     <div class="schedule">
      <button v-for="t in schedule" :key="t.id" :class="{finished:t.done,important:t.important}" @click="start(t)">
       <time>{{t.time}}</time><span><strong>{{t.title}}</strong><small>{{t.done?'已完成':menus.get(t.link)?.name||(t.link?'关联页面不可用':'个人事项')}}</small></span><el-icon><ArrowRight/></el-icon>
      </button>
      <div v-if="!schedule.length" class="freeTime">{{day===today?'今天':day.slice(5)}}暂无日程安排</div>
     </div>
     <button class="planAdd" @click="start(undefined,day)"><el-icon><Plus/></el-icon>添加日程</button>
    </template>
    <template v-if="id==='apps'">
     <div class="queueNav"><button v-for="(label,i) in ['全部','已收藏','最近使用']" :key="label" :aria-pressed="appTab===i" :class="{on:appTab===i}" @click="appTab=i">{{label}} <b>{{[store.products,saved,latest][i].length}}</b></button></div>
     <div class="workRows cards">
      <div v-for="(p,i) in products" class="workRow" :key="p.instance_key">
       <button class="taskMain cardmain" @click="emit('product',p)">
        <i class="workIcon" :class="'tone'+i%4"><el-icon><component :is="p.product_key==='studio'?Cpu:p.product_key==='example'?DataAnalysis:Monitor"/></el-icon></i>
        <span><strong>{{p.name}}</strong><small>{{p.instance_key}}　·　v{{p.version}}</small></span>
       </button>
       <button :aria-label="starred(p)?'取消收藏':'收藏'" :aria-pressed="starred(p)" :class="['star',{gold:starred(p)}]" @click="favorite(p)"><el-icon><component :is="starred(p)?StarFilled:Star"/></el-icon></button>
       <div class="appCardFooter"><span class="pageCount">{{pages.filter(m=>m.instance_key===p.instance_key).length}} 个授权页面</span><button class="doTask" @click="emit('product',p)">进入应用 <el-icon><ArrowRight/></el-icon></button></div>
      </div>
      <div class="zero" v-if="!products.length"><el-icon><Grid/></el-icon>
       <b>{{['暂无产品授权','还没有收藏','暂无访问记录'][appTab]}}</b>
       <button v-if="appTab" @click="appTab=0" class="accent">查看全部应用</button>
       <button v-else-if="store.me?.admin" @click="emit('admin')" class="accent">进入平台管理</button>
       <span v-else>请联系管理员申请访问权限</span>
      </div>
     </div>
    </template>
    <div v-if="id==='pages'" class="pageShelf">
     <button v-for="(m,i) in pinned" :key="m.key" :title="pageLabel(m)" @click="emit('page',m.key)">
      <i class="shortcutIcon" :class="'shade'+i%6"><el-icon><component :is="icons[i]"/></el-icon></i>
      <b>{{m.name}}</b><small>{{m.product.name}}</small>
     </button>
     <button v-if="!pinned.length" class="addPage" @click="store.products.length?show('pages'):emit('catalog')"><el-icon><Plus/></el-icon>{{store.products.length?'添加常用页面':'查看全部系统'}}</button>
    </div>
    <button class="cover" v-if="id==='focus'" @click="resume">
     <small>{{notice?.dirty?'有未保存的修改':notice?'已打开的页面':latest.length?'最近使用':focus?'已授权应用':store.me?.site}}</small>
     <strong>{{notice?.name||focus?.name||(store.me?.admin?'平台管理':'查看全部系统')}} <el-icon><TopRight/></el-icon></strong>
    </button>
    <div class="metrics" v-if="id==='metrics'">
     <button @click="emit('catalog')"><span>授权应用</span><b>{{store.products.length}}</b></button>
     <button @click="show('pages')"><span>可用菜单</span><b>{{pages.length}}</b></button>
     <button @click="taskTab=0;show('all')"><span>待处理事项</span><b>{{pending.length}}</b></button>
     <button @click="taskTab=2;show('all')"><span>已完成事项</span><b>{{done.length}}</b></button>
    </div>
   </section>
  </div>
 </div>
</div>
<el-dialog append-to-body v-model="openDialog" :title="titles[mode]" width="510" :close-on-click-modal="false" destroy-on-close>
 <div v-if="mode==='skin'" class="looks">
  <button v-for="(name,i) in themes" :key="i" :aria-pressed="i===draftSkin" @click="draftSkin=i">
   <span :class="'swatch art'+i"></span>{{name}}<el-icon v-if="i===draftSkin"><Check/></el-icon>
  </button>
 </div>
 <template v-if="mode==='layout'">
  <p>选择首页区块，使用箭头调整顺序。</p>
  <div v-for="(s,i) in editedSections" :key="s" class="layoutRow">
   <el-checkbox :model-value="enabled.includes(s)" @change="enabled=enabled.includes(s)?enabled.filter(k=>k!==s):[...enabled,s]">{{sectionNames[s]}}</el-checkbox>
   <button :disabled="!i" :aria-label="'上移'+sectionNames[s]" @click="move(i,-1)"><el-icon><ArrowUp/></el-icon></button>
   <button :disabled="i===editedSections.length-1" :aria-label="'下移'+sectionNames[s]" @click="move(i,1)"><el-icon><ArrowDown/></el-icon></button>
  </div>
 </template>
 <template v-if="mode==='pages'">
  <p v-if="pages.length">最多选择 8 个页面，按勾选顺序排列。</p>
  <el-checkbox-group v-model="links" :max="8" class="pageOptions"><el-checkbox v-for="m in pages" :key="m.key" :value="m.key">{{m.product.name}} · {{m.name}}</el-checkbox></el-checkbox-group>
  <p v-if="!pages.length">暂无获授权的业务页面</p>
 </template>
 <el-form v-if="mode==='item'&&edit" label-position="top" @submit.prevent="apply">
  <el-form-item label="事项名称" required><el-input v-model="edit.title" maxlength="64" placeholder="填写个人待办" show-word-limit/></el-form-item>
  <div class="timing"><el-form-item label="日期"><el-input type="date" v-model="edit.day"/></el-form-item><el-form-item label="时间"><el-input type="time" v-model="edit.time"/></el-form-item></div>
  <el-form-item label="关联业务页面"><el-select v-model="edit.link" clearable filterable placeholder="可选，点击事项直达页面" @clear="edit.link=''"><el-option v-for="m in pages" :key="m.key" :value="m.key" :label="m.product.name+' · '+m.name"/></el-select></el-form-item>
  <el-checkbox v-model="edit.important">标为重要</el-checkbox><el-checkbox v-model="edit.done">已完成</el-checkbox>
  <p class="formHint">仅保存在个人工作台，完成事项不会提交业务审批。</p>
 </el-form>
 <template v-if="mode==='all'||mode==='alerts'">
  <div class="queueNav" v-if="mode==='all'"><button v-for="(s,i) in ['任务','到期提醒','已完成']" :class="{on:i===taskTab}" @click="taskTab=i">{{s}}</button></div>
  <template v-if="mode==='alerts'">
   <button class="dialogRow" v-for="t in activeMenu" :key="t.id" @click="mode='';emit('select',t.id)"><el-icon><Edit/></el-icon>{{t.name}} · 未保存</button>
   <p v-if="store.me?.permissionsUntil">最近一项授权将于 {{new Date(store.me.permissionsUntil).toLocaleString()}} 到期</p>
  </template>
  <button class="dialogRow" v-for="t in mode==='all'?rows:due" :key="t.id" @click="start(t)"><el-icon><Clock/></el-icon><span>{{t.title}}<small>{{t.day}}　{{t.time}}</small></span><el-icon><ArrowRight/></el-icon></button>
  <p v-if="mode==='all'?!rows.length:!due.length&&!activeMenu.length&&!store.me?.permissionsUntil">暂无{{mode==='all'?'事项':'工作提醒'}}</p>
 </template>
 <template #footer>
  <el-button type="danger" text v-if="mode==='item'&&edit?.id" @click="erase(edit)" :icon="Delete" style="float:left">删除</el-button>
  <el-button v-if="mode==='layout'" text style="float:left" @click="editedSections=[...sections];enabled=[...sections]">恢复默认</el-button>
  <el-button @click="mode=''">{{mode==='all'||mode==='alerts'?'关闭':'取消'}}</el-button>
  <el-button v-if="mode==='all'||mode==='alerts'" type="primary" @click="start()">新增事项</el-button>
  <el-button v-else type="primary" @click="apply" :loading="busy">{{mode==='item'?'保存':'应用'}}</el-button>
 </template>
</el-dialog>
</template>
