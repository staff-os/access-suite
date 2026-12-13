"""只对站点安装器创建的测试环境执行，禁止输出表单、令牌和 Cookie。"""
import html
import re
import secrets
import json
import sys
from urllib.parse import urljoin, urlparse
from pathlib import Path
import requests

root=Path(__file__).resolve().parents[1]/"deploy"
env=dict(line.split("=",1) for line in (root/".env").read_text().splitlines() if line and not line.startswith("#"))
origin=env["ORIGIN"]
admin="/api/iam/v1/"
portal="/api/portal/v1/"
class Site:
    def __init__(self):
        self.s=requests.Session()
        self.s.trust_env=False
        self.s.verify=str(root/"runtime/ca.crt")
        self.s.headers["Origin"]=origin
    def go(self,path,method="GET",status=200,**kwargs):
        full=urljoin(origin,path)
        if not full.startswith(origin+"/"):raise ValueError("非本站地址")
        try:
            r=self.s.request(method,full,timeout=25,allow_redirects=False,**kwargs)
        except requests.RequestException as e:
            raise RuntimeError(type(e).__name__) from None
        if status is not None and r.status_code not in ([status] if isinstance(status,int) else status):
            raise RuntimeError((method,urlparse(path).path,r.status_code,r.headers.get("X-Request-Id"),"预期",status))
        return r
    def api(self,path,body=None,method=None,status=(200,201,204)):
        r=self.go(path,method or ("POST" if body is not None else "GET"),status,json=body)
        return r.json() if r.content else None
    def login(self,name="suiteadmin",pw=None):
        r=self.go("/auth/login",status=303)
        r=self.go(r.headers["location"])
        def submit(r,data):
            link=re.search(r'<form[^>]+action="([^"]+)"',r.text)
            if not link:raise RuntimeError(("无登录表单",r.status_code))
            return self.go(html.unescape(link[1]),"POST",[200,302,303],data=data)
        r=submit(r,{"username":name,"password":pw or env["ADMIN_INITIAL_PASSWORD"]})
        for i in range(12):
            if r.status_code==200:
                if 'name="password-new"' in r.text:
                    r=submit(r,{"password-new":pw,"password-confirm":pw})
                    continue
                raise RuntimeError(("身份验证未通过",name))
            path=r.headers["location"]
            if "/auth/callback?" in path:
                self.go(path,status=303)
                break
            r=self.go(path,status=[200,302,303])
        self.s.headers['X-Access-Csrf']=self.api("/auth/session")["csrf"]
        user=self.api(portal+"me")
        assert user["user"]["username"]==name
        print(name,"统一登录成功","管理员" if user["admin"] else "成员")
        return self
    def logout(self):
        self.go("/auth/logout","POST",[200,204])
        self.go("/auth/session",status=401)
if __name__=="__main__":
    t=Site()
    t.go("/auth/session",status=401)
    t.go("/idp/admin/realms",status=404)
    t.go("/internal/v1/routes",status=404)
    t.login()
    print("产品实例",[(item['instance_key'],item['version']) for item in t.api(admin+"instances")])
    assert t.api(portal+"products")==[]
    t.go("/p/example/api/report",status=403)
    t.logout()
    print("管理员业务隔离和退出成功")
