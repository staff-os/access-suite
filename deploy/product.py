"""把站点已经登记的可信实例转为可在管理页面预览的签名包，输出不含站点私钥。"""
import argparse
import base64
import hashlib
import hmac
import json
import os
from pathlib import Path
import re

here=Path(__file__).resolve().parent
parser=argparse.ArgumentParser()
parser.add_argument("instance",help="不可重用的站内实例标识")
parser.add_argument("name",help="门户展示名称")
parser.add_argument("definition",type=Path,help="经审查的 YAML")
args=parser.parse_args()
os.umask(0o077)
env=dict(row.split("=",1) for row in (here/".env").read_text().splitlines() if row and not row.startswith("#"))
if not re.fullmatch("[a-z][a-z0-9-]{1,47}",args.instance) or not args.name.strip():
    raise SystemExit("请检查实例标识和展示名称")
origins=json.loads(env["UPSTREAMS"])
if args.instance not in origins:raise SystemExit("未登记上游地址")
content=args.definition.read_bytes()
if not 0<len(content)<=262144:raise SystemExit("产品定义大小不合规")
content.decode("utf-8")
digest=hashlib.sha256(content).hexdigest()
name=args.instance+"-"+digest[:12]+".json"
bundle=dict(instance=args.instance,name=args.name,revision=0,upstream=origins[args.instance],
    document=base64.b64encode(content).decode(),
    signature=hmac.new(env["PRODUCT_SYNC_KEY"].encode(),content,hashlib.sha256).hexdigest())
folder=here/"runtime"/"releases"
folder.mkdir(exist_ok=True)
dest=folder/name
dest.write_text(json.dumps(bundle,ensure_ascii=False,indent=2))
print(dest,digest)
