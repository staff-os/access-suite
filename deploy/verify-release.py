"""交付校验。只读取发行包目录和本项目的站点凭据，不打印站点密钥。"""
import hashlib
import json
import os
from pathlib import Path
import sys
import tarfile

root=Path(sys.argv[1]).resolve()
required=["deploy/ops.sh","deploy/studio-revision.txt","deploy/studio.yaml","access-portal/dist/index.html",
          "deploy/studio-patch/access_suite.py","deploy/share.html","deploy/share.js",
          "infrastructure/agent-src/dify_agent/runtime/context.py",
          "infrastructure/agent-deps/graphon/__init__.py","infrastructure/keycloak/theme/login/resources/css/workspace.css",
          "contracts/example.yaml","contracts/studio.yaml","docs/openapi.yaml","docs/product.schema.json"]
required.extend(f"access-{name}/target/access-{name}.jar" for name in ("iam","gateway","example"))
for name in required:
    if not (root/name).is_file():raise SystemExit("缺少文件 "+name)
if (root/'deploy'/'runtime').exists():raise SystemExit("拒绝携带站点数据")
here=Path(__file__).resolve().parent
secrets=[]
for env in [here/'.env',*(here/'runtime').glob('*/studio.env')]:
    if not env.is_file():continue
    for line in env.read_text().splitlines():
        k,_,v=line.partition('=')
        if len(v)>=20 and any(name in k for name in ('SECRET','KEY','PROOF','PASSWORD','NACOS_SIGNING','NACOS_IDENTITY')):
            secrets.append(v.encode())
users=here/'runtime/test-users.json'
if users.exists():secrets.extend(v.encode() for v in json.loads(users.read_text()).values())
count=0
for f in root.rglob('*'):
    if f.is_symlink() and not f.resolve().is_relative_to(root):raise SystemExit("发现外部链接")
    if not f.is_file():continue
    if f.name in {'.env','studio.env','test-users.json','access-realm.json','bundles.json','ca.crt','edge.crt'} or f.suffix in ('.key','.p12','.dump','.log','.partial'):
        raise SystemExit("拒绝交付站点文件 "+f.name)
    if f.name=='images.tar.gz':continue
    if secrets:
        data=f.read_bytes()
        if any(v in data for v in secrets):raise SystemExit("检测到站点凭据，请检查 "+str(f.relative_to(root)))
    count+=1
print("运行文件完整，独立文件未发现本站凭据",count,flush=True)
if "--images" in sys.argv:
    lock=dict(line.split() for line in (root/"images.lock").read_text().splitlines())
    manifest=None
    hashes={}
    with tarfile.open(root/"images.tar.gz","r|gz") as tar:
        for entry in tar:
            name=entry.name.removeprefix("./")
            if not entry.isfile():continue
            reader=tar.extractfile(entry)
            if name=="manifest.json":
                manifest=json.load(reader)
                continue
            if name.startswith("blobs/sha256/"):
                h=hashlib.sha256()
                for part in iter(lambda:reader.read(1024*1024),b''):h.update(part)
                if h.hexdigest()!=name.rsplit("/",1)[1]:raise SystemExit("镜像内容摘要不一致")
                hashes[name]=h.hexdigest()
    if not manifest:raise SystemExit("未找到 Docker 镜像清单")
    tags={}
    for image in manifest:
        for layer in image["Layers"]:
            if layer not in hashes:raise SystemExit("镜像层缺失")
        for tag in image.get("RepoTags") or []:
            tags[tag]="sha256:"+hashes[image["Config"]]
    if lock!=tags:raise SystemExit("导出镜像与标签映射不一致")
    print("已验证 Docker 镜像",len(tags),"个，内容对象",len(hashes),"个")
