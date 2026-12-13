"""用独立的测试智能体保存配置、调试实时模型，再发布并读回版本。"""
from objects import Site, users, a, open_agent
import json
import sys
import time

t=Site().login("devtest",users["devtest"])
title="统一接入验证助手"
try:
    row=next((v for v in t.api(a+"agent")["data"] if v["name"]==title),None)
    agent=row or open_agent(t,title)
    agent_path=a+"agent/"+agent["id"]
    current=t.api(agent_path+"/composer")
    args={
        "variant":"agent_app","save_strategy":"save_to_current_version",
        "agent_soul":{"prompt":{"system_prompt":"你是测试助手。只按用户指示做简单加法，请直接输出答案。"},
           "model":{"plugin_id":"langgenius/openai_api_compatible",
                    "model_provider":"langgenius/openai_api_compatible/openai_api_compatible",
                    "model":"qwen3"}}
    }
    def check(path,method,body):
        response=t.go(agent_path+path,method,None,json=body)
        print(method,path,response.status_code)
        if not response.ok:
            try:print(str(response.json().get("code"))[:64],str(response.json().get("message"))[:135])
            except Exception:pass
            raise RuntimeError("操作未通过")
        return response.json()
    check("/composer","PUT",args)
    before=time.perf_counter()
    query={"query":"请只用阿拉伯数字回答 13 加 9 的结果。/no_think","inputs":{},"response_mode":"streaming","files":[]}
    response=t.s.post(t.s.headers.get("Origin")+agent_path+"/chat-messages",json=query,stream=True,timeout=180,allow_redirects=False)
    print("调试响应",response.status_code, response.headers.get("content-type"))
    if response.status_code!=200:print("原因",str(response.json().get("code"))[:45], str(response.json().get("message"))[:120])
    assert response.status_code==200 and 'text/event-stream' in response.headers.get('content-type','')
    events=[];chars=[];opened=False
    for line in response.iter_lines(chunk_size=1):
        if not line.startswith(b"data: "):continue
        try:item=json.loads(line[6:])
        except Exception:continue
        if not opened:print("首个事件",round(time.perf_counter()-before,2),"s");opened=True
        event=item.get("event","")
        events.append(event)
        if item.get("answer"):chars.append(item["answer"])
        if event=="error":
            print("事件异常",str(item.get("code"))[:80],str(item.get("message"))[:125])
            break
        if event in ("message_end","workflow_finished"):break
    print("事件类型",sorted(set(events))[:18],"事件数",len(events),"收到答案", "22" in "".join(chars))
    assert 'error' not in events and '22' in ''.join(chars) and 'message_end' in events
    result=check("/publish","POST",{"version_note":"接入验证版本"})
    version=t.api(agent_path+"/versions")
    assert version
    print("智能体发布和版本读回成功")
finally:t.logout()
