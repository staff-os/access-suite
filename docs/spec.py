"""根据门户、身份管理和示例产品接口生成离线契约。"""
from pathlib import Path
import json
import yaml
import re
folder=Path(__file__).resolve().parent
types={"s":{"type":"string"},"id":{"type":"string","format":"uuid"},"t":{"type":"string","format":"date-time"},"b":{"type":"boolean"},"n":{"type":"integer"},"map":{"type":"object","additionalProperties":True}}
def schema(key):
    if key.startswith("["):return {"type":"array","items":schema(key[1:-1])}
    return types.get(key,{"$ref":"#/components/schemas/"+key})
def model(line):
    fields={};required=[]
    for i in line.split():
        k,v=i.split(":")
        name=k.rstrip("?")
        fields[name]=dict(schema(v))
        if name==k:required.append(name)
        if name=="password":fields[name].update(writeOnly=True,minLength=12,maxLength=128)
    return dict(type="object",properties=fields,required=required)
models={k:model(v) for k,v in {
 "User":"username:s displayName:s email:s password:s groups?:[id] orgs?:[id]",
 "Profile":"displayName:s email:s enabled:b groups?:[id] orgs?:[id]",
 "Secret":"password:s","Named":"name:s parentId?:id",
 "Role":"name:s code:s productId:id actions:[s]",
 "Binding":"subjectType:s subjectId:id roleId:id instanceId:id validUntil?:t",
 "Bundle":"document:s signature:s instance:s upstream:s name:s revision:n",
 "Switch":"enabled:b","Session":"csrf:s","Id":"id:id","Edit":"summary:s",
 "Decision":"sid:s sub:s instance?:s path?:s method?:s requestId?:s release?:id recheck?:b",
 "Subject":"sid:s sub:s requestId:s idpSid?:s","Person":"id:id username:s display_name:s email?:s",
 "Me":"user:Person admin:b site:s revision:n preferences:map permissionsUntil?:t",
 "Menu":"instance_key:s code:s name:s path:s position:n",
 "Product":"id:id product_key:s product_name:s instance_key:s entry:s version:s name:s",
 "Preference":"dark?:b compact?:b recent?:[s] favorites?:[s]",
 "Grant":"subject_id:s level:s expires_at?:t","ObjectGrants":"version:s grants:[Grant]",
 "Report":"title:s summary:s grants:[s]","Error":"message?:s requestId?:s status?:n"
}.items()}
models["Binding"]["properties"]["subjectType"]["enum"]=["USER","ORG","GROUP"]
models["Grant"]["properties"]["level"]["enum"]=["view","edit"]
for key,field in (("Me","permissionsUntil"),("Grant","expires_at"),("Person","email"),("Binding","validUntil")):
    models[key]["properties"][field]["type"]=["string","null"]
spec={"openapi":"3.1.0","info":{"title":"统一接入平台","version":"1.0.0","description":"内部接口只在隔离网络使用。浏览器写操作需要同源 Origin 与会话防伪头。登录使用授权码和 PKCE。"},"servers":[{"url":"/"}],
      "security":[{"session":[]}],"paths":{},"components":{"schemas":models,"securitySchemes":{
          "session":{"type":"apiKey","in":"cookie","name":"__Host-Access"},
          "csrf":{"type":"apiKey","in":"header","name":"X-Access-Csrf"},
          "internal":{"type":"apiKey","in":"header","name":"X-Access-Internal"}}}}
def content(name):
    return {"application/json":{"schema":schema(name)}}
def op(prefix,line):
    verb,path,desc,req,res=line.split()
    full=prefix+path
    internal=full.startswith("/internal/")
    response={"description":"成功"}
    if res=="redirect":response.update(headers={"Location":{"schema":{"type":"string"}}})
    elif res=="text":response['content']={"text/plain":{"schema":{"type":"string"}}}
    elif res!="-":response["content"]=content(res)
    action=dict(summary=desc,tags=[prefix.split('/')[2] if prefix.startswith('/api/') else full.split('/')[1]],
        parameters=[dict(name=v,required=True,schema=types['id'] if v=='id' else types['s'],**{'in':'path'}) for v in re.findall(r'{(\w+)}',full)],
        responses={("303" if res=="redirect" else "200"):response,"default":{"description":"请求被拒绝或依赖不可用","content":content("Error")}})
    if internal:action.update(security=[{"internal":[]}],servers=[{"url":"http://acs-iam:8080"}])
    elif res=='redirect':action.update(security=[])
    elif verb!='GET':action.update(security=[{"session":[],"csrf":[]}])
    if path=='login':action['parameters'] += [{"name":n,"in":"query","required":False,"schema":types[t]} for n,t in [('next','s'),('reauth','b')]]
    if path=='callback':action['parameters'] += [{"name":k,"in":"query","required":True,"schema":types['s']}for k in ('code','state')]
    if req!="-":action["requestBody"]={"required":True,"content":content(req)}
    spec["paths"].setdefault(full,{})[verb.lower()]=action
def block(prefix,lines):
    for line in lines.strip().splitlines():op(prefix,line)
block("/auth/","""
GET login 发起登录 - redirect
GET callback 校验授权码 - redirect
GET session 读取当前防伪令牌 - Session
POST logout 注销当前账号 - -
""")
block("/api/portal/v1/","""
GET me 当前用户 - Me
GET products 可使用的产品 - [Product]
GET menus 可用菜单 - [Menu]
GET instances/{id}/actions 实例操作权限 - [s]
PUT preferences 保存个人偏好 Preference -
""")
for k,title in {"users":"人员","orgs":"组织","groups":"群组","roles":"角色","bindings":"实例授权","instances":"实例","routes":"路由","sessions":"在线会话","audits":"审计"}.items():
    op("/api/iam/v1/",f"GET {k} 查询{title} - [map]")
    if k in ("orgs","groups"):
        block("/api/iam/v1/",f"""
POST {k} 新建{title} Named Id
PUT {k}/{{id}} 修改{title} Named -
DELETE {k}/{{id}} 删除{title} - -
""")
block("/api/iam/v1/","""
POST users 新建人员 User Id
PUT users/{id} 更新人员状态和归属 Profile -
POST users/{id}/password 重置临时密码 Secret -
POST users/{id}/retry 重试身份同步 Secret -
POST roles 保存角色 Role Id
POST bindings 授予或更新 Binding Id
DELETE bindings/{id} 撤销授权 - -
PATCH instances/{id} 切换实例启用状态 Switch -
POST releases/preview 预览定义差异 Bundle map
POST releases/apply 发布指定修订 Bundle map
DELETE sessions/{id} 按用户强制下线 - -
""")
block("/internal/v1/","""
POST open 建立本地会话 Subject Id
POST close 撤销会话 Subject -
POST decisions 权限判断 Decision map
GET routes 已启用上游 - [map]
""")
block("/p/example/api/","""
GET report 读取报表 - Report
PUT report 保存报表 Edit -
GET export 导出文本 - text
""")
block("/p/{instance}/console/api/access/agents/{id}/","""
GET grants 读取对象授权 - map
PUT grants 保存对象授权 ObjectGrants map
""")
(folder/"openapi.yaml").write_text(yaml.safe_dump(spec,sort_keys=False,allow_unicode=True),encoding="utf8")
print("接口",sum(len(path)for path in spec['paths'].values()))
def obj(**fields):
    return {"type":"object","required":list(fields),"properties":fields,"additionalProperties":False}
def arr(item):return {"type":"array","items":item,"uniqueItems":True}
word={"type":"string","minLength":1}
route={"type":"string","pattern":r"^/(?!.*(?:\.\.|//|[%?#;\\])).*$"}
code={"type":"string","pattern":r"^[a-z][a-z0-9-]*\.[a-z0-9.-]+$"}
doc=obj(apiVersion={"const":"access/v1"},kind={"const":"Product"},metadata=obj(key={"type":"string","pattern":"^[a-z][a-z0-9-]{1,47}$"},name=word,version=word),
        portal=obj(mode={"const":"iframe"},entry=route),actions=arr(obj(key=code,name=word)),
        menus=arr(obj(key=word,name=word,path=route,requires=code)),
        routes=arr(obj(method={"enum":["GET","HEAD","POST","PUT","PATCH","DELETE"]},path=route,requires=code)))
doc["$schema"]="https://json-schema.org/draft/2020-12/schema"
(folder/"product.schema.json").write_text(json.dumps(doc,ensure_ascii=False,indent=2),encoding="utf8")
import jsonschema
for f in (folder.parent/"contracts").glob("*.yaml"):
    jsonschema.validate(yaml.safe_load(f.read_text(encoding='utf8')),doc)
    print(f.name,"结构校验成功")
