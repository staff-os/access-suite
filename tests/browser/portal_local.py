"""使用构建产物与内存接口测试门户。所有请求均由 Playwright 在本地处理。"""
import argparse
import json
from pathlib import Path
from urllib.parse import urlsplit
from datetime import date

from playwright.sync_api import sync_playwright, expect

DIST = Path(__file__).resolve().parents[2] / 'access-portal' / 'dist'
BASE = 'https://portal.test'
TODAY = date.today().isoformat()


def check(browser, output):
    products = [
        dict(id=key, instance_key=key, product_key=kind, name=name, product_name=name, version='1.1.0' if kind=='studio' else '1.0.0', entry=entry)
        for key, kind, name, entry in [
            ('studio-a', 'studio', '智能体工作台 A', '/agents'),
            ('studio-b', 'studio', '智能体工作台 B', '/agents'),
            ('example', 'example', '报表中心', '/'),
        ]
    ]
    menus = [
        dict(instance_key=key, code=code, name=name, path=path)
        for key, code, name, path in [
            ('studio-a', 'agents', '智能体管理', '/agents'),
            ('studio-a', 'sharing', '智能体共享', '/sharing'),
            ('studio-b', 'agents', '智能体管理', '/agents'),
            ('example', 'reports', '运营报告', '/'),
        ]
    ]
    me = dict(site='统一工作台', admin=False, user=dict(id='local', username='demo', display_name='林澄'),
              revision=1, permissionsUntil=None, preferences=dict(favorites=['studio-a'], items=[
                  dict(id='a', title='复核智能体共享范围', day=TODAY, time='09:30', link='studio-a:sharing', important=False, done=False),
                  dict(id='b', title='整理本周运营报告', day=TODAY, time='14:00', link='example:reports', important=True, done=False),
                  dict(id='c', title='回顾工作台试用反馈', day=TODAY, time='16:30', link='', important=False, done=False)
              ]))
    errors = []
    page = browser.new_page(viewport=dict(width=1440, height=930), locale='zh-CN', reduced_motion='reduce')
    page.set_default_timeout(5000)
    page.on('pageerror', lambda e: errors.append(str(e)))

    def serve(route):
        req = route.request
        path = urlsplit(req.url).path
        if path.startswith('/portal/'):
            file = (DIST / (path[8:] or 'index.html')).resolve()
            assert DIST in file.parents and file.is_file(), file
            return route.fulfill(path=file)
        if path == '/auth/session':
            return route.fulfill(json={'csrf': 'local-only'})
        if path.startswith('/api/iam/v1/'):
            assert me['admin'] and req.method == 'GET'
            return route.fulfill(body='[]', content_type='application/json')
        if path.startswith('/api/portal/v1/'):
            key = path.split('/')[-1]
            if key == 'preferences':
                assert req.method == 'PUT' and req.headers.get('x-access-csrf') == 'local-only'
                me['preferences'] = req.post_data_json
                return route.fulfill(status=204)
            return route.fulfill(body=json.dumps({'me': me, 'products': products, 'menus': menus}[key]), content_type='application/json')
        if path == '/p/example/':
            return route.fulfill(path=DIST.parents[1] / 'access-example/src/main/resources/report.html', content_type='text/html')
        if path == '/p/example/api/report':
            if req.method == 'PUT':
                assert req.headers.get('x-access-csrf') == 'local-only'
                return route.fulfill(status=204)
            return route.fulfill(json=dict(title='运营报告', summary='本周工作摘要', grants=['example.report.edit']))
        if path.startswith('/p/'):
            return route.fulfill(content_type='text/html', body='<textarea></textarea>')
        errors.append(path)
        route.abort()

    page.route('**/*', serve)
    loc = page.locator

    def snap(name):
        if output:
            output.mkdir(exist_ok=True, parents=True)
            page.wait_for_load_state('networkidle')
            page.screenshot(path=output / (name+'.png'), animations='disabled')

    def size(width):
        page.set_viewport_size(dict(width=width, height=930))
        page.wait_for_timeout(120)
        assert page.evaluate('document.body.scrollWidth<=innerWidth'), width
        assert loc('.mast nav').evaluate('e=>e.scrollWidth<=e.clientWidth+1'), width
        assert not page.evaluate("""[...document.querySelectorAll('.zone,.home,.mast')].some(e=>e.scrollWidth>e.clientWidth+1)"""), width

    page.goto(BASE+'/portal/')
    expect(loc('.cardmain')).to_have_count(3)
    expect(loc('.mast nav')).not_to_contain_text('平台管理')
    snap('home')
    for width in [1280, 1024, 820, 680, 390, 320]:
        size(width)
        if width == 390:
            snap('mobile')
    size(1440)
    loc('.star').nth(1).click()
    loc('.zone-apps .queueNav button').nth(1).click()
    expect(loc('.cardmain')).to_have_count(2)
    loc('.zone-apps .queueNav button').first.click()
    loc('.product-nav').first.click()
    expect(loc('.business .sub')).to_have_count(2)
    loc('.business .sub').last.click()
    expect(loc('iframe:visible')).to_have_attribute('src', '/p/studio-a/sharing')
    page.frame_locator('iframe:visible').locator('textarea').wait_for()
    frame = page.frame(url=BASE+'/p/studio-a/sharing')
    frame.locator('textarea').fill('保留草稿')
    frame.evaluate("parent.postMessage({type:'access.dirty',dirty:true,instance:'studio-a'},location.origin)")
    expect(loc('.business .dot')).to_have_count(1)
    loc('.portal-home').click()
    loc('.product-nav').first.click()
    expect(frame.locator('textarea')).to_have_value('保留草稿')
    loc('.opened-btn').click()
    loc('.tabs .close').last.click()
    page.get_by_role('button', name='返回', exact=True).click()
    expect(frame.locator('textarea')).to_have_value('保留草稿')
    loc('.tabs .close').last.click()
    page.get_by_role('button', name='继续', exact=True).click()
    expect(loc('iframe')).to_have_count(1)
    loc('.fold').click()
    expect(loc('.sub span').first).to_be_hidden()
    loc('.fold').click()
    loc('.portal-home').click()
    page.keyboard.press('/')
    loc('.searchbox input').fill('运营报告')
    expect(loc('.catalog-results button')).to_have_count(1)
    loc('.catalog-results button').click()
    expect(loc('iframe:visible')).to_have_attribute('src', '/p/example/')
    report = page.frame_locator('iframe:visible')
    expect(report.locator('textarea')).to_have_value('本周工作摘要')
    report.locator('textarea').fill('本周工作摘要 · 草稿')
    expect(loc('.business .dot')).to_have_count(1)
    loc('.remind').click()
    expect(loc('.el-dialog:visible')).to_contain_text('未保存')
    page.get_by_role('button', name='关闭', exact=True).last.click()
    report.locator('button').click()
    expect(report.locator('[role=status]')).to_have_text('修改已保存')
    expect(loc('.business .dot')).to_have_count(0)
    snap('report')
    size(390)
    loc('.mobileTrigger').click()
    expect(loc('.el-drawer .sub')).to_have_count(1)
    loc('.el-drawer .sub').click()
    loc('.brand').click()
    size(1440)
    loc('.zone-pages .ztools button').click()
    loc('.pageOptions label').filter(has_text='智能体工作台 B').click()
    page.get_by_role('button', name='应用', exact=True).click()
    expect(loc('.pageShelf')).not_to_contain_text('智能体工作台 B')
    loc('.planAdd').click()
    page.get_by_placeholder('填写个人待办').fill('新增个人事项')
    page.get_by_role('button', name='保存', exact=True).click()
    expect(loc('.zone-tasks')).to_contain_text('新增个人事项')
    loc('.workRow').filter(has_text='新增个人事项').locator('.doTask').click()
    expect(loc('.zone-tasks')).not_to_contain_text('新增个人事项')
    page.get_by_role('button', name='首页设置', exact=True).click()
    for _ in range(4):
        page.get_by_role('button', name='上移我的待办').click()
    for _ in range(3):
        page.get_by_role('button', name='下移我的应用').click()
    loc('.layoutRow label').filter(has_text='工作概览').click()
    page.get_by_role('button', name='应用', exact=True).click()
    expect(loc('.zone-metrics')).to_have_count(0)
    expect(loc('.homeGrid .zone').first).to_have_class('zone zone-tasks pair')
    loc('.home').evaluate('e=>e.scrollTop=0')
    snap('tasks')
    page.get_by_role('button', name='切换外观').click()
    loc('.looks button').nth(1).click()
    page.get_by_role('button', name='应用', exact=True).click()
    expect(loc('html')).to_have_attribute('data-skin', '1')
    page.wait_for_load_state('networkidle')
    page.reload()
    expect(loc('html')).to_have_attribute('data-skin', '1')
    expect(loc('.zone-metrics')).to_have_count(0)
    expect(loc('.star.gold')).to_have_count(2)
    expect(loc('.schedule .finished')).to_contain_text('新增个人事项')
    snap('forest')
    loc('.account').click()
    page.get_by_text('个人与偏好', exact=True).click()
    loc('.el-switch').first.click()
    loc('.el-dialog__footer').get_by_role('button', name='完成', exact=True).click()
    expect(loc('html')).to_have_class('dark')
    snap('dark')
    loc('.product-nav').first.click()
    loc('.business .sub').last.click()
    menus.pop(1)
    me['revision'] += 1
    expect(loc('.home')).to_be_visible(timeout=8500)
    expect(loc('iframe')).to_have_count(1)
    expect(loc('.pageShelf')).not_to_contain_text('智能体共享')
    expect(loc('.zone-tasks')).to_contain_text('关联页面不可用')
    loc('.allSystems').click()
    expect(loc('.catalog-results')).not_to_contain_text('智能体共享')
    page.keyboard.press('Escape')
    me.update(admin=True, preferences={}, revision=3)
    products.clear()
    menus.clear()
    page.reload()
    expect(loc('.zone-apps')).to_contain_text('暂无产品授权')
    loc('.zone-apps .accent').click()
    expect(loc('.admin-head h1')).to_have_text('人员管理')
    loc('.admin-wrap .side').filter(has_text='实例授权').click()
    expect(loc('.admin-head h1')).to_have_text('实例授权')
    me.update(admin=False, revision=4)
    page.goto(BASE+'/portal/#studio-a:sharing')
    page.reload()
    expect(loc('.home')).to_be_visible()
    expect(loc('iframe')).to_have_count(0)
    expect(loc('.zone-apps')).to_contain_text('请联系管理员申请访问权限')
    expect(loc('.mast')).not_to_contain_text('平台管理')
    assert not errors, errors
    page.close()
    print('门户本地浏览器验收通过')


if __name__ == '__main__':
    cli = argparse.ArgumentParser()
    cli.add_argument('--output', type=Path)
    args = cli.parse_args()
    with sync_playwright() as pw:
        with pw.chromium.launch() as chromium:
            check(chromium, args.output)
