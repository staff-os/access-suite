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
const master=computed(()=>[...new Map((rows.value.instances||[]).map(p=>[p.product_id,p])).values()])
const permissions=computed(()=>[...new Set((rows.value.instances||[]).filter(i=>i.product_id===form.value.productId).flatMap(i=>arr(i.actions)))])
const subjects=computed(()=>rows.value[({USER:'users',GROUP:'groups',ORG:'orgs'} as Row)[form.value.subjectType]]?.filter(x=>!x.state||x.state==='ACTIVE')||[])
const roles=computed(()=>rows.value.roles?.filter(r=>!r.builtin&&r.product_id===rows.value.instances?.find(p=>p.id===form.value.instanceId)?.product_id)||[])
async function load(){
  loading.value=true
  try{
    const kinds=new Set(['users','orgs','groups','instances','roles',page.value])
    await Promise.all([...kinds].map(async k=>{rows.value[k]=await request(iam+k)}))
  }finally{loading.value=false}
}
watch(page,()=>{search.value='';load()})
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
<aside><button v-for="(p,k) in pages" :key="k" class="side" :class="{chosen:page===k}" :title="p.name" @click="page=String(k)"><el-icon><component :is="p.icon"/></el-icon><span>{{p.name}}</span></button></aside>
<section class="admin">
<div class="admin-head"><h1>{{conf.name}}</h1><div class="toolbar">
<el-input v-model="search" clearable :prefix-icon="Search" placeholder="搜索当前列表" style="width:196px"/>
<el-button aria-label="刷新数据" :icon="Refresh" @click="load"/>
<el-button v-if="page==='users'" :icon="Upload" @click="edit({},'batch')">导入</el-button>
<el-button v-if="conf.add" type="primary" :icon="Plus" @click="edit()">{{conf.add}}</el-button>
</div></div>
<div class="panel">
<el-table :data="filtered" v-loading="loading" empty-text="暂无记录" max-height="calc(100dvh - 235px)" style="width:100%">
<el-table-column v-for="[k,label,w] in conf.cols" :key="k" :label="label" :min-width="w||126" show-overflow-tooltip>
 <template #default="{row}"><el-tag v-if="['enabled','state','result'].includes(k)" :type="['正常','启用','允许'].includes(show(row,k))?'success':'info'" effect="light">{{show(row,k)}}</el-tag><template v-else>{{show(row,k)}}</template></template>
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
<p>共 {{filtered.length}} 条{{page==='audits'?' · 仅显示最近的审计记录':''}}</p>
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
