"""仅在专用验收站点执行，创建测试人员与绑定。"""
from flow import Site,portal,admin,root,json,secrets
import os
import time
os.umask(0o077)
path=root/"runtime/test-users.json"
if not path.exists():
    path.write_text(json.dumps({n:secrets.token_hex(14)+"Q1!" for n in ("devtest","readtest","reporttest","disabledtest")}))
users=json.loads(path.read_text())
def prepare():
    api=Site().login()
    def items(k):return api.api(admin+k)
    def add(k,**payload):return api.api(admin+k,payload)["id"]
    instances={i["instance_key"]:i for i in items("instances")}
    existing={i["username"]:i for i in items("users")}
    def team(kind,name):
        return next((i["id"] for i in items(kind) if i['name']==name),None) or add(kind,name=name)
    group=team("groups","验收开发组")
    org=team("orgs","验收运营部")
    for name,label in [("devtest","测试开发者"),("readtest","普通成员"),("reporttest","报表管理员"),("disabledtest","停用测试")]:
        data=dict(displayName=label,email=name+"@example.com",orgs=[org] if name=="reporttest" else [],groups=[group] if name=="devtest" else [])
        if name not in existing:
            uid=add("users",username=name,password=users[name],**data)
            if name=="disabledtest":api.api(admin+"users/"+uid,dict(**data,enabled=False),"PUT")
        elif existing[name]["state"]=="FAILED":
            api.api(admin+"users/"+existing[name]["id"]+"/retry",{"password":users[name]})
    existing={i["username"]:i for i in items("users")}
    for product,code,name,read,bindings in [
        ("studio-a","studio.developer","智能体开发",False,[("studio-a","GROUP",group)]),
        ("studio-a","studio.viewer","智能体查看",True,[("studio-b","GROUP",group),("studio-a","USER",existing["readtest"]["id"])]),
        ("example","example.admin","报表管理",False,[("example","ORG",org)]),
        ("example","example.read","报表查看",True,[("example","USER",existing["readtest"]["id"])])]:
        p=instances[product]
        actions=[a for a in p["actions"].split(",") if not read or a.endswith(".enter") or a.endswith(".read")]
        role=add("roles",productId=p["product_id"],name=name,code=code,actions=actions)
        for target,kind,subject in bindings:
            add("bindings",roleId=role,instanceId=instances[target]["id"],subjectType=kind,subjectId=subject)
    print("人员、机构、群组、角色与实例授权已就绪")
    api.logout()
def check():
    for who,expected in [("readtest",["example","studio-a"]),("reporttest",["example"]),("devtest",["studio-a","studio-b"])]:
        api=Site().login(who,users[who])
        assert sorted(i["instance_key"] for i in api.api(portal+"products"))==expected
        api.go(admin+"users",status=403)
        api.go("/p/example/unmapped",status=404)
        if who=="devtest":
            api.go("/p/studio-b/console/api/agent","POST",403)
            api.go("/p/example/",status=403)
        else:
            r=api.go("/p/example/api/report")
            assert r.json()["title"]=="运营报告",r.json()["title"]
            assert "工作摘要" in api.go("/p/example/").text
            if who=="reporttest":
                before=r.json()["summary"]
                api.go("/p/example/api/report","PUT",403,headers={"X-Access-Csrf":"invalid"})
                try:
                    api.api("/p/example/api/report",{"summary":"验收数据"},"PUT")
                    assert api.go("/p/example/api/export").text.endswith("验收数据\n")
                finally:
                    api.api("/p/example/api/report",{"summary":before},"PUT")
            else:
                api.go("/p/example/api/export",status=403)
                api.go("/p/example/api/report","PUT",403)
                api.go("/p/studio-b/agents",status=403)
            print(who,"报表读取与操作权限通过")
        api.logout()
    try:
        disabled=Site().login("disabledtest",users["disabledtest"])
    except RuntimeError as e:
        if "身份验证未通过" not in str(e):raise
        print("禁用用户拒绝登录通过")
    else:
        raise AssertionError("已禁用用户登录成功")
if __name__=="__main__":
    import sys
    if "--init" in sys.argv:prepare()
    check()
