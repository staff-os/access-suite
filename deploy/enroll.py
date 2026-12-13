"""为已登记实例添加 Keycloak 受众，脚本不会开通用户权限或对外路由。"""
import json
from pathlib import Path
import re
import subprocess
import sys
import requests

here=Path(__file__).resolve().parent
env=dict(row.split("=",1) for row in (here/".env").read_text().splitlines() if row and not row.startswith("#"))
instance=sys.argv[1]
if not re.fullmatch("[a-z][a-z0-9-]{1,47}",instance) or instance not in json.loads(env['UPSTREAMS']):
    raise SystemExit("未登记实例，请先在本站配置中审核并登记可信上游")
addr=subprocess.check_output(["docker","inspect","acs-infra-keycloak-1","--format","{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}"],text=True).strip()
base="http://"+addr+":8080/idp/"
s=requests.Session()
s.trust_env=False
s.headers.update({"X-Forwarded-Proto":"https","X-Forwarded-Host":env["SITE_IP"],"X-Forwarded-Port":env["PORT"]})
token=s.post(base+"realms/master/protocol/openid-connect/token",data=dict(client_id="admin-cli",grant_type="password",username="bootstrap",password=env["KC_ADMIN_PASSWORD"]),timeout=12)
token.raise_for_status()
s.headers["Authorization"]="Bearer "+token.json()["access_token"]
def call(method,path,payload=None):
    response=s.request(method,base+"admin/realms/access/"+path,json=payload,timeout=20)
    response.raise_for_status()
    if response.content:return response.json()
audience="resource-"+instance
scope="use-"+instance
client="clients?clientId="+audience
if not call("GET",client):
    call("POST","clients",dict(clientId=audience,protocol="openid-connect",enabled=True,bearerOnly=True))
if not call("GET",client)[0]["bearerOnly"]:raise SystemExit("同名客户端不是资源服务器")
def find():
    return next((c for c in call("GET","client-scopes") if c["name"]==scope),None)
if not find():
    call("POST","client-scopes",dict(name=scope,protocol="openid-connect",protocolMappers=[{
        "name":"Audience "+audience,"protocol":"openid-connect","protocolMapper":"oidc-audience-mapper",
        "config":{"included.client.audience":audience,"access.token.claim":"true","id.token.claim":"false"}}]))
row=find()
if not any(m["protocolMapper"]=="oidc-audience-mapper" and m["config"].get("included.client.audience")==audience for m in row.get("protocolMappers",[])):
    raise SystemExit("同名作用域已有不同映射，请核对")
target=call("GET","clients?clientId=access-gateway")[0]
path="clients/"+target["id"]+"/optional-client-scopes"
if not any(c["name"]==scope for c in call("GET",path)):
    call("PUT",path+"/"+row["id"])
print(instance,"实例受众及可选作用域已验证")
