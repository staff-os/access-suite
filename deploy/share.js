// 只通过当前工作区的产品接口读写共享关系。对象所有权和版本由产品后端复核。
'use strict'
const select=id=>document.getElementById(id)
const instance=location.pathname.split('/')[2]
const base='/p/'+instance+'/console/api/'
let current='',members={},version='',rows=[],pending=false,dirty=false
const notify=()=>parent.postMessage({instance,type:'access.dirty',dirty},location.origin)
function status(text='',error=false){
  select('msg').className=error?'error':''
  select('msg').textContent=text
}
function changed(){
  dirty=true
  notify()
  state()
  status('更改尚未保存')
}
function state(){
  select('save').disabled=!dirty||pending||!version
  select('agent').disabled=pending||!select('agent').value
  select('reload').disabled=pending||!current
  select('add').disabled=pending||!version||!select('who').value
  document.querySelectorAll('tbody select,tbody input,tbody button').forEach(el=>{el.disabled=pending})
}
async function request(path,data){
  const init={cache:'no-store'}
  if(data){
    const session=await fetch('/auth/session',{cache:'no-store'})
    if(!session.ok)throw Error('请重新登录')
    init.method='PUT'
    init.headers={'X-Access-Csrf':(await session.json()).csrf,'Content-Type':'application/json'}
    init.body=JSON.stringify(data)
  }
  const response=await fetch(base+path,init)
  if(!response.ok){
    throw Error(({400:'请检查成员与到期时间',403:'只有获授权的对象所有者可以管理分享',404:'智能体不存在或不可访问',412:'共享关系已变化，请重新加载后再编辑'})[response.status]||'读取或保存失败，请稍后重试')
  }
  return response.json()
}
function field(row,...items){
  const td=document.createElement('td')
  td.append(...items)
  row.append(td)
}
function render(){
  const table=document.querySelector('tbody')
  table.replaceChildren()
  const who=select('who')
  who.replaceChildren()
  for(const [id,name] of Object.entries(members))if(!rows.some(r=>r.subject_id===id))who.add(new Option(name,id))
  if(!who.options.length)who.add(new Option('暂无可添加的成员',''))
  select('empty').hidden=!!rows.length
  for(const row of rows){
    const tr=document.createElement('tr')
    const name=members[row.subject_id]||row.subject_name||'已失效的成员'
    const icon=document.createElement('span')
    icon.className='avatar'
    icon.textContent=name.slice(0,1)
    field(tr,icon,name)
    const level=document.createElement('select')
    level.setAttribute('aria-label',name+'的权限')
    level.add(new Option('可查看','view'))
    level.add(new Option('可编辑','edit'))
    level.value=row.level
    level.onchange=()=>{row.level=level.value;changed()}
    field(tr,level)
    const until=document.createElement('input')
    until.type='datetime-local'
    until.setAttribute('aria-label',name+'的到期时间')
    if(row.expires_at){
      const value=new Date(row.expires_at)
      until.value=new Date(value.getTime()-value.getTimezoneOffset()*60000).toISOString().slice(0,16)
    }
    until.onchange=()=>{row.expires_at=until.value?new Date(until.value).toISOString():null;changed()}
    field(tr,until)
    const remove=document.createElement('button')
    remove.className='remove'
    remove.textContent='移除'
    remove.onclick=()=>{rows=rows.filter(item=>item!==row);render();changed()}
    field(tr,remove)
    table.append(tr)
  }
  state()
}
async function load(saving=false){
  if(pending)return
  const next=select('agent').value
  if(!saving&&dirty&&!confirm('放弃尚未保存的共享设置？')){select('agent').value=current;return}
  if(!saving){
    current=next
    version=''
    rows=[]
    members={}
    dirty=false
    notify()
    render()
  }
  pending=true
  state()
  status(saving?'正在保存…':'正在读取…')
  try{
    const grants=rows.map(({subject_id,level,expires_at})=>({subject_id,level,expires_at}))
    if(saving&&grants.some(g=>g.expires_at&&new Date(g.expires_at)<=new Date()))throw Error('请移除已到期的成员或更新到期时间')
    const data=await request('access/agents/'+encodeURIComponent(current)+'/grants',saving?{version,grants}:null)
    members=data.members
    rows=data.grants
    version=data.version
    dirty=false
    notify()
    render()
    status(saving?'共享设置已保存':'')
  }catch(e){status(e.message,true)}
  finally{pending=false;state()}
}
select('add').onclick=()=>{
  rows.push({subject_id:select('who').value,level:'view',expires_at:null})
  render()
  changed()
}
select('agent').onchange=()=>load()
select('save').onclick=()=>load(true)
select('reload').onclick=()=>load()
async function start(){
  const options=select('agent')
  try{
    const list=await request('agent?page=1&limit=100')
    options.replaceChildren()
    for(const item of list.data)options.add(new Option(item.name,item.id))
    if(!options.value){options.add(new Option('暂无可见智能体',''));return}
    await load()
  }catch(e){status(e.message,true)}
}
start()
