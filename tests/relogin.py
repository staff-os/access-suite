"""强退后不等待后台任务，立即从新浏览器会话登录并检查两次产品访问。"""
from fixture import Site, users, admin, portal
import time
import subprocess

def count():
    return int(subprocess.check_output(["docker","exec","acs-infra-postgres-1","psql","-U","iam","-d","access_iam","-Atc",
        "select count(*) from event_outbox where kind='END_SESSION' and sent_at is not null"],text=True))
t=Site().login()
user="readtest"
old=Site().login(user,users[user])
uid=next(i["id"] for i in t.api(admin+"users") if i["username"]==user)
url="/p/studio-a/console/api/agent"
try:
    old.go(url)
    previous=count()
    t.api(admin+"sessions/"+uid,method="DELETE")
    old.go(portal+"me",status=401)
    old.go(url,status=401)
    new=Site().login(user,users[user])
    try:
        new.go(url)
        for i in range(22):
            if count()>previous:break
            time.sleep(1)
        assert count()>previous
        new.go(portal+"me")
        new.go("/p/example/api/report")
        new.go(url)
        print("旧会话即时失效，身份服务注销已确认，新会话仍能访问两个产品")
    finally:new.logout()
finally:t.logout()
