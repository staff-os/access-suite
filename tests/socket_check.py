"""验收专用。连接工作台 A，强制测试账户离线后检查连接在 30 秒内关闭。"""
import time
from urllib.parse import urlsplit
import websocket
from fixture import Site, users, admin
from flow import origin
t=Site().login()
dev=Site().login("devtest",users["devtest"])
actor=next(i["id"] for i in t.api(admin+"users") if i["username"]=="devtest")
url="wss://"+urlsplit(origin).netloc+"/p/studio-a/socket.io/?EIO=4&transport=websocket"
try:
    cookies="; ".join(c.name+"="+c.value for c in dev.s.cookies if c.path=="/")
    try:
        ws=websocket.create_connection(url,origin=origin,cookie=cookies,sslopt={"ca_certs":dev.s.verify},timeout=12)
    except Exception as exc:
        raise RuntimeError((type(exc).__name__,getattr(exc,'status_code',None))) from None
    try:
        hello=ws.recv()
        assert hello.startswith("0")
        ws.send("40")
        ack=ws.recv()
        print("Socket.IO",ack[:2])
        assert ack.startswith("40")
        t.api(admin+"sessions/"+actor,method="DELETE")
        before=time.monotonic()
        ws.settimeout(31)
        while time.monotonic()-before<30:
            try:frame=ws.recv()
            except (websocket.WebSocketConnectionClosedException, ConnectionResetError):break
            if not frame:break
            if frame=="2":ws.send("3")
        delay=time.monotonic()-before
        print("强制下线到关闭",round(delay,2),"秒")
        assert delay<=30
    finally:ws.close()
finally:t.logout()
