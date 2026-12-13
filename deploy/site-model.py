"""在 Studio 容器内使用产品服务安装有签名的提供商并设置默认语言模型。"""
import os
import sys
import hashlib
from pathlib import Path
from app import flask_app
from core.db.session_factory import get_session_maker
from core.plugin.plugin_service import PluginService
from core.entities.model_entities import DefaultModelSetting
from graphon.model_runtime.entities.model_entities import ModelType
from models.provider import ProviderModelCredential
from models import Tenant
from sqlalchemy import select
from services.model_provider.service import ModelProviderService

provider="langgenius/openai_api_compatible/openai_api_compatible"
with flask_app.app_context():
    with get_session_maker()() as session:
        tenant=session.scalars(select(Tenant.id)).one()
    if sys.argv[1]=="install":
        pkg=Path("/tmp/openai.difypkg").read_bytes()
        if hashlib.sha256(pkg).hexdigest()!="245ea63ad09eff437493b2803aa870e7decdaeca9e43d65b948f36828ba6b273":
            raise ValueError("插件校验不通过")
        result=PluginService.upload_pkg(tenant,pkg,verify_signature=True)
        print("已解码",result.unique_identifier)
        install=PluginService.install_from_local_pkg(tenant,[result.unique_identifier])
        print("安装任务",getattr(install,"task_id",None))
    elif sys.argv[1]=="configure":
        model=sys.argv[2]
        url=sys.argv[3]
        PluginService.invalidate_plugin_model_providers_cache(tenant)
        service=ModelProviderService()
        with get_session_maker()() as session:
            credential=session.scalar(select(ProviderModelCredential.id).where(
                ProviderModelCredential.tenant_id==tenant,
                ProviderModelCredential.provider_name==provider,
                ProviderModelCredential.model_name==model))
        if not credential:
            credential=service.create_model_credential(tenant_id=tenant,provider=provider,model_type="llm",model=model,
                credential_name="Site",credentials=dict(
                    api_key=os.getenv("MODEL_API_KEY","local"),endpoint_url=url,endpoint_model_name=model,mode="chat",
                    context_size="8192",max_tokens="2048",agent_thought_support="supported",vision_support="no_support",
                    function_calling_type="tool_call",stream_function_calling="supported"))
        service.switch_active_custom_model_credential(tenant,provider,"llm",model,credential)
        service.update_default_models(tenant_id=tenant,model_settings=[
            DefaultModelSetting(model_type=ModelType.LLM,provider=provider,model=model)])
        print("默认模型已写入",model)
