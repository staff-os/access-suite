"""在隔离验收账号上验证动态撤销和过期，结束后移除临时绑定和群组。"""
import datetime as dt
import time
from fixture import Site,users,admin,portal
t=Site().login()
user=Site().login("readtest",users["readtest"])
subject=next(i for i in t.api(admin+"users") if i["username"]=="readtest")
actor=subject["id"]
def one(match,rows):return next(i["id"] for i in rows if match(i))
roles=t.api(admin+"roles")
instances=t.api(admin+"instances")
example=one(lambda p:p["instance_key"]=="example",instances)
role=one(lambda p:p["code"]=="example.admin",roles)
target="/p/example/api/export"
def grant(seconds):
    date=(dt.datetime.now(dt.timezone.utc)+dt.timedelta(seconds=seconds)).isoformat()
    return t.api(admin+"bindings",dict(roleId=role,instanceId=example,subjectId=actor,subjectType="USER",validUntil=date))['id']
try:
    user.go(target,status=403)
    link=grant(90)
    try:
        user.go(target)
        start=time.monotonic()
    finally:
        t.api(admin+"bindings/"+link,method="DELETE")
    last=None
    while time.monotonic()-start<5:
        last=user.go(target,status=[200,403]).status_code
        if last==403: break
        time.sleep(.1)
    elapsed=time.monotonic()-start
    assert last==403 and elapsed<=5
    print("撤销授权到拒绝访问",round(elapsed*1000,1),"ms")
    link=grant(4)
    try:
        user.go(target)
        time.sleep(5)
        user.go(target,status=403)
        print("绑定到期拒绝成功")
    finally:
        t.api(admin+"bindings/"+link,method="DELETE")
    t.go(admin+"bindings","POST",400,json=dict(roleId=role,instanceId=one(lambda p:p["instance_key"]=="studio-a",instances),
              subjectType="USER",subjectId=actor))
    group=t.api(admin+"groups",{"name":"临时验证-"+str(time.time_ns())})["id"]
    try:
        t.api(admin+"groups/"+group,{"name":"已更新-"+str(time.time_ns())},"PUT")
    finally:
        t.api(admin+"groups/"+group,method="DELETE")
    t.api(admin+"sessions/"+actor,method="DELETE")
    user.go(portal+"me",status=401)
    user.go("/p/example/api/report",status=401)
    print("群组变更、跨产品授权拦截和强制下线通过")
finally:t.logout()
