"""直接在实例内使用产品提供的初始化服务创建独立工作区，不开放安装接口。"""
import os
import subprocess
from pathlib import Path
os.chdir(Path(__file__).parent)
script = """
import sys
from app import flask_app
from extensions.ext_application_services import application_services
from services.account.contracts import SetupInput
from services.setup_service import SetupAlreadyCompletedError
with flask_app.app_context():
    try:
        application_services().setup.initialize(
            SetupInput(email='owner@example.com',name='工作区管理员',password=sys.stdin.read().strip(),ip_address='127.0.0.1',language='zh-Hans'),
            initialization_validated=True,
        )
        print('已创建独立工作区')
    except SetupAlreadyCompletedError:
        print('工作区已存在')
"""
for instance in ("studio-a","studio-b"):
    env=dict(line.split("=",1) for line in (Path("runtime")/instance/"studio.env").read_text().splitlines() if line)
    subprocess.run(["docker","exec","-i","-e","DISABLE_TELEMETRY=true","-e","DO_NOT_TRACK=true","acs-"+instance+"-api-1","python","-c",script],input=env["SETUP_PASSWORD"]+"aA1!",text=True,check=True)
