"""对验收站点的报表产品执行一次发布、停用与恢复，校验版本锁以及默认拒绝。"""
import base64
import time
import hashlib
import hmac
from fixture import Site, users, admin
from flow import env, root, json

old=next(p for p in json.loads((root/"runtime/bundles.json").read_text()) if p["instance"]=="example")
def revision(data):
    return dict(old,document=base64.b64encode(data).decode(),signature=hmac.new(env["PRODUCT_SYNC_KEY"].encode(),data,hashlib.sha256).hexdigest())
doc=base64.b64decode(old["document"])
new=revision(doc.replace(b'1.0.0',b'1.0.1-acceptance'))
t=Site().login()
user=Site().login("reporttest",users["reporttest"])
def state():
    return next(row for row in t.api(admin+"instances") if row["instance_key"]=="example")
def switch(bundle):
    info=t.api(admin+"releases/preview",bundle)
    t.api(admin+"releases/apply",dict(bundle,revision=info["revision"]))
    assert state()["version"]==info["metadata"]["version"]
    print("已切换",state()["version"])
def check(expected):
    for i in range(15):
        status=user.go("/p/example/api/report",status=None).status_code
        if status==expected:return
        time.sleep(0.5)
    raise RuntimeError((status,expected))
instance=state()
assert instance["version"]=="1.0.0" and instance["enabled"]
toggle=admin+"instances/"+instance["id"]
try:
    check(200)
    t.go(admin+"releases/preview","POST",400,json=dict(old,signature="0"*64))
    t.go(admin+"releases/preview","POST",400,json=revision(doc+b"\n"))
    t.go(admin+"releases/preview","POST",400,json=dict(old,upstream="http://invalid.example"))
    t.go(admin+"releases/apply","POST",400,json=dict(new,revision=0))
    print("无效签名、同版内容冲突、未登记上游和过期修订均被拒绝")
    switch(new)
    check(200)
    t.api(toggle,{"enabled":False},"PATCH")
    check(404)
    print("临时停用后不可访问")
finally:
    if state()["version"]!=instance["version"]:switch(old)
    if not state()["enabled"]:t.api(toggle,{"enabled":True},"PATCH")
    check(200)
    print("回退和恢复通过")
    user.logout()
    t.logout()
