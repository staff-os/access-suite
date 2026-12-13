from browser import *
def run(b):
    p=enter(b,"devtest")
    p.locator(".cardmain").first.click()
    p.locator('.business .sub').filter(has_text="智能体共享").click(timeout=12000)
    a=p.frame_locator("iframe:visible")
    chooser=a.locator("#agent")
    chooser.wait_for(timeout=18000)
    a.locator('#agent:enabled').wait_for(timeout=18000)
    chooser.select_option(label="统一接入验证助手")
    a.locator('#add:enabled').wait_for()
    assert a.locator('tbody tr').count()==0
    opt=a.locator("#who option").filter(has_text="普通成员").first
    value=opt.get_attribute('value')
    assert value
    a.locator('#who').select_option(value=value)
    a.locator('#add').click()
    a.locator('tbody select').first.select_option(value='edit')
    try:
        a.locator('#save').click()
        a.get_by_text('共享设置已保存').wait_for()
        snap(p,'sharing')
        print("成员共享已保存")
        other=enter(b,"readtest")
        try:
            other.get_by_text('智能体工作台 A',exact=True).first.click()
            other.frame_locator('iframe:visible').get_by_text("统一接入验证助手",exact=True).first.wait_for(timeout=25000)
            assert other.get_by_text('智能体共享',exact=True).count()==0
            print("只读成员看得到智能体，没有共享菜单")
            snap(other,'shared-read')
        finally:other.close()
    finally:
        if a.locator('.remove').count()==1:
            a.locator('.remove').click()
            a.locator('#save').click()
            a.get_by_text('共享设置已保存').wait_for()
            a.locator('#reload').click()
            p.wait_for_timeout(1300)
            assert a.locator('tbody tr').count()==0
            print("已撤回共享并重新查询")
        p.close()
test(run)
