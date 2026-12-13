"""用当前发行版自带的标准映射补全导入 Realm 的默认声明，校验目录服务的最小权限。"""
import os
import subprocess
import time
from pathlib import Path
import requests

os.chdir(Path(__file__).parent)
env = dict(line.split("=",1) for line in Path(".env").read_text().splitlines() if line and not line.startswith("#"))
addr = subprocess.check_output(["docker","inspect","acs-infra-keycloak-1","--format","{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}"],text=True).strip()
base = "http://"+addr+":8080/idp/"
s = requests.Session()
s.trust_env=False
s.headers.update({"X-Forwarded-Proto":"https","X-Forwarded-Host":env["SITE_IP"],"X-Forwarded-Port":env["PORT"]})
for i in range(240):
    try:
        result=s.post(base+"realms/master/protocol/openid-connect/token",data=dict(client_id="admin-cli",username="bootstrap",password=env["KC_ADMIN_PASSWORD"],grant_type="password"),timeout=10)
        result.raise_for_status()
        s.headers["Authorization"]="Bearer "+result.json()["access_token"]
        break
    except requests.RequestException:
        if i==239: raise
        time.sleep(3)
def call(verb,path,body=None):
    r=s.request(verb,base+"admin/realms/"+path,json=body,timeout=30)
    r.raise_for_status()
    if r.content:return r.json()
def scopes(realm): return {v['name']:v for v in call('GET',realm+'/client-scopes')}
old,local=scopes("master"),scopes("access")
for name in ("basic","profile","email","roles"):
    if name not in local:
        item=old[name]
        item.pop("id",None)
        for m in item.get("protocolMappers",[]): m.pop("id",None)
        call("POST","access/client-scopes",item)
local=scopes("access")
for client,names in [("access-gateway",("basic","profile","email")),("access-iam",("basic","roles","kc-admin-api"))]:
    c=call("GET","access/clients?clientId="+client)[0]
    path="access/clients/"+c["id"]+"/default-client-scopes"
    active={v["name"] for v in call("GET",path)}
    for name in names:
        if name not in active:call("PUT",path+"/"+local[name]["id"])
    print(client, "默认声明已验证", sorted(v["name"] for v in call("GET",path)))
iam=call("GET","access/clients?clientId=access-iam")[0]
rm=call("GET","access/clients?clientId=realm-management")[0]["id"]
api="access/clients/"+iam["id"]
roles=[call("GET","access/clients/"+rm+"/roles/"+name) for name in ("manage-users","view-users","query-users")]
call("POST",api+"/scope-mappings/clients/"+rm,roles)
if iam["fullScopeAllowed"]:
    call("PUT",api,{"clientId":"access-iam","fullScopeAllowed":False})
s.headers.pop("Authorization")
r=s.post(base+"realms/access/protocol/openid-connect/token",data=dict(grant_type="client_credentials",client_id="access-iam",client_secret=env["IAM_IDP_SECRET"]),timeout=20)
r.raise_for_status()
s.headers["Authorization"]="Bearer "+r.json()["access_token"]
assert call("GET","access/users?username=suiteadmin&exact=true")[0]["id"]==env["ADMIN_ID"]
print("管理服务读取目录成功")
