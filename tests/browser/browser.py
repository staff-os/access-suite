"""测试进程从专用实例临时读取自动生成的验收凭证，不落盘或写入日志。"""
from pathlib import Path
import json
import os
import subprocess
import sys
import time
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright

out=Path('output/playwright')
out.mkdir(exist_ok=True,parents=True)
test_host=os.environ['ACCESS_TEST_HOST']
if not test_host or test_host.startswith('-') or not all(c.isalnum() or c in '.-' for c in test_host):
    raise ValueError('请填写隔离测试主机名或 IPv4 地址')
def ssh(c):
    return subprocess.check_output(['ssh.exe','-o','BatchMode=yes','-o','StrictHostKeyChecking=yes','-o','UpdateHostKeys=no',test_host,'cd /opt/access-suite/deploy; '+c],stderr=subprocess.DEVNULL,text=True).strip()
pw=json.loads(ssh('cat runtime/test-users.json'))
pw["suiteadmin"]=ssh("grep '^ADMIN_INITIAL_PASSWORD=' .env | cut -d= -f2")
origin=f'https://{test_host}:18443'
def enter(b,user):
    p=b.new_page(viewport={"width":1440,"height":920},locale="zh-CN")
    p.set_default_timeout(12000)
    p.on('response',lambda res: print('异常响应',res.status,urlsplit(res.url).path[:144]) if res.status>=400 and urlsplit(res.url).path not in ['/auth/session','/favicon.ico'] else None)
    p.on('pageerror',lambda e:print('脚本错误',type(e).__name__,str(e).split('http')[0][:115]))
    p.goto(origin+'/')
    p.locator('input[name=username]').wait_for()
    if user=='suiteadmin':snap(p,'login')
    p.locator('input[name=username]').fill(user)
    p.locator('input[name=password]').fill(pw[user])
    start=time.monotonic()
    p.locator('#kc-login').click()
    p.locator('.home').wait_for()
    print(user,'登录到首页',round(time.monotonic()-start,2),'s')
    secured={c["name"]:c for c in p.context.cookies()}
    for name in ("__Host-Access","KEYCLOAK_IDENTITY"):
        assert secured[name]["secure"] and secured[name]["httpOnly"]
    return p
def snap(p,name):
    p.screenshot(path=out/(name+'.png'),animations="disabled")
def run(b):
    p=enter(b,"suiteadmin")
    p.get_by_role("button",name="平台管理",exact=True).click()
    p.get_by_text("测试开发者",exact=True).first.wait_for()
    snap(p,'people')
    p.get_by_role("button",name="实例授权").first.click()
    p.get_by_text("智能体开发").first.wait_for()
    snap(p,'grants')
    p.get_by_role("button",name="新增授权").click()
    p.get_by_text("授权对象",exact=True).last.wait_for()
    snap(p,'grant-editor')
    p.get_by_role("button",name="取消").last.click()
    p.close()
    p=enter(b,"reporttest")
    p.locator('.cardmain').first.click()
    frame=p.frame_locator('iframe')
    frame.locator('textarea').wait_for()
    snap(p,'report')
    frame.locator('textarea').fill("验收：当前修改未保存")
    p.locator('.portal-home').click()
    p.locator('.product-nav').first.click()
    assert frame.locator('textarea').input_value()=="验收：当前修改未保存"
    p.locator('.opened-btn').click()
    p.locator('.tabs .close').click()
    p.get_by_text("确认离开",exact=True).wait_for()
    snap(p,'dirty')
    p.get_by_role("button",name="继续").click()
    p.locator('iframe').wait_for(state='detached')
    p.locator('.account').click()
    p.get_by_text('退出登录',exact=True).click()
    p.get_by_text("已退出统一工作台",exact=True).wait_for()
    p.close()
    p=enter(b,"readtest")
    p.locator('.cardmain').nth(1).wait_for()
    snap(p,'home')
    p.locator('.search-trigger').click()
    p.locator('.searchbox input').fill('运营报告')
    assert p.locator('.catalog-results button').count()==1
    p.locator('.catalog-results button').click()
    f=p.frame_locator('iframe')
    f.get_by_text('当前只有查看权限',exact=True).wait_for()
    assert f.locator('button').first.is_hidden()
    print("浏览器管理、标签页状态、脏提示、退出、只读已通过")
    p.close()
def test(fn):
    with sync_playwright() as playwright:
        b=playwright.chromium.launch(args=['--ignore-certificate-errors-spki-list='+Path('spki.txt').read_text().strip()])
        try:fn(b)
        except Exception as e:
            print('测试中断',type(e).__name__)
            for i,c in enumerate(b.contexts):
                for page in c.pages:
                    print(urlsplit(page.url).path)
                    if '/idp' not in page.url:snap(page,'failure'+str(i))
            import traceback
            print([(i.name,i.lineno)for i in traceback.extract_tb(e.__traceback__) if i.filename.endswith(('browser.py','studio.py'))])
            sys.exit(1)
        finally:b.close()
if __name__=='__main__':test(run)
