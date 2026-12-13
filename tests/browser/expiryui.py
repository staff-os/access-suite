from browser import *
def run(b):
    p=enter(b,"readtest")
    title=p.get_by_text("智能体工作台 B",exact=True).first
    assert title.count()==0
    check=subprocess.Popen(['ssh.exe','-o','BatchMode=yes','-o','StrictHostKeyChecking=yes','-o','UpdateHostKeys=no',test_host,'cd /opt/access-suite;python3 -u tests/expiry.py >logs/expiry.log 2>&1'])
    try:
        title.wait_for(timeout=17000)
        print("新增授权后可见")
        start=time.monotonic()
        title.wait_for(state="hidden",timeout=26500)
        print("到期后自动隐藏，实际显示",round(time.monotonic()-start,2),"秒")
        snap(p,"expired")
    finally:
        print("退出状态",check.wait(timeout=45))
        p.close()
test(run)
