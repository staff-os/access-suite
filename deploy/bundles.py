"""将审核过的初始产品定义签名后交给授权中心。"""
import base64
import hashlib
import hmac
import json
import os
from pathlib import Path

os.chdir(Path(__file__).parent)
envfile=Path(".env")
env=dict(line.split("=",1) for line in envfile.read_text().splitlines() if line and not line.startswith("#"))
if "UPSTREAMS" not in env:
    origins={"example":"lb://example-default","studio-a":"http://acs-studio-a","studio-b":"http://acs-studio-b"}
    with envfile.open("a") as f:
        f.write("UPSTREAMS="+json.dumps(origins,separators=(",",":"))+"\n")
else:
    origins=json.loads(env["UPSTREAMS"])
for instance in origins:
    key=instance.upper().replace("-","_")+"_PROOF"
    proof=hmac.new(env["INTERNAL_KEY"].encode(),("proof:"+instance).encode(),hashlib.sha256).hexdigest()
    if key not in env:
        with envfile.open("a") as f:f.write(key+"="+proof+"\n")
bundles=[]
for instance,product,name in [("example","example","报表中心"),("studio-a","studio","智能体工作台 A"),("studio-b","studio","智能体工作台 B")]:
    content=Path("../contracts/"+product+".yaml").read_bytes()
    signature=hmac.new(env["PRODUCT_SYNC_KEY"].encode(),content,hashlib.sha256).hexdigest()
    bundles.append(dict(document=base64.b64encode(content).decode(),signature=signature,instance=instance,
                        name=name,upstream=origins[instance],revision=0))
out=Path("runtime/bundles.json")
out.write_text(json.dumps(bundles,ensure_ascii=False))
out.chmod(0o644)
