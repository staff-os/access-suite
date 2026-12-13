from browser import *
def run(b):
    p=enter(b,"devtest")
    cookies=p.context.cookies()
    for c in cookies:
        print(c['name'],c['secure'],c['httpOnly'],c['sameSite'])
    assert all(c['secure'] and c['httpOnly'] for c in cookies if c['name'] in ['__Host-Access','KEYCLOAK_IDENTITY','AUTH_SESSION_ID'])
    p.close()
test(run)
