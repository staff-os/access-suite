<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {User,OfficeBuilding,Connection,Key,CircleCheck,Monitor,Guide,Document,Timer,Plus,Refresh,Search,Upload} from '@element-plus/icons-vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {request,iam,useAccess} from './store'
const emit=defineEmits(['changed'])
const store=useAccess()
type Row=Record<string,any>
type Column=[string,string,number?]
const pages:Record<string,{name:string;icon:any;cols:Column[];add?:string}>={
  users:{name:'人员管理',icon:User,add:'新增人员',cols:[['display_name','姓名'],['username','账号'],['state','状态',100],['orgs','所属组织'],['groups','群组'],['email','邮箱',190]]},
  orgs:{name:'组织架构',icon:OfficeBuilding,add:'新增组织',cols:[['name','组织名称'],['parent_id','上级组织'],['members','直接成员数']]},
  groups:{name:'用户群组',icon:Connection,add:'新增群组',cols:[['name','群组名称'],['members','成员数']]},
  roles:{name:'角色管理',icon:Key,add:'新建角色',cols:[['name','角色名称'],['code','标识'],['product_name','所属产品'],['actions','操作权限',290]]},
  bindings:{name:'实例授权',icon:CircleCheck,add:'新增授权',cols:[['subject_name','授权对象'],['subject_type','类型',90],['instance_name','作用范围'],['role_name','角色'],['valid_until','到期时间',180]]},
  instances:{name:'产品实例',icon:Monitor,add:'发布定义',cols:[['name','实例名称',170],['instance_key','标识'],['version','版本'],['upstream','内部入口',210],['enabled','状态',90]]},
  routes:{name:'接口权限',icon:Guide,cols:[['instance_key','实例'],['method','方法',96],['path','接口路径',340],['required_action','需要操作',215]]},
  sessions:{name:'在线会话',icon:Timer,cols:[['display_name','姓名'],['username','账号'],['started_at','开始时间',184],['last_seen','最近活动',184]]},
  audits:{name:'审计记录',icon:Document,cols:[['created_at','时间',180],['display_name','操作人'],['instance_key','实例'],['action','动作',170],['result','结果',82],['reason','详情',250],['request_id','请求编号',290]]}
}
const page=ref('users'),rows=ref<Record<string,Row[]>>({}),search=ref(''),loading=ref(false),saving=ref(false)
const title=ref(''),mode=ref(''),form=ref<Row>({}),preview=ref<Row>(),dialog=ref(false),problem=ref('')
const conf=computed(()=>pages[page.value])
const groups=[
  {name:'身份与组织',keys:['users','orgs','groups']},
  {name:'应用与权限',keys:['instances','roles','bindings','routes']},
  {name:'安全与审计',keys:['sessions','audits']}
]
const descriptions:Record<string,string>={
  users:'管理平台账号、组织归属与登录状态。',orgs:'维护组织层级，明确人员归属。',groups:'将协作人员归入群组，统一管理访问范围。',
  roles:'按产品定义角色与操作权限。',bindings:'为人员、组织或群组分配产品实例访问权限。',instances:'查看接入产品，管理实例状态和定义版本。',
  routes:'查看接口与操作权限的对应关系。',sessions:'查看当前会话，必要时终止账号访问。',audits:'追溯平台操作、授权结果与请求记录。'
}
const currentPage=ref(1),pageSize=20,loadProblem=ref('')
let loadSequence=0
const arr=(s?:string):string[]=>s?.split(',').filter(Boolean)||[]
const actions:Record<string,string>={'platform.admin':'管理平台','example.enter':'进入报表','example.report.read':'查看报表','example.report.edit':'编辑报表','example.report.export':'导出报表','studio.enter':'进入工作台','studio.agent.read':'查看智能体','studio.agent.create':'创建智能体','studio.agent.edit':'编辑智能体','studio.agent.debug':'调试智能体','studio.agent.publish':'发布智能体','studio.agent.delete':'删除智能体','studio.agent.grant':'对象授权'}
const labels:Record<string,string>={ACTIVE:'正常',PENDING:'待同步',FAILED:'失败',DISABLED:'停用',ALLOW:'允许',DENY:'拒绝',USER:'人员',ORG:'组织',GROUP:'群组'}
const lookup=(type:string,id:string)=>rows.value[type]?.find(x=>x.id===id)?.name||'—'
function show(row:Row,k:string):string{
  const v=row[k]
  if(k==='members')return String(rows.value.users?.filter(u=>arr(u[page.value]).includes(row.id)).length||0)
  if(k==='groups'||k==='orgs')return arr(v).map(id=>lookup(k,id)).join('、')||'—'
  if(k==='actions')return arr(v).map(a=>actions[a]||a).join('、')
  if(k==='parent_id')return lookup('orgs',v)
  if(k==='enabled')return v?'启用':'停用'
  if(k==='valid_until'&&!v)return '长期有效'
  if(k==='instance_name'&&!v||k==='product_name'&&!v)return '平台'
  if(k==='display_name'&&!v)return row.actor||'—'
  if(k.endsWith('_at')||k==='last_seen'||k==='valid_until')return new Date(v).toLocaleString('zh-CN',{hour12:false})
  return labels[v]||String(v??'—')
}
const filtered=computed(()=>(rows.value[page.value]||[]).filter(r=>conf.value.cols.some(([k])=>show(r,k).toLowerCase().includes(search.value.toLowerCase()))))
const visibleRows=computed(()=>filtered.value.slice((currentPage.value-1)*pageSize,currentPage.value*pageSize))
watch(search,()=>{currentPage.value=1})
watch(()=>filtered.value.length,n=>{currentPage.value=Math.min(currentPage.value,Math.max(1,Math.ceil(n/pageSize)))})
function statusType(value:string):'success'|'danger'|'warning'|'info'{
  if(['正常','启用','允许'].includes(value))return 'success'
  if(['失败','拒绝'].includes(value))return 'danger'
  return value==='待同步'?'warning':'info'
}
const master=computed(()=>[...new Map((rows.value.instances||[]).map(p=>[p.product_id,p])).values()])
const permissions=computed(()=>[...new Set((rows.value.instances||[]).filter(i=>i.product_id===form.value.productId).flatMap(i=>arr(i.actions)))])
const subjects=computed(()=>rows.value[({USER:'users',GROUP:'groups',ORG:'orgs'} as Row)[form.value.subjectType]]?.filter(x=>!x.state||x.state==='ACTIVE')||[])
const roles=computed(()=>rows.value.roles?.filter(r=>!r.builtin&&r.product_id===rows.value.instances?.find(p=>p.id===form.value.instanceId)?.product_id)||[])
async function load(){
  const sequence=++loadSequence
  loading.value=true;loadProblem.value=''
  try{
    const kinds=new Set(['users','orgs','groups','instances','roles',page.value])
    const data=await Promise.all([...kinds].map(async k=>[k,await request(iam+k)] as const))
    if(sequence===loadSequence)for(const [k,list] of data)rows.value[k]=list
  }catch(e){if(sequence===loadSequence)loadProblem.value=(e as Error).message}
  finally{if(sequence===loadSequence)loading.value=false}
}
watch(page,()=>{search.value='';currentPage.value=1;load()})
onMounted(load)
function edit(row:Row={},special=''){
  preview.value=undefined
  problem.value=''
  title.value=({password:'重置密码',retry:'重试同步',batch:'批量导入人员'} as Row)[special]||(row.id?'编辑记录':conf.value.add)
  mode.value=special||page.value
  form.value={id:row.id,username:row.username,displayName:row.display_name,email:row.email,password:'',enabled:row.state!=='DISABLED',
    orgs:arr(row.orgs),groups:arr(row.groups),name:row.name,code:row.code,productId:row.product_id,actions:arr(row.actions),
    subjectType:'USER',parentId:row.parent_id||null,raw:''}
  dialog.value=true
}
async function done(){
  dialog.value=false;form.value={}
  await load()
  emit('changed')
}
async function save(){
  saving.value=true;problem.value=''
  const f=form.value
  try{
    if(mode.value==='batch'){
      const data=JSON.parse(f.raw)
      if(!Array.isArray(data)||!data.length||data.length>100)throw Error('请输入 1 到 100 条人员记录')
      for(const u of data)if(!u.username||!u.displayName||!u.email||u.password?.length<12||!u.password)throw Error('请检查姓名、账号、邮箱与初始密码')
      const rejects=[]
      for(const u of data){try{await request(iam+'users','POST',u)}catch{rejects.push(u)}}
      if(rejects.length){f.raw=JSON.stringify(rejects,null,2);await load();throw Error('已保存 '+(data.length-rejects.length)+' 人，以下 '+rejects.length+' 条未成功，请检查人员列表后处理。')}
    }else if(mode.value==='instances'){
      const bundle=JSON.parse(f.raw)
      if(!preview.value){preview.value=await request(iam+'releases/preview','POST',bundle);return}
      await request(iam+'releases/apply','POST',{...bundle,revision:preview.value.revision})
    }else if(['retry','password'].includes(mode.value)){
      await request(iam+'users/'+f.id+'/'+mode.value,'POST',{password:f.password})
    }else{
      const change=f.id&&mode.value!=='roles'
      if(mode.value==='users'&&!f.id&&f.password.length<12)throw Error('初始密码至少 12 位')
      if(mode.value==='roles'&&!f.actions.length)throw Error('至少选择一项操作')
      if(mode.value==='bindings'&&(!f.roleId||!f.subjectId))throw Error('请选择授权对象和角色')
      await request(iam+mode.value+(change?'/'+f.id:''),change?'PUT':'POST',f)
    }
    await done()
  }catch(e){problem.value=e instanceof SyntaxError?'文件不是有效的 JSON':(e as Error).message}
  finally{saving.value=false}
}
async function remove(r:Row){
  const question=page.value==='sessions'?'该账号的所有会话都将下线。':page.value==='bindings'?'确定撤销该条授权？':'确定删除这条记录？'
  if(!await ElMessageBox.confirm(question,'确认操作',{confirmButtonText:'确定',cancelButtonText:'取消'}).then(()=>true).catch(()=>false))return
  await request(iam+page.value+'/'+r.id,'DELETE')
  await done()
}
async function toggle(row:Row){
  if(!await ElMessageBox.confirm('确定'+(row.enabled?'停用':'启用')+'「'+row.name+'」？','实例状态',{confirmButtonText:'确定',cancelButtonText:'取消'}).then(()=>true).catch(()=>false))return
  await request(iam+'instances/'+row.id,'PATCH',{enabled:!row.enabled})
  await done()
}
async function file(e:Event){
  const f=(e.target as HTMLInputElement).files?.[0]
  if(f){if(f.size>512000)throw Error('文件需小于 500 KB');form.value.raw=await f.text();preview.value=undefined}
}
</script>
<template>
<div class="workspace admin-wrap">
<aside aria-label="平台管理导航">
 <div class="admin-nav-title">平台管理</div>
 <div class="nav-group" v-for="group in groups" :key="group.name"><p>{{group.name}}</p>
  <button v-for="key in group.keys" :key="key" class="side" :class="{chosen:page===key}" :aria-current="page===key?'page':undefined" @click="page=key"><el-icon><component :is="pages[key].icon"/></el-icon><span>{{pages[key].name}}</span></button>
 </div>
 <div class="nav-caption">统一管理人员、应用与访问权限</div>
</aside>
<div class="admin-mobile-nav"><label for="admin-section">管理模块</label><el-select id="admin-section" v-model="page" aria-label="管理模块"><el-option-group v-for="group in groups" :key="group.name" :label="group.name"><el-option v-for="key in group.keys" :key="key" :label="pages[key].name" :value="key"/></el-option-group></el-select></div>
<section class="admin">
<div class="admin-head"><div><span class="eyebrow">平台管理 / {{groups.find(g=>g.keys.includes(page))?.name}}</span><h1>{{conf.name}}</h1><p>{{descriptions[page]}}</p></div><div class="toolbar">
<el-button aria-label="刷新数据" :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
<el-button v-if="page==='users'" :icon="Upload" @click="edit({},'batch')">导入</el-button>
<el-button v-if="conf.add" type="primary" :icon="Plus" @click="edit()">{{conf.add}}</el-button>
</div></div>
<el-alert v-if="loadProblem" class="load-error" title="数据加载失败" type="error" :closable="false" show-icon><p>{{loadProblem}}。请点击刷新重试；已有列表可能不是最新数据。</p></el-alert>
<div class="panel">
<div class="list-toolbar"><div><strong>{{conf.name}}列表</strong><small>{{filtered.length}} 条记录</small></div><div class="table-search"><label class="field-label" for="admin-search">搜索当前列表</label><el-input id="admin-search" v-model="search" clearable :prefix-icon="Search" placeholder="输入名称、标识或其他字段"/></div></div>
<el-table :data="visibleRows" v-loading="loading" element-loading-text="正在加载数据" empty-text="暂无记录" max-height="calc(100dvh - 350px)" style="width:100%">
<template #empty><div class="table-empty"><strong>{{loadProblem?'暂时无法加载':search?'没有匹配的记录':'暂无记录'}}</strong><span>{{loadProblem?'请刷新后重试':search?'试试其他关键词，或清空搜索条件':'记录会在创建或同步后显示在这里'}}</span><el-button v-if="search" text type="primary" @click="search=''">清空搜索</el-button></div></template>
<el-table-column v-for="[k,label,w] in conf.cols" :key="k" :label="label" :min-width="w||126" show-overflow-tooltip>
 <template #default="{row}"><el-tag v-if="['enabled','state','result'].includes(k)" :type="statusType(show(row,k))" effect="light">{{show(row,k)}}</el-tag><template v-else>{{show(row,k)}}</template></template>
</el-table-column>
<el-table-column v-if="!['routes','audits'].includes(page)" fixed="right" label="操作" :width="page==='users'?154:110">
 <template #default="{row}">
  <el-button link type="primary" v-if="['users','groups','orgs','roles'].includes(page)&&!row.builtin&&!['FAILED','PENDING'].includes(row.state)" @click="edit(row)">编辑</el-button>
  <el-button link type="primary" v-if="page==='users'" @click="edit(row,['FAILED','PENDING'].includes(row.state)?'retry':'password')">{{['FAILED','PENDING'].includes(row.state)?'重试同步':'重置密码'}}</el-button>
  <el-button link v-if="page==='instances'" :type="row.enabled?'danger':'primary'" @click="toggle(row)">{{row.enabled?'停用':'启用'}}</el-button>
  <el-button link type="danger" v-if="['groups','orgs','sessions','bindings'].includes(page)&&!row.builtin" @click="remove(row)">{{page==='sessions'?'强制下线':page==='bindings'?'撤销':'删除'}}</el-button>
  <small v-if="row.builtin">系统内置</small>
 </template>
</el-table-column>
</el-table>
<div class="table-footer"><p>共 {{filtered.length}} 条{{page==='audits'?' · 仅显示最近的审计记录':''}}</p><el-pagination v-if="filtered.length>pageSize" v-model:current-page="currentPage" :page-size="pageSize" :total="filtered.length" :pager-count="5" layout="prev, pager, next"/></div>
</div>
</section>
<el-dialog :title="title" width="535" v-model="dialog" destroy-on-close :close-on-click-modal="false" @closed="form={}">
<el-form label-position="top" :model="form" @submit.prevent="save">
<template v-if="mode==='users'">
 <el-form-item label="登录账号" required><el-input v-model="form.username" :disabled="!!form.id" autocomplete="off" placeholder="以小写字母开头，至少 3 位"/></el-form-item>
 <el-form-item label="姓名" required><el-input v-model="form.displayName"/></el-form-item>
 <el-form-item label="邮箱" required><el-input v-model="form.email" type="email"/></el-form-item>
 <el-form-item v-for="k in ['orgs','groups']" :key="k" :label="k==='orgs'?'所属组织':'用户群组'"><el-select v-model="form[k]" multiple filterable clearable><el-option v-for="r in rows[k]" :key="r.id" :label="r.name" :value="r.id"/></el-select></el-form-item>
 <el-form-item v-if="form.id" label="允许登录"><el-switch v-model="form.enabled" :disabled="form.id===store.user?.id"/></el-form-item>
</template>
<el-form-item v-if="(mode==='users'&&!form.id)||mode==='retry'||mode==='password'" label="临时密码，首次登录需要修改" required>
  <el-input type="password" autocomplete="new-password" v-model="form.password" show-password placeholder="至少 12 位"/>
</el-form-item>
<el-form-item v-if="['orgs','groups','roles'].includes(mode)" label="名称" required><el-input v-model="form.name"/></el-form-item>
<el-form-item v-if="mode==='orgs'" label="上级组织"><el-select v-model="form.parentId" clearable :value-on-clear="null" placeholder="顶级组织"><el-option v-for="r in rows.orgs.filter(x=>x.id!==form.id)" :key="r.id" :value="r.id" :label="r.name"/></el-select></el-form-item>
<template v-if="mode==='roles'">
  <el-form-item label="唯一标识" required><el-input v-model="form.code" :disabled="!!form.id" placeholder="例如 studio.operator"/></el-form-item>
  <el-form-item label="所属产品" required><el-select v-model="form.productId" :disabled="!!form.id" @change="form.actions=[]"><el-option v-for="r in master" :key="r.product_id" :value="r.product_id" :label="r.product_key"/></el-select></el-form-item>
  <el-form-item label="操作权限" required><el-checkbox-group v-model="form.actions"><el-checkbox v-for="a in permissions" :key="a" :value="a" :label="actions[a]||a"/></el-checkbox-group></el-form-item>
</template>
<template v-if="mode==='bindings'">
 <el-form-item label="对象类型"><el-radio-group v-model="form.subjectType" @change="form.subjectId=undefined"><el-radio-button v-for="k in ['USER','GROUP','ORG']" :key="k" :value="k">{{labels[k]}}</el-radio-button></el-radio-group></el-form-item>
 <el-form-item label="授权对象" required><el-select v-model="form.subjectId" filterable><el-option v-for="r in subjects" :key="r.id" :value="r.id" :label="r.name||r.display_name+' · '+r.username"/></el-select></el-form-item>
 <el-form-item label="产品实例" required><el-select v-model="form.instanceId" @change="form.roleId=undefined"><el-option v-for="r in rows.instances" :key="r.id" :value="r.id" :label="r.name+' · '+r.instance_key"/></el-select></el-form-item>
 <el-form-item label="角色" required><el-select v-model="form.roleId" placeholder="选择该产品的角色"><el-option v-for="r in roles" :key="r.id" :value="r.id" :label="r.name"/></el-select></el-form-item>
 <el-form-item label="到期时间"><el-date-picker v-model="form.validUntil" type="datetime" placeholder="留空则长期有效"/></el-form-item>
</template>
<template v-if="mode==='batch'||mode==='instances'">
 <el-form-item :label="mode==='batch'?'人员 JSON 数组，最多 100 条。每条包含 username、displayName、email 和 password。':'选择已签名的实例定义 JSON 文件'">
 <input type="file" accept="application/json" @change="file">
 </el-form-item>
 <el-input v-model="form.raw" type="textarea" :rows="7" @input="preview=undefined"/>
 <div v-if="preview"><h3>{{preview.metadata.name}} · {{preview.metadata.version}}</h3>
 <p>新增操作 {{preview.added.join('、')||'无'}}</p><p>移除操作 {{preview.removed.join('、')||'无'}}</p>
 <p>含 {{preview.routes.length}} 条接口、{{preview.menus.length}} 项菜单</p></div>
</template>
<el-alert v-if="problem" :title="problem" type="error" :closable="false"/>
</el-form>
<template #footer><el-button @click="dialog=false">取消</el-button><el-button :loading="saving" type="primary" @click="save">{{mode==='instances'?(preview?'确认发布':'预览变更'):'保存'}}</el-button></template>
</el-dialog>
</div>
</template>
