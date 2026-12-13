"""只在验收环境主动执行。对比同一查询经 HTTPS 网关和容器内网直连的时延。"""
import json
import math
import os
import subprocess
import time
import requests
from concurrent.futures import ThreadPoolExecutor
from fixture import Site,users,portal
from flow import env
def shell(*args):return subprocess.check_output(["docker",*args],text=True).strip()
addr=shell("inspect","acs-core-iam-1","--format","{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}")
def browser(index):
    return Site().login("reporttest",users["reporttest"])
def request(req):
    session,url=req
    start=time.perf_counter()
    r=session.get(url,timeout=7)
    if r.status_code!=200 or r.json().get("user",{}).get("username")!="reporttest":raise RuntimeError(r.status_code)
    return (time.perf_counter()-start)*1000
def summary(ms):
    return {k:round(sorted(ms)[math.ceil(len(ms)*v)-1],2) for k,v in [('p50',.50),('p95',.95),('p99',.99)]}
def bench(pool,items):
    start=time.perf_counter()
    futures=[]
    for i in range(int(os.environ.get('SAMPLES','500'))):
        time.sleep(max(0,start+i/100-time.perf_counter()))
        futures.append(pool.submit(request,items[i%len(items)]))
    ms=[f.result() for f in futures]
    elapsed=time.perf_counter()-start
    return dict(summary(ms),count=len(ms),qps=round(len(ms)/elapsed,2))
with ThreadPoolExecutor(max_workers=3) as pool:
    browsers=list(pool.map(browser,range(100)))
try:
    sql="SELECT s.sid,u.subject FROM iam_session s JOIN iam_user u ON u.id=s.user_id WHERE u.username='reporttest' AND s.revoked_at IS NULL ORDER BY s.started_at DESC LIMIT 100"
    rows=shell("exec","acs-infra-postgres-1","psql","-U","iam","-d","access_iam","-Atc",sql).splitlines()
    assert len(rows)==100
    baseline=[]
    for row in rows:
        sid,sub=row.split("|")
        s=requests.Session()
        s.trust_env=False
        s.headers.update({"X-Access-Internal":env["INTERNAL_KEY"],"X-Session-Id":sid,"X-Subject":sub})
        baseline.append((s,"http://"+addr+":8080"+portal+"me"))
    edge=[(b.s,env["ORIGIN"]+portal+"me") for b in browsers]
    with ThreadPoolExecutor(max_workers=12) as pool:
        list(pool.map(request,baseline))
        list(pool.map(request,edge))
        # 先让登录与 TLS 初始化完成，然后交替压测，避免只测到进程的首次执行。
        time.sleep(4)
        for _ in range(int(os.environ.get("WARMUP_ROUNDS","0"))):
            bench(pool,baseline)
            bench(pool,edge)
        before=bench(pool,baseline)
        after=bench(pool,edge)
    print("RESULT",json.dumps(dict(endpoint=portal+"me",sessions=len(browsers),direct=before,edge=after,delta_p95_ms=round(after["p95"]-before["p95"],2))),flush=True)
finally:
    with ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(lambda b:b.logout(),browsers))
