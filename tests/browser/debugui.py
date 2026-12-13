from browser import *
def run(b):
    p=enter(b,"devtest")
    p.locator(".cardmain").first.click()
    a=p.frame_locator('iframe').first
    a.get_by_text("统一接入验证助手",exact=True).first.wait_for(timeout=28000)
    p.wait_for_timeout(1300)
    a.get_by_text("统一接入验证助手",exact=True).first.click()
    p.wait_for_timeout(8500)
    snap(p,'editor')
    a.get_by_text("预览",exact=True).first.click()
    p.wait_for_timeout(2300)
    box=a.locator("textarea:visible").first
    box.fill("请只用阿拉伯数字回答 17 加 14 的结果。/no_think")
    box.press('Enter')
    try:
        a.get_by_text("31",exact=True).first.wait_for(timeout=34000)
        print("浏览器已展示正确结果")
        p.wait_for_timeout(1200)
    finally:
        snap(p,'preview')
        print("工作台页面",a.locator("body").inner_text()[-180:])
    p.close()
test(run)
