"""通过 Docker 内网创建站点命名空间和初始非敏感配置。"""
import os
import secrets
import subprocess
import time
from pathlib import Path
import requests

os.chdir(Path(__file__).parent)
env = dict(line.split("=",1) for line in Path(".env").read_text().splitlines() if line and not line.startswith("#"))
addr = subprocess.check_output(["docker","inspect","acs-infra-nacos-1","--format","{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}"],text=True).strip()
base = "http://"+addr+":8848/nacos/v3/"
session=requests.Session()
session.trust_env=False

def call(verb,uri,**values):
    kwargs = {"params":values} if verb=="GET" else {"data":values}
    r=session.request(verb,base+uri,timeout=35,**kwargs)
    if r.status_code==404 and verb=="GET":
        return None
    if not r.ok:
        raise RuntimeError((uri,r.status_code))
    j=r.json()
    if j.get("code",0)!=0:
        raise RuntimeError((uri,j["code"]))
    return j.get("data",j)

for attempt in range(90):
    try:
        session.post(base+"auth/user/admin",data={"password":env["NACOS_PASSWORD"]},timeout=4)
        login=call("POST","auth/user/login",username="nacos",password=env["NACOS_PASSWORD"])
        session.headers["accessToken"]=login["accessToken"]
        break
    except (requests.RequestException, RuntimeError, KeyError) as err:
        if attempt==89: raise
        time.sleep(2)
namespaces = call("GET","admin/core/namespace/list")
for ns in ("site-prod","site-test"):
    if not any(item.get("namespace", item.get("namespaceId"))==ns for item in namespaces):
        call("POST","admin/core/namespace",namespaceId=ns,namespaceName=ns,namespaceDesc="Access Suite")
    for name,group,props in [
        ("access-gateway","ACCESS","access.rate-limit=180\n"),
        ("access-iam","ACCESS","access.audit-page-size=100\n"),
        ("example-default","PRODUCT","access.report-title=运营报告\n")]:
        keys=dict(namespaceId=ns,dataId=name+".properties",groupName=group)
        if not call("GET","admin/cs/config",**keys):
            call("POST","admin/cs/config",content=props,type="properties",**keys)
        assert call("GET","admin/cs/config",**keys)
        print(ns, group, name, "已就绪")
# 应用只拥有本站指定的配置读和服务发现权限。管理账号仅供初始化脚本使用。
def records(kind):
    uri="auth/"+kind+"/list"
    page=call("GET",uri,pageNo=1,pageSize=100)
    data=page["pageItems"]
    for i in range(2,page["pagesAvailable"]+1):
        data.extend(call("GET",uri,pageNo=i,pageSize=100)["pageItems"])
    return data
accounts={r["username"] for r in records("user")}
roles={(r["username"],r["role"]) for r in records("role")}
granted={(r["role"],r["resource"],r["action"]) for r in records("permission")}
for application,permissions in {
    "gateway":[("ACCESS:config/access-gateway.properties","r"),("PRODUCT:naming/example-default","r")],
    "iam":[("ACCESS:config/access-iam.properties","r"),("ACCESS:naming/access-iam","rw")],
    "example":[("PRODUCT:config/example-default.properties","r"),("PRODUCT:naming/example-default","rw")],
}.items():
    account="acs-"+application
    role="ROLE_ACS_"+application.upper()
    key="NACOS_"+application.upper()+"_PASSWORD"
    if key not in env:
        if account in accounts:
            raise RuntimeError("现有应用账号缺少本站凭证，需核对站点备份")
        env[key]=secrets.token_hex(24)
        with Path(".env").open("a") as f:f.write(key+"="+env[key]+"\n")
    if account not in accounts:call("POST","auth/user",username=account,password=env[key])
    if (account,role) not in roles:call("POST","auth/role",username=account,role=role)
    for resource,actions in permissions:
        for op in actions:
            resource_id="site-prod:"+resource
            if (role,resource_id,op) not in granted:
                call("POST","auth/permission",role=role,resource=resource_id,action=op)
    print(account,"独立注册中心角色已就绪")
