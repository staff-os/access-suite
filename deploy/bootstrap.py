"""离线安装前生成站点密钥、证书及首个 Realm，不覆盖已生成的站点身份。"""
import base64
import ipaddress
import json
import os
import secrets
import subprocess
import sys
from pathlib import Path

os.chdir(Path(__file__).parent)
os.umask(0o077)
runtime = Path("runtime")
runtime.mkdir(exist_ok=True)
env = Path(".env")
if not env.exists():
    address = str(ipaddress.ip_address(sys.argv[1]))
    port = int(sys.argv[2])
    if not 1 <= port <= 65535:
        raise ValueError("入口端口无效")
    def credential():
        return secrets.token_hex(24)
    props = {key: credential() for key in (
        "PG_ROOT_PASSWORD KC_DB_PASSWORD NACOS_DB_PASSWORD IAM_DB_PASSWORD KC_ADMIN_PASSWORD "
        "NACOS_IDENTITY NACOS_PASSWORD REDIS_PASSWORD INTERNAL_KEY OIDC_SECRET IAM_IDP_SECRET "
        "ADMIN_INITIAL_PASSWORD TLS_PASSWORD PRODUCT_SYNC_KEY").split()}
    props.update(ORIGIN=f"https://{address}:{port}", SITE_IP=address, PORT=str(port),
                 NACOS_SIGNING=base64.b64encode(secrets.token_bytes(48)).decode(),
                 NACOS_USERNAME="nacos", ADMIN_ID="bffbc601-f8b6-4369-869a-cb4fe067bd71")
    env.write_text("".join(f"{k}={v}\n" for k, v in props.items()))
cfg = dict(line.split("=", 1) for line in env.read_text().splitlines() if line and not line.startswith("#"))

def write(name, content):
    p = runtime / name
    p.write_text(content)
    p.chmod(0o644)

def run(*args):
    subprocess.run(args, check=True, cwd=runtime, env={**os.environ, "TLS_PASSWORD":cfg["TLS_PASSWORD"]})

if not (runtime / "ca.key").exists():
    run("openssl","req","-x509","-newkey","rsa:3072","-nodes","-sha256","-days","1825","-subj","/CN=Access Suite Site CA","-keyout","ca.key","-out","ca.crt")
if not (runtime / "edge.p12").exists():
    run("openssl","req","-new","-newkey","rsa:2048","-nodes","-keyout","edge.key","-subj","/CN="+cfg["SITE_IP"],"-out","edge.csr")
    write("site.ext", "subjectAltName=IP:"+cfg["SITE_IP"]+"\nextendedKeyUsage=serverAuth\n")
    run("openssl","x509","-req","-in","edge.csr","-CA","ca.crt","-CAkey","ca.key","-CAcreateserial","-out","edge.crt","-days","365","-sha256","-extfile","site.ext")
    run("openssl","pkcs12","-export","-out","edge.p12","-inkey","edge.key","-in","edge.crt","-certfile","ca.crt","-passout","env:TLS_PASSWORD")
    (runtime / "edge.p12").chmod(0o644)
# 站点 Redis 仅保存短期会话和令牌，重启后必须重新建立登录状态。
write("redis.conf", "appendonly no\nsave \"\"\ndbfilename session-volatile.rdb\nmaxmemory 512mb\nmaxmemory-policy noeviction\nrequirepass "+cfg["REDIS_PASSWORD"]+"\n")
origin = cfg["ORIGIN"]
clients = []
scopes = []
for target in ("studio-a","studio-b","example"):
    aud = "resource-"+target
    clients.append({"clientId":aud,"enabled":True,"bearerOnly":True,"protocol":"openid-connect"})
    scopes.append({"name":"use-"+target,"protocol":"openid-connect","protocolMappers":[{
        "name":"Audience "+aud,"protocol":"openid-connect","protocolMapper":"oidc-audience-mapper",
        "config":{"included.client.audience":aud,"access.token.claim":"true","id.token.claim":"false"}}]})
clients += [
    {"clientId":"access-gateway","secret":cfg["OIDC_SECRET"],"protocol":"openid-connect","enabled":True,
    "publicClient":False,"standardFlowEnabled":True,"directAccessGrantsEnabled":False,"fullScopeAllowed":False,
    "redirectUris":[origin+"/auth/callback"],"defaultClientScopes":["profile","email","basic"],
    "optionalClientScopes":[s["name"] for s in scopes],
    "attributes":{"pkce.code.challenge.method":"S256","standard.token.exchange.enabled":"true",
                  "post.logout.redirect.uris":origin+"/","backchannel.logout.url":"http://acs-gateway:8081/internal/logout",
                  "backchannel.logout.session.required":"true"}},
    {"clientId":"access-iam","secret":cfg["IAM_IDP_SECRET"],"enabled":True,
    "serviceAccountsEnabled":True,"standardFlowEnabled":False,"directAccessGrantsEnabled":False}
]
realm = {
    "realm":"access","enabled":True,"displayName":"统一工作台","loginTheme":"access","sslRequired":"external",
    "internationalizationEnabled":True,"supportedLocales":["zh-CN","en"],"defaultLocale":"zh-CN",
    "registrationAllowed":False,"rememberMe":False,"resetPasswordAllowed":False,
    "bruteForceProtected":True,"failureFactor":6,"waitIncrementSeconds":60,
    "accessTokenLifespan":180,"ssoSessionIdleTimeout":1800,"ssoSessionMaxLifespan":28800,
    "passwordPolicy":"length(12) and notUsername(undefined)","clients":clients,
    "clientScopes":scopes,"users":[
      {"id":cfg["ADMIN_ID"],"username":"suiteadmin","enabled":True,"emailVerified":True,
        "email":"suiteadmin@example.com","firstName":"平台","lastName":"管理员",
        "credentials":[{"type":"password","value":cfg["ADMIN_INITIAL_PASSWORD"],"temporary":False}]},
      {"username":"service-account-access-iam","enabled":True,"serviceAccountClientId":"access-iam",
       "clientRoles":{"realm-management":["view-users","manage-users","query-users"]}}
    ]}
write("access-realm.json", json.dumps(realm, ensure_ascii=False, indent=2))
print("站点已初始化",origin)
