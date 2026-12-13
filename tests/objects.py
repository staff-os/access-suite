"""从真实门户会话验证两套工作区和对象授权。每次运行生成唯一对象并在完成后回收。"""
import time
import uuid
import json
from fixture import Site,users
a="/p/studio-a/console/api/"
b="/p/studio-b/console/api/"
def accounts():
    return Site().login("devtest",users["devtest"]),Site().login("readtest",users["readtest"])
def open_agent(dev,label):
    return dev.api(a+"agent",dict(name=label,description="独立接入验收",role="工作助理",icon_type="emoji",icon="📘",icon_background="#D5F5F6"))
def main():
    dev,reader=accounts()
    label="授权验收-"+str(uuid.uuid4())[:8]
    try:
        reader.go(b+"agent",status=403)
        dev.go(b+"agent","POST",403,json={"name":label})
        dev.go(a+"agent")
        dev.go(b+"agent")
        reader.go(a+"agent")
        obj=open_agent(dev,label)
        key=obj["id"]
        print("A 新建成功")
        path=a+"agent/"+key
        permits=a+"access/agents/"+key+"/grants"
        try:
            assert dev.api(path)["id"]==key
            assert label not in str(dev.api(b+"agent"))
            assert label not in str(reader.api(a+"agent"))
            reader.go(path,status=[403,404])
            dev.go(b+"agent/"+key,status=[403,404])
            print("不同实例和不同所有者默认隔离通过")
            detail=dev.api(path,dict(name=label,description="已修改",role="助手",icon_type="emoji",icon="📘",icon_background="#D5F5F6"),"PUT")
            assert detail['description']=="已修改"
            before=dev.api(permits)
            person=next(k for k,v in before['members'].items() if "普通成员" in v or "readtest" in v)
            claim=dict(version=before["version"],grants=[dict(subject_id=person,level="edit")])
            updated=dev.api(permits,claim,"PUT")
            dev.go(permits,"PUT",412,json=claim)
            assert reader.api(path)["id"]==key
            assert label in str(reader.api(a+"agent"))
            reader.go(path,"PUT",403,json={"name":label})
            reader.go(path+"/publish","POST",403,json={})
            reader.go(permits,status=403)
            print("分享后可读，操作权限仍限制编辑、发布与再授权，旧版本写入被拒绝")
            dev.api(permits,dict(version=updated["version"],grants=[]),"PUT")
            reader.go(path,status=[403,404])
            print("移除分享后不可继续访问")
            data=dev.api(path+"/composer")
            print("编辑器字段",list(data.keys())[:15])
            r=dev.go(a+"files/upload","POST",[200,201],files={"file":("note.txt",b"Access Suite integration sample","text/plain")},data={"source":"datasets"})
            print("上传已通过",r.status_code)
        finally:dev.go(path,"DELETE",[200,204])
    finally:
        dev.logout()
        reader.logout()
if __name__=="__main__":main()
