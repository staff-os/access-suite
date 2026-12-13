"""为每套工作台准备各自的密码、目录、内网代理和公钥。"""
import base64
import json
import os
import secrets
import subprocess
from pathlib import Path
import requests

os.chdir(Path(__file__).parent)
os.umask(0o077)
env=dict(line.split("=",1) for line in Path(".env").read_text().splitlines() if line and not line.startswith("#"))
addr=subprocess.check_output(["docker","inspect","acs-infra-keycloak-1","--format","{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}"],text=True).strip()
s=requests.Session()
s.trust_env=False
r=s.get("http://"+addr+":8080/idp/realms/access/protocol/openid-connect/certs",timeout=8)
r.raise_for_status()
assert any(k.get("use")=="sig" for k in r.json()["keys"])
for name in ["studio-a","studio-b"]:
    d=Path("runtime")/name
    d.mkdir(exist_ok=True)
    (d/'public').mkdir(exist_ok=True)
    (d/'public').chmod(0o755)
    for folder in ("storage","plugin"):
        (d/folder).mkdir(exist_ok=True)
        os.chown(d/folder,1001,1001)
    for key,val in [("jwks.json",json.dumps(r.json())),("default.conf",Path('studio.conf').read_text().replace("INSTANCE",name).replace("PUBLIC_HOST",env["SITE_IP"]+":"+env["PORT"]))]:
        p=d/'public'/key
        temp=p.with_suffix(".tmp")
        temp.write_text(val)
        temp.chmod(0o644)
        temp.replace(p)
    cfg=d/"studio.env"
    if not cfg.exists():
        values={k:secrets.token_hex(24) for k in ("DATABASE_KEY","CACHE_KEY","SECRET_KEY","INNER_KEY","PLUGIN_KEY","AGENT_KEY","SHELL_KEY","SETUP_PASSWORD")}
        values.update(INSTANCE=name,ORIGIN=env["ORIGIN"],PROOF=env[name.upper().replace("-","_")+"_PROOF"],
            SERVER_KEY=base64.urlsafe_b64encode(secrets.token_bytes(32)).decode().rstrip("="))
        cfg.write_text("".join(f"{k}={v}\n" for k,v in values.items()))
    print(name,"独立密钥和数据目录已就绪")
