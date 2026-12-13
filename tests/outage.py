"""仅对新建的单机验收站点执行。在 finally 内恢复本套件自己的容器，不影响其他 Compose 项目。"""
import os
import subprocess
import time
from fixture import Site, users, portal
from flow import origin

if not origin or origin!=os.environ.get("ACCESS_ISOLATED_TEST_ORIGIN"):raise RuntimeError("此脚本只用于隔离验收站点")
user=Site().login("reporttest",users["reporttest"])
read="/p/example/api/report"
def wait(path,valid=200):
    for i in range(90):
        try:
            if user.go(path,status=None).status_code==valid:return
        except RuntimeError:pass
        time.sleep(2)
    raise RuntimeError(path+" 未恢复")
def probe(name,path,check):
    project,service=name.split("/")
    container="acs-"+project+"-"+service+"-1"
    label=subprocess.check_output(["docker","inspect","-f",'{{index .Config.Labels "com.docker.compose.project"}}',container],text=True).strip()
    assert label=="acs-"+project
    wait(path)
    print(container,"准备中断",flush=True)
    try:
        subprocess.run(["docker","stop","-t","8",container],check=True,stdout=subprocess.DEVNULL)
        denied=user.go(path,status=None)
        print("中断响应",denied.status_code,flush=True)
        assert denied.status_code in [502,503,504]
        user.go(check)
        print("独立入口可用",check,flush=True)
    finally:
        subprocess.run(["docker","start",container],check=True,stdout=subprocess.DEVNULL)
        wait(path)
        print(container,"原会话复核成功",flush=True)
try:
    probe("example/example",read,portal+"me")
    probe("core/iam",read,"/portal/")
    probe("infra/keycloak","/idp/realms/access/.well-known/openid-configuration","/portal/")
    wait(read)
    print("依赖中断与恢复通过")
finally:
    user.logout()
