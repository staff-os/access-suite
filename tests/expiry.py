"""在验收用户的产品目录临时增加 B，检验到期后目录和按钮权限同步消失。"""
import datetime as dt
import time
from fixture import Site, users, admin, portal

t=Site().login()
user=Site().login("readtest",users["readtest"])
def pick(items,key,value):
    return next(i['id'] for i in t.api(admin+items) if i[key]==value)
def visible():
    return any(p["instance_key"]=="studio-b" for p in user.api(portal+"products"))
assert not visible()
now=dt.datetime.now(dt.timezone.utc)
until=now+dt.timedelta(seconds=18)
link=t.api(admin+"bindings",dict(roleId=pick("roles","code","studio.viewer"),instanceId=pick("instances","instance_key","studio-b"),
    subjectId=pick("users","username","readtest"),subjectType="USER",validUntil=until.isoformat()))["id"]
try:
    before=user.api(portal+"me")
    assert before["permissionsUntil"] and visible()
    print("可见",flush=True)
    time.sleep(19)
    after=user.api(portal+"me")
    assert after["permissionsUntil"] is None and not visible()
    user.go("/p/studio-b/agents",status=403)
    print("已到期",flush=True)
    time.sleep(8)
finally:
    t.api(admin+"bindings/"+link,method="DELETE")
    user.logout()
    t.logout()
