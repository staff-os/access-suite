from browser import *
def run(b):
    p=enter(b,"devtest")
    snap(p,"dev-portal")
    p.locator(".cardmain").first.click()
    p.wait_for_timeout(10000)
    a=p.frame_locator('iframe').first
    a.get_by_text("全部",exact=True).first.wait_for(timeout=26000)
    print('工作台A',a.locator('body').inner_text()[:155])
    snap(p,"studio-a")
    p.locator(".product-nav").nth(1).click()
    sided=p.frame_locator('iframe').nth(1)
    sided.get_by_text("全部",exact=True).first.wait_for(timeout=28000)
    p.wait_for_timeout(1200)
    snap(p,"studio-b")
    print("工作台B",sided.locator('body').inner_text()[:125])
    p.locator('.opened-btn').click()
    p.locator('.tab').first.locator('button').first.click()
    assert p.locator("iframe").count()==2
    assert '/p/studio-a/' in p.locator("iframe:visible").get_attribute("src")
    print('同一门户同时保留 A/B 两个工作区')
    p.close()
test(run)
