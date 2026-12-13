"""在本套件验收主机的临时目录验证新站点配置，不启动第二个站点，不接管现有网络和卷。"""
from pathlib import Path
import json
import secrets
import shutil
import subprocess
import sys
import tempfile

source=Path(sys.argv[1]).resolve()
def run(*cmd,at,quiet=False):
    task=subprocess.run(cmd,cwd=at,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
    if task.returncode:
        raise RuntimeError((cmd[0],cmd[1],"配置检查未通过"))
    return task.stdout
lock=dict(row.split() for row in (source/"images.lock").read_text().splitlines())
assert len(lock)==11
run("sha256sum","--quiet","-c","SHA256SUMS",at=source)
for name,expected in lock.items():
    actual=run("docker","image","inspect",name,"-f","{{.Id}}",at=source).strip()
    assert actual==expected
print("11 个本地镜像与锁定摘要一致",flush=True)
assert not (source/'deploy/.env').exists() and not (source/'deploy/runtime').exists()
with tempfile.TemporaryDirectory(prefix="acs-check-") as scratch:
    root=Path(scratch)
    d=root/"deploy"
    shutil.copytree(source/"deploy",d)
    for item in ["contracts","infrastructure","access-gateway","access-iam","access-example","access-portal"]:
        (root/item).symlink_to(source/item,target_is_directory=True)
    run("python3","bootstrap.py","192.0.2.55","28443",at=d)
    run("python3","bundles.py",at=d)
    (d/"runtime/report").mkdir()
    # 仅为静态渲染模拟由注册中心初始化脚本生成的账号，避免修改现场服务目录。
    with (d/'.env').open('a') as f:
        for app in ["GATEWAY","IAM","EXAMPLE"]:f.write(f"NACOS_{app}_PASSWORD={secrets.token_hex(24)}\n")
    # 该步骤向当前测试身份服务读取公开签名密钥，仅写入临时目录。
    run("python3","studio.py",at=d)
    assert (d/'.env').stat().st_mode & 0o077 == 0
    assert len(json.loads((d/'runtime/bundles.json').read_text()))==3
    targets=set()
    containers=0
    published=[]
    for name in ["infra","core","example","studio-a","studio-b"]:
        specific=name.startswith("studio-")
        file="studio.yaml" if specific else name+".yaml"
        env=f"runtime/{name}/studio.env" if specific else ".env"
        config=json.loads(run("docker","compose","--env-file",env,"-f",file,"config","--format","json",at=d))
        assert config["name"]=="acs-"+name
        for service,values in config["services"].items():
            containers+=1
            targets.add(values["image"])
            for port in values.get("ports",[]):published.append((service,port["host_ip"],str(port["published"])))
            for volume in values.get("volumes",[]):
                if volume["type"]=="bind" and not Path(volume["source"]).exists():
                    raise RuntimeError("发行目录缺少挂载文件 "+volume["target"])
            if specific and service in ("api","worker","socket"):
                assert values["environment"]["DISABLE_TELEMETRY"]=="true"
                assert values["environment"]["DO_NOT_TRACK"]=="true"
            if service in ("gateway","iam","example"):
                assert values["environment"]["NACOS_USERNAME"]=="acs-"+service
    assert published==[("gateway","192.0.2.55","28443")],published
    assert targets==set(lock) and containers==28
    print("临时站点 5 个 Compose、28 个容器、唯一入口、挂载文件及配置通过")
