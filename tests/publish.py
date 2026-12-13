"""签名包从受控的发布目录读取，先预览再应用。"""
from flow import root,Site,admin,json
t=Site().login()
try:
    for bundle in json.loads((root/"runtime/bundles.json").read_text()):
        if not bundle['instance'].startswith("studio-"):continue
        info=t.api(admin+"releases/preview",bundle)
        assert not info["removed"]
        bundle["revision"]=info["revision"]
        status=t.api(admin+"releases/apply",bundle)
        print(bundle["instance"],info["metadata"]["version"],len(info["routes"]),"条路由",status["revision"])
finally:t.logout()
