import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus, { ElMessage } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import './style.css'
import App from './App.vue'

const app = createApp(App)
app.config.errorHandler = e => {
  if (e instanceof Error) ElMessage.error(e.message)
}
app.use(createPinia()).use(ElementPlus, {locale: zhCn}).mount('#app')
