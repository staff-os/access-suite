/* 同源产品的接入脚本，只在当前实例页面生效。 */
(() => {
  const [,,instance]=location.pathname.split('/')
  if(!/^studio-[a-z0-9-]+$/.test(instance))return
  const prefix='/p/'+instance
  const notify=(type,value)=>parent.postMessage({instance,type,value,dirty:type==='access.dirty'&&value===true},location.origin)
  const resolve=value=>{
    const url=new URL(value,document.baseURI)
    if(url.host===location.host&&/^\/(socket\.io|console\/api|files|_next)(\/|$)/.test(url.pathname))url.pathname=prefix+url.pathname
    // 只规范化已登记供应商的参数查询，网关继续拒绝通用编码斜线。
    if(url.origin===location.origin&&url.pathname===prefix+'/console/api/workspaces/current/model-providers/langgenius%2Fopenai_api_compatible%2Fopenai_api_compatible/models/parameter-rules')
      url.pathname=url.pathname.replaceAll('%2F','/')
    return url
  }
  const nativeFetch=window.fetch.bind(window)
  const current=nativeFetch('/auth/session',{credentials:'same-origin',cache:'no-store'}).then(r=>r.ok?r.json():null)
  window.fetch=async(input,options)=>{
    const original=input instanceof Request?input.url:String(input)
    const url=resolve(original)
    if(url.origin!==location.origin||!url.pathname.startsWith(prefix+'/'))return nativeFetch(input,options)
    const base=input instanceof Request&&url.href!==original?new Request(url,input):input instanceof Request?input:url
    const req=new Request(base,options)
    if(!['GET','HEAD'].includes(req.method)){
      const session=await current
      if(!session)throw Error('会话已失效')
      req.headers.set('X-Access-Csrf',session.csrf)
    }
    return nativeFetch(req)
  }
  const originalOpen=XMLHttpRequest.prototype.open,send=XMLHttpRequest.prototype.send
  let csrf=''
  current.then(s=>{csrf=s?.csrf||''})
  XMLHttpRequest.prototype.open=function(method,url,...rest){
    const dest=resolve(url)
    this.accessPost=dest.origin===location.origin&&dest.pathname.startsWith(prefix+'/')&&!['GET','HEAD'].includes(method)
    return originalOpen.call(this,method,dest,...rest)
  }
  XMLHttpRequest.prototype.send=function(body){
    if(this.accessPost&&csrf)this.setRequestHeader('X-Access-Csrf',csrf)
    return send.call(this,body)
  }
  const WebSocketNative=window.WebSocket
  window.WebSocket=class extends WebSocketNative{
    constructor(url,...args){super(resolve(url).href,...args)}
  }
  const proto=Storage.prototype
  for(const action of ['getItem','setItem','removeItem']){
    const native=proto[action]
    proto[action]=function(key,...args){return native.call(this,instance+':'+key,...args)}
  }
  window.addEventListener('DOMContentLoaded',()=>notify('access.ready'))
})()
